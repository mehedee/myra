@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.mehedee.myra.tv.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import com.mehedee.myra.tv.player.ExternalPlayer
import com.mehedee.myra.tv.player.PlaybackRequest
import com.mehedee.myra.tv.player.PlayerPreferences
import com.mehedee.myra.tv.player.PlayerScreen
import com.mehedee.myra.tv.ui.model.HeroItem
import com.mehedee.myra.tv.ui.model.LibraryUiSource
import com.mehedee.myra.tv.ui.sample.SampleLibrary
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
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

  /** A library whose hero goes away for good once it is turned down. */
  private class NoSecondPick(private val sample: SampleLibrary = SampleLibrary()) : LibraryUiSource by sample {
    private val turnedDown = MutableStateFlow(false)
    override fun home() = sample.home().combine(turnedDown) { feed, gone ->
      val hero: HeroItem? = feed.hero?.let { HeroItem(it.card.copy(resume = null), "Tonight's pick") }
      feed.copy(hero = if (gone) null else hero)
    }

    override suspend fun deferPick(titleId: String) {
      turnedDown.value = true
    }
  }

  private fun dismissTheHero() {
    launch(NoSecondPick())
    press(Key.DirectionRight, 2)
    press(Key.DirectionCenter)
    choose("Not tonight")
    rule.onNodeWithTag("hero:play").assertDoesNotExist()
  }

  @Test
  fun focusMovesToTheFirstRowWhenTheHeroGoes() {
    dismissTheHero()
    rule.onNode(isFocused()).assert(hasTestTagStartingWith("upnext:"))
  }

  @Test
  fun backAndTheRailStillWorkWithoutAHero() {
    dismissTheHero()
    val first = focusedTag()
    // Down a row: Back returns to the first one, and Back again opens the rail.
    press(Key.DirectionDown)
    back()
    assertFocused(first)
    back()
    assertFocused("rail:home")
    press(Key.DirectionRight)
    assertFocused(first)
  }

  private fun back() {
    rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
    settle()
  }

  private fun focusedTag(): String = rule.onNode(isFocused()).fetchSemanticsNode().config[SemanticsProperties.TestTag]

  private fun hasTestTagStartingWith(prefix: String) = SemanticsMatcher("test tag starts with $prefix") {
    it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(prefix) == true
  }

  @Test
  fun leftFromTheMoviesHeroAndTilesOpensTheRail() {
    launch()
    press(Key.DirectionLeft)
    press(Key.DirectionDown)
    press(Key.DirectionCenter)
    assertFocused("hero:play")
    press(Key.DirectionLeft)
    assertFocused("rail:movies")
    press(Key.DirectionRight)
    press(Key.DirectionDown, 2)
    assertFocused("genres:all")
    press(Key.DirectionLeft)
    assertFocused("rail:movies")
  }

  @Test
  fun notTonightTurnsASuggestionDownAndKeepsTheFocus() {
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
    longPressOk()
    choose("Not tonight")
    assertEquals(1, deferred.size)
    assertFocused("hero:play")
  }
}
