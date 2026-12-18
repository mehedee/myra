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
    val db = Room.databaseBuilder(context, MyraDatabase::class.java, "bench-${System.nanoTime()}.db").build()
    val titles = LibraryFixture.seed(db)
    val repository = MyraRepository.over(context, db, File(context.cacheDir, "bench"))
    val libraries = db.sources().all().associate { it.id to (it.library ?: it.name) }

    // Warm the JIT the way a second launch would not: run the whole path once.
    repeat(WARMUPS) { rebuild(repository, libraries) }
    runs.clear()
    repeat(2) { rebuild(repository, libraries) }

    // Phases, from titles already in memory.
    val all = ArrayList<Title>()
    phase("read titles (queries + Title objects)") { runBlocking { repository.forEachTitleBatch { all.addAll(it) } } }
    val factory = TitleRecordFactory { libraries[it.sourceId] ?: it.sourceName }
    phase("records (facets, categories)") { all.map { factory.record(it) } }
    val documents = phase("search documents") { all.map { SearchDocument.of(it) } }
    phase("search keys (normalise, sort)") { FuzzySearchIndex(documents) }

    println("BENCH titles=$titles files=${runBlocking { db.files().count() }} metadata=" +
      "${db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM metadata").use { it.moveToFirst(); it.getInt(0) }}")
    for (run in runs) println("BENCH %-44s %7d ms %8.1f MB allocated".format(run.name, run.millis, run.bytes / 1_048_576.0))
    assertEquals(titles, all.size)
    db.close()
  }

  private fun rebuild(repository: MyraRepository, libraries: Map<String, String>) {
    val builder = Catalogue.Builder(null, libraries)
    phase("full rebuild (read + Builder + build)") {
      runBlocking {
        repository.forEachTitleBatch { batch -> batch.forEach(builder::add) }
        builder.build()
      }
    }
  }

  private companion object {
    const val WARMUPS = 1
  }
}
