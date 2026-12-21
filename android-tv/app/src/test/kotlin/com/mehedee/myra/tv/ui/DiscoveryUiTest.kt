@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.mehedee.myra.tv.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import com.mehedee.myra.tv.core.recommend.Thumb
import com.mehedee.myra.tv.ui.model.*
import com.mehedee.myra.tv.ui.sample.SampleLibrary
import com.mehedee.myra.tv.ui.shell.POST_PLAY_MILLIS
import kotlinx.coroutines.flow.map
import org.junit.Assert.assertEquals
import org.junit.Test

class DiscoveryUiTest : TvTest() {
  private val sample = SampleLibrary()

  private inner class Finished : LibraryUiSource by sample {
    val thumbs = mutableListOf<Pair<String, Thumb?>>()
    private var asked = false
    override suspend fun thumbPrompt() =
      ThumbPrompt("movie|the last orbit|2025", "The Last Orbit").takeUnless { asked }.also { asked = true }
    override suspend fun setThumb(titleId: String, thumb: Thumb?) { thumbs += titleId to thumb }
  }

  private fun advance(millis: Long) {
    rule.mainClock.advanceTimeBy(millis)
    settle()
  }

  @Test fun heroShowsItsDetailsAndTakesAThumb() {
    launch()
    rule.onNodeWithText("95% match").assertExists()
    rule.onNodeWithText("Some journeys only go one way.").assertExists()
    shot("discovery_hero")
    press(Key.DirectionRight, 3)
    assertFocused("thumb:up")
    press(Key.DirectionCenter)
    rule.onNodeWithContentDescription("Thumbs up, selected").assertExists()
  }

  @Test fun aCardThatKeepsFocusShowsItsDetails() {
    launch()
    press(Key.DirectionDown, 3)
    advance(1_000)
    rule.onAllNodesWithTag("facts").assertCountEquals(2)
    shot("discovery_focused_info")
  }

  @Test fun titlePageHasThumbs() {
    launch()
    press(Key.DirectionDown, 3)
    press(Key.DirectionCenter)
    rule.onNodeWithText("Directed by Ana Rahman").assertExists()
    rule.onNodeWithTag("thumb:love").assertExists()
    shot("discovery_title")
  }

  @Test fun seriesPageHasTrailerThumbsAndMoreLikeThis() {
    launch()
    press(Key.DirectionRight, 5)
    press(Key.DirectionCenter)
    rule.onNodeWithTag("btn:trailer").assertExists()
    rule.onNodeWithTag("thumb:up").assertExists()
    rule.onNodeWithTag("series:about").assertExists()
    shot("discovery_series")
  }

  @Test fun seeAllOpensTheRowsTitlesWithItsFilters() {
    val request = BrowseRequest(
      "Drama for You", null,
      BrowseFilter(values = mapOf(Facet.Genre to setOf("Drama")), sort = BrowseSort.RECOMMENDED, allKinds = true),
    )
    val source = object : LibraryUiSource by sample {
      override fun home() = sample.home().map { feed ->
        HomeFeed(null, listOf(HomeRow("r", "Drama for You", RowStyle.Poster, feed.rows.first().items.take(1), seeAll = request)))
      }
    }
    launch(source)
    press(Key.DirectionRight)
    assertFocused("r:all")
    press(Key.DirectionCenter)
    rule.onNodeWithText("Sort: Recommended").assertExists()
    rule.onNodeWithTag("clear").assertExists()
    shot("discovery_browse_see_all")
    press(Key.DirectionUp, 8)
    press(Key.DirectionRight, 8)
    assertFocused("filters")
    press(Key.DirectionCenter)
    shot("discovery_browse_filters")
  }

  @Test fun postPlayTakesAThumb() {
    val source = Finished()
    launch(source)
    advance(1_000)
    rule.onNodeWithText("Did you like The Last Orbit?").assertExists()
    rule.onNode(hasTestTag("thumb:up") and hasAnyAncestor(hasTestTag("postplay"))).assertIsFocused()
    shot("discovery_post_play")
    press(Key.DirectionCenter)
    assertEquals(listOf("movie|the last orbit|2025" to Thumb.UP), source.thumbs.toList())
    rule.onNodeWithTag("postplay").assertDoesNotExist()
  }

  @Test fun postPlayLeavesByItself() {
    launch(Finished())
    advance(1_000)
    advance(POST_PLAY_MILLIS)
    rule.onNodeWithTag("postplay").assertDoesNotExist()
  }
}
