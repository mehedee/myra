package com.mehedee.myra.tv.ui

import com.mehedee.myra.tv.ui.model.EpisodeItem
import com.mehedee.myra.tv.ui.model.nextForAutoplay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AutoplayTest {
  private val first = EpisodeItem("one", 1, 1, "Arrival", versionId = "file1")
  private val second = EpisodeItem("two", 1, 2, "Return", versionId = "file2")
  private val third = EpisodeItem("three", 1, 3, "Reunion", versionId = "file3")

  @Test
  fun onlyTheImmediatePlayableSuccessorCanAutoplay() {
    val season = listOf(first, second)
    assertEquals(second, season.nextForAutoplay(first.id))
    assertNull(season.nextForAutoplay(second.id))
    assertNull(season.nextForAutoplay("unknown"))
    assertNull(listOf(first, second.copy(versionId = null)).nextForAutoplay(first.id))
    assertNull(listOf(first, second.copy(season = 2)).nextForAutoplay(first.id))
  }

  @Test
  fun neitherExplicitNorImplicitGapsAreSkipped() {
    val missing = second.copy(missing = true, versionId = null)
    assertNull(listOf(first, missing, third).nextForAutoplay(first.id))
    assertNull(listOf(first, third).nextForAutoplay(first.id))
  }
}
