package com.mehedee.myra.tv.data.setup

import com.mehedee.myra.tv.core.ArchiveException
import com.mehedee.myra.tv.core.ArchiveReader
import com.mehedee.myra.tv.core.DirectoryException
import com.mehedee.myra.tv.core.EntertainmentArchive
import com.mehedee.myra.tv.data.archive.ImportMode
import com.mehedee.myra.tv.data.archive.ImportPreview
import fi.iki.elonen.NanoHTTPD
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** Shown on the TV's Setup screen. [qrUrl] carries the code after `#`, which is never sent. */
data class SetupState(val url: String, val code: String, val lastAction: String? = null) {
  val qrUrl: String get() = "$url#$code"
}

data class SetupSource(
  val id: String,
  val name: String,
  val url: String,
  val files: Int,
  val state: String?,
  val folders: Int,
  val failedFolders: Int,
  val error: String?,
)

data class SetupOverview(val tokenSet: Boolean, val sources: List<SetupSource>)

/** What the setup page can do; the repository implements it. */
interface SetupActions {
  suspend fun overview(): SetupOverview
  suspend fun setToken(token: String)
  suspend fun addSource(name: String, url: String)
  suspend fun removeSource(id: String)
  suspend fun refreshAll()
  suspend fun importArchive(archive: EntertainmentArchive, mode: ImportMode)
  fun preview(archive: EntertainmentArchive): ImportPreview
  /** The export file. It never holds credentials. */
  suspend fun exportArchive(): ByteArray
}

/**
 * The phone-facing setup page. It runs only between [start] and [stop], on the LAN address. Every
 * API request needs the six-digit code from the TV screen; the page itself holds no data.
 */
