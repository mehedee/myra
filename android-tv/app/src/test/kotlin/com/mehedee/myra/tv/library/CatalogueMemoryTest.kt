package com.mehedee.myra.tv.library

import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.core.Title
import org.junit.Assert.assertEquals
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

  @Test fun retainedHeap() {
    for (size in listOf(20_000, 100_000)) {
      val before = used()
      val catalogue = Catalogue.Builder().also { b -> for (i in 0 until size) b.add(title(i)) }.build()
      println("catalogue $size titles: ${(used() - before) / 1_048_576} MB retained")
      assertEquals(size, catalogue.index.count)
    }
  }
}
