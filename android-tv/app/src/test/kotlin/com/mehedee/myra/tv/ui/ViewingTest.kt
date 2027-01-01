@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.mehedee.myra.tv.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import com.mehedee.myra.tv.player.ExternalPlayer
import com.mehedee.myra.tv.player.NextUp
import com.mehedee.myra.tv.player.PlaybackRequest
import com.mehedee.myra.tv.player.PlayerPreferences
import com.mehedee.myra.tv.player.PlayerScreen
import com.mehedee.myra.tv.player.viewing.SleepOption
import com.mehedee.myra.tv.player.viewing.SleepTimerState
import com.mehedee.myra.tv.player.viewing.StillWatching
import com.mehedee.myra.tv.player.viewing.StillWatchingState
import com.mehedee.myra.tv.player.viewing.ViewingSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The player screen with the sleep timer and the "Still watching?" prompt, driven by remote keys. */
class ViewingTest : TvTest() {
  private var now = 0L
  private val viewing = ViewingSession(clock = { now })

  private fun player(episode: Boolean = false) {
    val noVlc = object : ExternalPlayer {
      override val isInstalled = false
      override fun launch(request: PlaybackRequest) = false
    }
    rule.setContent {
      PlayerScreen(
        if (!episode) PlaybackRequest("http://myra.invalid/film.mkv", "Film") else PlaybackRequest(
          "http://myra.invalid/e7.mkv", "Ember Tide", "S4 E7   ·   The Far Shore", startPositionMs = 50_000,
          durationHintMs = 60_000, creditsStartMs = 40_000,
          nextUp = NextUp("The Sounding", PlaybackRequest("http://myra.invalid/e8.mkv", "Ember Tide", "S4 E8   ·   The Sounding")),
        ),
        PlayerPreferences(), {}, { exits++ }, noVlc,
        viewing = viewing,
      )
    }
    settle()
  }

  @Test
  fun theStillWatchingPromptNeverShowsInAFilmAndAKeyStartsTheCountAgain() {
    player()
    repeat(StillWatching.EPISODES) { viewing.stillWatching.onAutoPlayed() }
    now = StillWatching.IDLE_MS
    assertTrue(viewing.stillWatching.tick())
    settle()
    // A film has no next episode, and a scene is never interrupted: no prompt, no pause.
    rule.onNodeWithText("Still watching?").assertDoesNotExist()
    press(Key.DirectionDown)
    assertEquals(StillWatchingState.WATCHING, viewing.stillWatching.state.value)
    assertEquals(0, viewing.stillWatching.autoPlayedEpisodes)
    assertEquals(0, exits)
  }

  @Test
  fun aKeyPressDismissesAFiredSleepTimer() {
    player()
    viewing.sleepTimer.start(SleepOption.MINUTES_15, "http://myra.invalid/film.mkv")
    now += 15 * 60_000L
    // The screen's own tick fires it.
    rule.mainClock.advanceTimeBy(1_000)
    rule.waitForIdle()
    assertEquals(SleepTimerState.Fired(SleepOption.MINUTES_15), viewing.sleepTimer.state.value)
    press(Key.DirectionDown)
    assertEquals(SleepTimerState.Off, viewing.sleepTimer.state.value)
  }

  @Test
  fun leavingTheScreenCancelsTheTimer() {
    player()
    viewing.sleepTimer.start(SleepOption.MINUTES_45, "http://myra.invalid/film.mkv")
    assertTrue(viewing.sleepTimer.state.value is SleepTimerState.Running)
    rule.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
    rule.waitForIdle()
    assertEquals(SleepTimerState.Off, viewing.sleepTimer.state.value)
  }

  @Test
  fun inTheRealScreenDownReachesPlayAMenuOpensAndBackClosesItThenTheControls() {
    player()
    press(Key.DirectionDown)
    assertFocused("player:PLAY")
    press(Key.DirectionLeft, 3)
    press(Key.DirectionCenter)
    rule.onNodeWithText("Subtitles").assertExists()
    press(Key.Back)
    rule.onNodeWithText("Subtitles").assertDoesNotExist()
    assertFocused("player:TRACKS")
    press(Key.Back)
    rule.onNodeWithTag("player:TRACKS").assertDoesNotExist()
    assertEquals(0, exits)
    press(Key.Back)
    assertEquals(1, exits)
  }

  @Test
  fun theSleepMenuStartsTheTimerOfTheScreen() {
    player()
    press(Key.DirectionDown)
    // A film has no Next button.
    press(Key.DirectionRight, 3)
    press(Key.DirectionCenter)
    choose("Sleep timer")
    assertFocused("sleep:MINUTES_30")
    press(Key.DirectionUp)
    press(Key.DirectionCenter)
    val running = viewing.sleepTimer.state.value as SleepTimerState.Running
    assertEquals(SleepOption.MINUTES_15, running.option)
    rule.onNodeWithText("Sleep timer").assertDoesNotExist()
  }

  private fun duePrompt() {
    repeat(StillWatching.EPISODES) { viewing.stillWatching.onAutoPlayed() }
    now = StillWatching.IDLE_MS
    assertTrue(viewing.stillWatching.tick())
    settle()
  }

  @Test
  fun theStillWatchingPromptShowsBetweenEpisodesAndKeepWatchingAnswersIt() {
    player(episode = true)
    duePrompt()
    rule.onNodeWithText("Still watching?").assertExists()
    rule.onNodeWithText("S4 E8", substring = true).assertExists()
    rule.onNodeWithText("Keep watching").assertIsFocused()
    press(Key.DirectionCenter)
    assertEquals(StillWatchingState.WATCHING, viewing.stillWatching.state.value)
    assertEquals(0, viewing.stillWatching.autoPlayedEpisodes)
    rule.onNodeWithText("Still watching?").assertDoesNotExist()
    assertEquals(0, exits)
  }

  @Test
  fun stopHereLeavesThePlayer() {
    player(episode = true)
    duePrompt()
    press(Key.DirectionRight)
    rule.onNodeWithText("Stop here").assertIsFocused()
    press(Key.DirectionCenter)
    assertEquals(1, exits)
  }
}