class SetupServer internal constructor(
  private val actions: SetupActions,
  private val page: () -> ByteArray,
  private val address: () -> String? = ::lanAddress,
  private val clock: () -> Long = System::currentTimeMillis,
) {
  private val mutableState = MutableStateFlow<SetupState?>(null)
  val state: StateFlow<SetupState?> = mutableState.asStateFlow()

  private var server: Server? = null
  private val random = SecureRandom()
  private var failures = 0
  private var lockedUntil = 0L
  private val busy = ReentrantLock()
  /** The last uploaded export and the token that applies exactly it. */
  private class Upload(val token: String, val archive: EntertainmentArchive)

  @Volatile private var pending: Upload? = null

  /** Starts on a free port. Throws [IOException] without a LAN connection. */
  @Synchronized
  fun start(): SetupState {
    mutableState.value?.let { return it }
    val host = address() ?: throw IOException("Connect the TV to Wi-Fi or Ethernet first.")
    val started = Server(host)
    started.setAsyncRunner(BoundedRunner())
    started.start(NanoHTTPD.SOCKET_READ_TIMEOUT, true)
    server = started
    failures = 0
    lockedUntil = 0
    return SetupState("http://$host:${started.listeningPort}/", newCode()).also { mutableState.value = it }
  }

  @Synchronized
  fun stop() {
    server?.stop()
    server = null
    pending = null
    mutableState.value = null
  }

  /** The address for a QR code, or null while stopped. */
  fun qrUrl(): String? = mutableState.value?.qrUrl

  private fun newCode() = "%06d".format(random.nextInt(1_000_000))

  private fun newToken() = ByteArray(16).also(random::nextBytes).joinToString("") { "%02x".format(it) }

  private fun acted(text: String) {
    mutableState.value = mutableState.value?.copy(lastAction = text)
  }

  /** Null when the code is right, else the reason to refuse. Only a wrong code counts as a try. */
  @Synchronized
  private fun refusal(code: String?): NanoHTTPD.Response.IStatus? {
    val current = mutableState.value ?: return NanoHTTPD.Response.Status.FORBIDDEN
    if (clock() < lockedUntil) return TooManyRequests
    if (code.isNullOrEmpty()) return NanoHTTPD.Response.Status.UNAUTHORIZED
    if (MessageDigest.isEqual(code.toByteArray(), current.code.toByteArray())) {
      failures = 0
      return null
    }
    if (++failures >= ATTEMPTS) {
      failures = 0
      lockedUntil = clock() + LOCK_MILLIS
      mutableState.value = current.copy(code = newCode(), lastAction = "Too many wrong codes. The code changed.")
    }
    return NanoHTTPD.Response.Status.UNAUTHORIZED
  }

  /** At most [CONNECTIONS] requests run at once and a few wait; the rest are closed. */
  private class BoundedRunner : NanoHTTPD.AsyncRunner {
    private val open = ConcurrentHashMap.newKeySet<NanoHTTPD.ClientHandler>()
    private val pool =
      ThreadPoolExecutor(
        CONNECTIONS, CONNECTIONS, 10, TimeUnit.SECONDS, ArrayBlockingQueue(WAITING),
        { task -> Thread(task, "myra-setup").apply { isDaemon = true } },
      ).apply { allowCoreThreadTimeOut(true) }

    override fun exec(handler: NanoHTTPD.ClientHandler) {
      open.add(handler)
      try {
        pool.execute(handler)
      } catch (_: RejectedExecutionException) {
        handler.close()
        open.remove(handler)
      }
    }

    override fun closed(handler: NanoHTTPD.ClientHandler) {
      open.remove(handler)
    }

    override fun closeAll() {
      open.forEach { it.close() }
      pool.shutdown()
    }
  }

  private object TooManyRequests : NanoHTTPD.Response.IStatus {
    override fun getDescription() = "429 Too Many Requests"
    override fun getRequestStatus() = 429
  }

  private inner class Server(private val host: String) : NanoHTTPD(host, 0) {
    override fun serve(session: IHTTPSession): Response {
      // Only a number to check against: nothing is ever allocated from it.
      val length = session.headers["content-length"]?.toLongOrNull() ?: 0
      var consumed = false
      fun body(limit: Int): ByteArray {
        if (length < 0 || length > limit) throw TooLarge()
        val received = ByteArrayOutputStream()
        val chunk = ByteArray(CHUNK)
        while (received.size() < length) {
          val count = session.inputStream.read(chunk, 0, minOf(chunk.size.toLong(), length - received.size()).toInt())
          if (count < 0) throw IOException("The upload was interrupted.")
          received.write(chunk, 0, count)
        }
        consumed = true
        return received.toByteArray()
      }
      val response = try {
        route(session, ::body)
      } catch (_: TooLarge) {
        error(Response.Status.PAYLOAD_TOO_LARGE, "The upload is too large (limit 20 MB).")
      } catch (failure: Exception) {
        val known = failure is ArchiveException || failure is IllegalArgumentException ||
          failure is IOException || failure is DirectoryException
        error(
          if (known) Response.Status.BAD_REQUEST else Response.Status.INTERNAL_ERROR,
          failure.message ?: "The request failed.",
        )
      }
      // An unread body would be parsed as the next request, so the connection ends here.
      if (!consumed && (length != 0L || "transfer-encoding" in session.headers)) response.closeConnection(true)
      response.addHeader("Cache-Control", "no-store")
      response.addHeader("X-Content-Type-Options", "nosniff")
      response.addHeader("X-Frame-Options", "DENY")
      return response
    }

    private fun route(session: IHTTPSession, body: (Int) -> ByteArray): Response {
      // A name that resolves to the TV (DNS rebinding) is refused.
      if (session.headers["host"] != "$host:$listeningPort") {
        return error(Response.Status.FORBIDDEN, "Open the address shown on the TV.")
      }
      val path = session.uri
      if (session.method == Method.GET && path == "/") {
        val bytes = page()
        return newFixedLengthResponse(
          Response.Status.OK, "text/html; charset=utf-8", bytes.inputStream(), bytes.size.toLong(),
        )
      }
      if (!path.startsWith("/api/")) return error(Response.Status.NOT_FOUND, "Not found.")
      // Checked before any of the body is read.
      refusal(session.headers["x-myra-code"] ?: session.parameters["code"]?.firstOrNull())?.let {
        return error(it, if (it === TooManyRequests) "Too many wrong codes. Wait, then use the new code." else "Wrong code.")
      }
      if (path == "/api/state" && session.method == Method.GET) return overview()
      if (path == "/api/export" && session.method == Method.GET) return export()
      if (session.method != Method.POST) return error(Response.Status.NOT_FOUND, "Not found.")
      if (!busy.tryLock()) return error(Response.Status.CONFLICT, "The TV is still working. Try again.")
      try {
        val form =
          if (session.headers["content-type"]?.startsWith("application/x-www-form-urlencoded") == true) {
            body(FORM_LIMIT).decodeToString().split('&').filter { it.isNotEmpty() }.associate {
              val name = it.substringBefore('=')
              val value = it.substringAfter('=', "")
              URLDecoder.decode(name, "UTF-8") to URLDecoder.decode(value, "UTF-8")
            }
          } else emptyMap()
        return runBlocking {
          when (path) {
            "/api/token" -> {
              actions.setToken(form["token"].orEmpty())
              done(if (form["token"].isNullOrBlank()) "TMDB token removed" else "TMDB token saved")
            }
            "/api/sources" -> {
              val name = form["name"].orEmpty()
              actions.addSource(name, form["url"].orEmpty())
              done("Added source $name")
            }
            "/api/sources/remove" -> {
              actions.removeSource(form["id"].orEmpty())
              done("Removed a source")
            }
            "/api/refresh" -> {
              actions.refreshAll()
              done("Refresh started")
            }
            "/api/import/preview" -> {
              pending = null
              val archive = ArchiveReader.read(body(ArchiveReader.MAXIMUM_BYTES))
              val preview = actions.preview(archive)
              val upload = Upload(newToken(), archive)
              pending = upload
              acted("Export received")
              json(buildJsonObject {
                put("ok", true)
                put("token", upload.token)
                putJsonObject("preview") {
                  put("watchlist", preview.watchlist)
                  put("watched", preview.watched)
                  put("history", preview.history)
                  put("ratings", preview.ratings)
                  put("notes", preview.notes)
                  put("collections", preview.collections)
                  put("sources", preview.sources)
                }
              })
            }
            "/api/import/apply" -> {
              val mode = when (form["mode"]) {
                "merge" -> ImportMode.MERGE
                "replace" -> ImportMode.REPLACE
                else -> throw IllegalArgumentException("Choose merge or replace.")
              }
              val upload = pending?.takeIf { it.token == form["token"] }
                ?: throw IllegalArgumentException("Upload the export again.")
              actions.importArchive(upload.archive, mode)
              pending = null
              done("Import finished")
            }
            else -> error(Response.Status.NOT_FOUND, "Not found.")
          }
        }
      } finally {
        busy.unlock()
      }
    }

    private fun overview(): Response {
      val overview = runBlocking { actions.overview() }
      return json(buildJsonObject {
        put("ok", true)
        put("tokenSet", overview.tokenSet)
        putJsonArray("sources") {
          for (source in overview.sources) addJsonObject {
            put("id", source.id)
            put("name", source.name)
            put("url", source.url)
            put("files", source.files)
            source.state?.let { put("state", it) }
            put("folders", source.folders)
            put("failedFolders", source.failedFolders)
            source.error?.let { put("error", it) }
          }
        }
      })
    }

    private fun export(): Response {
      val bytes = runBlocking { actions.exportArchive() }
      val time = Instant.ofEpochMilli(clock()).atZone(ZoneId.systemDefault()).format(BACKUP_TIME)
      val response = newFixedLengthResponse(
        Response.Status.OK, "application/json; charset=utf-8", bytes.inputStream(), bytes.size.toLong(),
      )
      response.addHeader("Content-Disposition", "attachment; filename=\"myra-tv-backup-$time.json\"")
      acted("Backup downloaded")
      return response
    }

    private fun done(action: String): Response {
      acted(action)
      return json(buildJsonObject { put("ok", true); put("message", action) })
    }

    private fun json(value: JsonObject, status: Response.IStatus = Response.Status.OK): Response =
      newFixedLengthResponse(status, "application/json; charset=utf-8", value.toString())

    private fun error(status: Response.IStatus, message: String) =
      json(buildJsonObject { put("ok", false); put("error", message) }, status)
  }

  private class TooLarge : Exception()

  private companion object {
    val BACKUP_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmm", Locale.US)
    const val ATTEMPTS = 5
    const val LOCK_MILLIS = 30_000L
    const val FORM_LIMIT = 64_000
    const val CHUNK = 64 * 1024
    const val CONNECTIONS = 4
    const val WAITING = 8
  }
}
