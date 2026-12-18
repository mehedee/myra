package com.mehedee.myra.tv.library

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.mehedee.myra.tv.core.Title
import com.mehedee.myra.tv.core.home.TitleRecordFactory
import com.mehedee.myra.tv.core.search.FuzzySearchIndex
import com.mehedee.myra.tv.core.search.SearchDocument
import com.mehedee.myra.tv.data.MyraRepository
import com.mehedee.myra.tv.data.db.MyraDatabase
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Times the cold-start rebuild over a library of real size. Prints a table; run with
 * `./gradlew :app:testDebugUnitTest --tests '*StartupBenchmarkTest*' -i`.
 */
@RunWith(RobolectricTestRunner::class)
class StartupBenchmarkTest {
  // The Android stubs hide java.lang.management, so the JDK's thread bean is reached by reflection.
  private val bean: Any = Class.forName("java.lang.management.ManagementFactory").getMethod("getThreadMXBean").invoke(null)!!
  private val beanType = Class.forName("com.sun.management.ThreadMXBean")
  private val allIds = beanType.getMethod("getAllThreadIds")
  private val bytesOf = beanType.getMethod("getThreadAllocatedBytes", Long::class.javaPrimitiveType)

  private fun allocated(): Long =
    (allIds.invoke(bean) as LongArray).sumOf { (bytesOf.invoke(bean, it) as Long).coerceAtLeast(0) }

  private class Run(val name: String, val millis: Long, val bytes: Long)

  private val runs = ArrayList<Run>()

  private fun <T> phase(name: String, block: () -> T): T {
    val bytes = allocated()
    val start = System.nanoTime()
    val result = block()
    runs.add(Run(name, (System.nanoTime() - start) / 1_000_000, allocated() - bytes))
    return result
  }

  @Test
  fun coldRebuild() = runBlocking<Unit> {
    val context: Context = ApplicationProvider.getApplicationContext()
    val db = Room.databaseBuilder(context, MyraDatabase::class.java, "bench-${System.nanoTime()}.db")
      .addCallback(MyraDatabase.generationTriggers).build()
    val titles = LibraryFixture.seed(db)
    val repository = MyraRepository.over(context, db, File(context.cacheDir, "bench"))
    val folder = File(context.cacheDir, "bench-${System.nanoTime()}").apply { mkdirs() }
    val scope = CoroutineScope(SupervisorJob())

    fun library(cache: CatalogueCache? = null) =
      RepositoryLibrary(RepositoryData(repository), File(folder, "home.json"), folder, scope = scope, catalogueCache = cache)

    // The path every cold start takes, once to warm the JIT, then measured.
    repeat(WARMUPS) { library().rebuild() }
    runs.clear()
    val rebuilt = ArrayList<Catalogue>()
    repeat(3) {
      val library = library()
      phase("full rebuild (RepositoryLibrary.rebuild)") { runBlocking { library.rebuild() } }
      rebuilt.add(library.currentCatalogue!!)
    }

    // The same phases one at a time, from titles held in memory.
    val all = ArrayList<Title>()
    phase("  read titles from the database") { runBlocking { repository.forEachTitleBatch { all.addAll(it) } } }
    val libraries = db.sources().all().associate { it.id to (it.library ?: it.name) }
    val factory = TitleRecordFactory { libraries[it.sourceId] ?: it.sourceName }
    phase("  records (facets, categories)") { all.map { factory.record(it) } }
    val documents = phase("  search documents") { all.map { SearchDocument.of(it) } }
    phase("  search keys (normalise, sort)") { FuzzySearchIndex(documents) }

    // The saved catalogue.
    val cache = CatalogueCache(File(folder, "catalogue.cache"), 1)
    val catalogue = rebuilt.last()
    val stamp = CatalogueCache.Stamp(repository.catalogueGeneration(), libraries)
    phase("save catalogue cache") { cache.write(catalogue, stamp) }
    val loaded = phase("load catalogue cache") { cache.read() }!!
    println("BENCH cache file ${File(folder, "catalogue.cache").length() / 1024} KB")

    println("BENCH titles=$titles files=${db.files().count()} metadata=" +
      "${db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM metadata").use { it.moveToFirst(); it.getInt(0) }}")
    for (run in runs) println("BENCH %-44s %7d ms %8.1f MB allocated".format(run.name, run.millis, run.bytes / 1_048_576.0))
    assertEquals(titles, all.size)
    assertEquals(catalogue.index.records, loaded.catalogue.index.records)
    scope.cancel()
    db.close()
  }

  private companion object {
    const val WARMUPS = 1
  }
}
