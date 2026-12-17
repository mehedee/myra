@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.mehedee.myra.tv.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.onNodeWithText
import com.mehedee.myra.tv.player.ExternalPlayer
import com.mehedee.myra.tv.player.PlaybackRequest
import com.mehedee.myra.tv.player.PlayerPreferences
import com.mehedee.myra.tv.player.PlayerScreen
import com.mehedee.myra.tv.ui.model.HeroItem
import com.mehedee.myra.tv.ui.model.LibraryUiSource
import com.mehedee.myra.tv.ui.sample.SampleLibrary
import kotlinx.coroutines.flow.map
import org.junit.Assert.assertEquals
import org.junit.Test

/** Faults seen on the real TV. */
class RemoteFixesTest : TvTest() {
  private var exited = 0
  private val holding = ArrayList<Boolean>()

  private fun player() {
    val noVlc = object : ExternalPlayer {
      override val isInstalled = false
      override fun launch(request: PlaybackRequest) = false
    }
    rule.setContent {
      PlayerScreen(
        PlaybackRequest("http://myra.invalid/film.mkv", "Film"), PlayerPreferences(), {}, { exited++ }, noVlc,
        onHoldingMedia = { holding.add(it) },
      )
    }
    settle()
  }

  @Test
  fun backHidesTheControlsThenLeavesWhileStillLoading() {
    player()
    rule.onNodeWithText("Loading…").assertExists()
    press(Key.Back)
    assertEquals(0, exited)
    press(Key.Back)
    assertEquals(1, exited)
    assertEquals(listOf(true, false), holding)
  }

  @Test
  fun backClosesTheOptionsPanelFirst() {
    player()
    press(Key.DirectionDown)
    rule.onNodeWithText("Audio").assertExists()
    press(Key.Back)
    rule.onNodeWithText("Audio").assertDoesNotExist()
    assertEquals(0, exited)
    press(Key.Back, 2)
    assertEquals(1, exited)
  }

  @Test
  fun leftFromTheHeroAndFromAnyRowOpensTheRailAtOnce() {
    launch()
    assertFocused("hero:play")
    press(Key.DirectionLeft)
    assertFocused("rail:home")
    press(Key.DirectionRight)
    for (row in 1..6) {
      press(Key.DirectionDown)
      press(Key.DirectionLeft)
      assertFocused("rail:home")
      press(Key.DirectionRight)
    }
  }

  @Test
  fun leftFromALibraryChipOpensTheRail() {
    launch()
    press(Key.DirectionLeft)
    press(Key.DirectionDown)
    press(Key.DirectionCenter)
    press(Key.DirectionUp)
    assertFocused("library:All")
    press(Key.DirectionLeft)
    assertFocused("rail:movies")
  }

  @Test
  fun notTonightTurnsASuggestionDownAndReturnsToPlay() {
    val sample = SampleLibrary()
    val deferred = ArrayList<String>()
    val source = object : LibraryUiSource by sample {
      override fun home() = sample.home().map { feed ->
        feed.copy(hero = HeroItem(feed.hero!!.card.copy(resume = null), "Tonight's pick"))
      }
      override suspend fun deferPick(titleId: String) {
        deferred.add(titleId)
      }
    }
    launch(source)
    press(Key.DirectionRight, 3)
    assertFocused("hero:dismiss")
    press(Key.DirectionCenter)
    assertEquals(1, deferred.size)
    assertFocused("hero:play")
  }
}
