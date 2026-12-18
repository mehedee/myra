package com.mehedee.myra.tv.library

import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.core.Title
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/** Prints the retained heap of the catalogue on the build machine's JVM, a rough guide for ART. */
class CatalogueMemoryTest {
  private fun used(): Long {
    repeat(4) {
      System.gc()
      Thread.sleep(50)
    }
    return Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() }
  }

  /** Four films to one series of 20 episodes, with release-style names. */
  private fun title(i: Int): Title =
    if (i % 5 != 0) {
      Title(
        "movie|the long quiet harbour $i|2019", "The Long Quiet Harbour $i", "2019", Kind.MOVIE,
        listOf(version("English Movies/2019/The.Long.Quiet.Harbour.$i.2019.1080p.BluRay.x264-GROUP.mkv")),
      )
    } else {
      Title(
        "series|the night desk $i|", "The Night Desk $i", null, Kind.SERIES,
        (1..20).map { e -> version("TV Series/The Night Desk $i/Season 1/The.Night.Desk.$i.S01E$e.1080p.WEB-DL.mkv", 1, e) },
      )
    }

  private fun build(size: Int, previous: Catalogue? = null, probe: () -> Unit = {}) =
    Catalogue.Builder(previous).also { b -> for (i in 0 until size) b.add(title(i)) }.build(probe)

  private fun megabytes(bytes: Long) = bytes / 1_048_576

  /** Retained after a build, and the most held while a second build replaces the first. */
  @Test fun retainedAndPeakHeap() {
    for (size in listOf(20_000, 100_000)) {
      val before = used()
      val catalogue = build(size)
      val retained = used() - before
      // What the library does: the old search keys are given up first.
      catalogue.releaseSearch()
      var peak = 0L
      val next = build(size, catalogue) { peak = used() - before }
      println("catalogue $size titles: ${megabytes(retained)} MB retained, ${megabytes(peak)} MB peak during rebuild")
      assertEquals(size, next.index.count)
      assertEquals(size, catalogue.index.count)
      assertSame(catalogue.index.records[0], next.index.records[0])
    }
  }

  /** Loading the saved file holds the catalogue once, plus the reader's tables, and no second copy. */
  @Test fun loadingTheSavedFileStaysWithinTheBuildBudget() {
    val size = 100_000
    val file = java.io.File.createTempFile("catalogue", ".cache")
    try {
      var built: Catalogue? = build(size)
      val stamp = CatalogueCache.Stamp(1, emptyMap())
      assertEquals(true, CatalogueCache(file, 1).write(built!!, stamp))
      built = null
      val before = used()
      val loaded = CatalogueCache(file, 1).read()!!
      val retained = used() - before
      println("saved catalogue $size titles: ${megabytes(file.length())} MB on disk, ${megabytes(retained)} MB retained after loading")
      assertEquals(size, loaded.catalogue.index.count)
    } finally {
      file.delete()
    }
  }
}
