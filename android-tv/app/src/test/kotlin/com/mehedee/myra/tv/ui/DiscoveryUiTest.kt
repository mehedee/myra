@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.mehedee.myra.tv.ui

import org.junit.Assert.assertTrue
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.MutableStateFlow
import com.mehedee.myra.tv.ui.shell.TitleLink
import com.mehedee.myra.tv.ui.shell.PlaybackHost
import com.mehedee.myra.tv.ui.shell.Completion
import androidx.compose.runtime.Composable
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
    override suspend fun thumbPrompt(titleId: String, url: String) = ThumbPrompt(titleId, "The Last Orbit")
    override suspend fun setThumb(titleId: String, thumb: Thumb?) { thumbs += titleId to thumb }
  }

  /** A player that has just marked a film finished. */
  private class Player : PlaybackHost {
    private val finished = MutableStateFlow<Completion?>(Completion("movie|the last orbit|2025", "orbit.mkv"))
    override val active = false
    override val titleRequest: TitleLink? = null
    override fun titleShown() {}
    override val completion: StateFlow<Completion?> = finished
    override fun completionShown(shown: Completion) { finished.compareAndSet(shown, null) }
    @Composable override fun Screen() {}
  }

  private fun advance(millis: Long) {
    rule.mainClock.advanceTimeBy(millis)
    settle()
  }

  /** Thumbs, trailer, Watchlist and "Not tonight" are one press away, under More. */
  @Test fun theHeroHasThreeButtonsAndMoreHoldsTheRest() {
    val source = Finished()
    launch(source)
    press(Key.DirectionRight)
    assertFocused("hero:details")
    press(Key.DirectionRight)
    assertFocused("hero:more")
    press(Key.DirectionRight)
    assertFocused("hero:more")
    press(Key.DirectionCenter)
    listOf("Add to Watchlist", "Not tonight", "Trailer").forEach { rule.onNodeWithText(it).assertExists() }
    choose("Thumbs up")
    assertEquals(Thumb.UP, source.thumbs.single().second)
    assertFocused("hero:more")
  }

  @Test fun aCardThatKeepsFocusShowsItsDetails() {
    launch()
    press(Key.DirectionDown, 8)
    advance(1_000)
    rule.onAllNodesWithTag("facts").assertCountEquals(1)
    rule.onNodeWithText("95% match").assertExists()
    shot("discovery_focused_info")
  }

  @Test fun titlePageRatesInOneButton() {
    launch()
    press(Key.DirectionDown, 8)
    press(Key.DirectionCenter)
    rule.onNodeWithText("Directed by Ana Rahman").assertExists()
    rule.onNodeWithTag("btn:rate").assertExists()
    rule.onNodeWithTag("thumb:love").assertDoesNotExist()
    shot("discovery_title")
  }

  @Test fun seriesPageKeepsItsControlsBelowTheText() {
    launch()
    press(Key.DirectionRight)
    press(Key.DirectionCenter)
    rule.onNodeWithTag("series:about").assertExists()
    rule.onNodeWithTag("series:match").assertExists()
    rule.onNodeWithText("44 min episodes · Created by Ana Rahman").assertExists()
    val about = rule.onNodeWithTag("series:about").getUnclippedBoundsInRoot()
    val buttons = rule.onNodeWithTag("btn:follow").getUnclippedBoundsInRoot()
    assertTrue("about ends at ${about.bottom}, the buttons start at ${buttons.top}", about.bottom <= buttons.top)
    // The trailer and the thumbs are under More.
    rule.onNodeWithTag("thumb:up").assertDoesNotExist()
    rule.onNodeWithTag("btn:more").assertExists()
    shot("discovery_series")
  }

  @Test fun seeAllOpensTheRowsTitlesWithItsFilters() {
    val request = BrowseRequest(
      "Drama for You", null,
      BrowseFilter(rule = PageRule(genre = "Drama"), sort = BrowseSort.RECOMMENDED, allKinds = true),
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
    // The genre is what the page is about: nothing is on, and nothing can take it off.
    rule.onNodeWithText("Filter and sort").assertExists()
    shot("discovery_browse_see_all")
    press(Key.DirectionUp)
    press(Key.DirectionCenter)
    rule.onNodeWithContentDescription("Sort, Recommended").assertExists()
  }

  private val onCard = hasTestTag("thumb:up") and hasAnyAncestor(hasTestTag("postplay"))

  @Test fun postPlayDoesNotTakeFocusAndUpMovesToIt() {
    val source = Finished()
    launch(source, Player())
    advance(1_000)
    rule.onNodeWithText("Did you like The Last Orbit?").assertExists()
    rule.onNodeWithText("Press Up to rate").assertExists()
    assertFocused("hero:play")
    shot("discovery_post_play")
    press(Key.DirectionUp)
    rule.onNode(onCard).assertIsFocused()
    press(Key.DirectionCenter)
    assertEquals(listOf("movie|the last orbit|2025" to Thumb.UP), source.thumbs.toList())
    rule.onNodeWithTag("postplay").assertDoesNotExist()
    assertFocused("hero:play")
  }

  @Test fun postPlayLeavesByItselfAndLeavesFocusAlone() {
    launch(Finished(), Player())
    press(Key.DirectionRight)
    assertFocused("hero:details")
    advance(POST_PLAY_MILLIS)
    rule.onNodeWithTag("postplay").assertDoesNotExist()
    assertFocused("hero:details")
  }

  @Test fun postPlayStaysWhileTheViewerIsOnIt() {
    launch(Finished(), Player())
    press(Key.DirectionUp)
    advance(POST_PLAY_MILLIS)
    rule.onNode(onCard).assertIsFocused()
    rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
    settle()
    rule.onNodeWithTag("postplay").assertDoesNotExist()
    assertFocused("hero:play")
  }
}
