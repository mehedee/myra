package com.mehedee.myra.tv.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.mehedee.myra.tv.data.db.DiscoveryDatabase
import com.mehedee.myra.tv.data.db.MyraDatabase
import com.mehedee.myra.tv.data.index.DirectoryFetcher
import com.mehedee.myra.tv.data.index.RefreshScheduler
import com.mehedee.myra.tv.data.tmdb.TmdbClient
import com.mehedee.myra.tv.data.tmdb.TokenStore
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest

/** Apache-style listings like Swift's FixtureDirectoryServer. Keys are request paths. */
class FixtureServer : AutoCloseable {
  val server = MockWebServer()
  val pages = ConcurrentHashMap<String, String>()
  val statuses = ConcurrentHashMap<String, Int>()
  val redirects = ConcurrentHashMap<String, String>()
  val requests = ConcurrentHashMap<String, AtomicInteger>()
  val active = AtomicInteger()
  val peak = AtomicInteger()
  /** Runs for each request, with its path. */
  @Volatile var onRequest: (String) -> Unit = {}

  init {
    server.dispatcher = object : Dispatcher() {
      override fun dispatch(request: RecordedRequest): MockResponse {
        val path = request.path.orEmpty()
        requests.getOrPut(path) { AtomicInteger() }.incrementAndGet()
        onRequest(path)
        val now = active.incrementAndGet()
        peak.accumulateAndGet(now, ::maxOf)
        Thread.sleep(20)
        active.decrementAndGet()
        statuses[path]?.let { return MockResponse().setResponseCode(it) }
        redirects[path]?.let { return MockResponse().setResponseCode(302).addHeader("Location", it) }
        val page = pages[path] ?: return MockResponse().setResponseCode(404)
        val tag = "\"${page.hashCode()}\""
        if (request.getHeader("If-None-Match") == tag) return MockResponse().setResponseCode(304)
        return MockResponse().addHeader("ETag", tag).setBody(page)
      }
    }
    server.start()
  }

  fun url(path: String) = server.url(path).toString()

  /** Publishes the listing of every folder that holds one of [files], paths relative to [root]. */
  fun publish(root: String, files: List<String>) {
    val folders = LinkedHashMap<String, Pair<MutableSet<String>, MutableList<String>>>()
    fun folder(prefix: String) = folders.getOrPut(prefix) { LinkedHashSet<String>() to ArrayList() }
    folder("")
    for (file in files) {
      val parts = file.split('/')
      var prefix = ""
      for (part in parts.dropLast(1)) {
        folder(prefix).first.add(part)
        prefix += "$part/"
        folder(prefix)
      }
      folder(prefix).second.add(parts.last())
    }
    fun href(name: String) = name.replace(" ", "%20")
    for ((prefix, content) in folders) {
      val html = StringBuilder("<html><body><table><tr><td><a href=\"../\">Parent Directory</a></td></tr>")
      for (name in content.first) {
        html.append("<tr><td><a href=\"${href(name)}/\">$name/</a></td><td>2024-01-01 10:00</td><td>-</td></tr>")
      }
      for (name in content.second) {
        html.append("<tr><td><a href=\"${href(name)}\">$name</a></td><td>2024-01-01 10:00</td><td>1.2G</td></tr>")
      }
      pages[root + prefix.replace(" ", "%20")] = html.append("</table></body></html>").toString()
    }
  }

  override fun close() = server.shutdown()
}

class FakeTokens(var token: String = "") : TokenStore {
  override fun read() = token
  override fun save(token: String) {
    this.token = token.trim()
  }
}

class FakeScheduler : RefreshScheduler {
  val queued = ArrayList<String>()
  val replaced = ArrayList<String>()
  override fun enqueue(sourceId: String, replace: Boolean) {
    queued.add(sourceId)
    if (replace) replaced.add(sourceId)
  }

  override fun cancel(sourceId: String) {
    queued.remove(sourceId)
  }
}

class Library(
  tmdbServer: MockWebServer? = null,
  http: OkHttpClient = OkHttpClient(),
  val clock: () -> Long = System::currentTimeMillis,
) : AutoCloseable {
  private val context: Context = ApplicationProvider.getApplicationContext()
  val db = Room.inMemoryDatabaseBuilder(context, MyraDatabase::class.java).allowMainThreadQueries()
    .addCallback(MyraDatabase.generationTriggers).build()
  val discovery = Room.inMemoryDatabaseBuilder(context, DiscoveryDatabase::class.java).allowMainThreadQueries().build()
  val tokens = FakeTokens()
  val scheduler = FakeScheduler()
  val backups = File(context.cacheDir, "backups-${System.nanoTime()}")
  private val tmdb = if (tmdbServer == null) TmdbClient() else TmdbClient(tmdbServer.url("/3/"), http, 0, clock)
  val repository = restarted()

  /** The repository of the next start of the app: the same storage, and nothing in memory. */
  fun restarted() = MyraRepository(context, db, discovery, tokens, scheduler, backups, DirectoryFetcher(), tmdb, clock)

  override fun close() {
    db.close()
    discovery.close()
    backups.deleteRecursively()
  }
}
