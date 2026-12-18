@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.mehedee.myra.tv.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.onNodeWithText
import com.mehedee.myra.tv.player.ExternalPlayer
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
  private val prompt = "Still watching? Press any button to continue."

  private fun player() {
    val noVlc = object : ExternalPlayer {
      override val isInstalled = false
      override fun launch(request: PlaybackRequest) = false
    }
    rule.setContent {
      PlayerScreen(
        PlaybackRequest("http://myra.invalid/film.mkv", "Film"), PlayerPreferences(), {}, { exits++ }, noVlc,
        viewing = viewing,
      )
    }
    settle()
  }

  @Test
  fun anyKeyAnswersTheStillWatchingPromptAndDoesNothingElse() {
    player()
    repeat(StillWatching.EPISODES) { viewing.stillWatching.onAutoPlayed() }
    now = StillWatching.IDLE_MS
    assertTrue(viewing.stillWatching.tick())
    settle()
    rule.onNodeWithText(prompt).assertExists()
    // Back would leave the player; here it only answers the prompt.
    press(Key.Back)
    assertEquals(0, exits)
    assertEquals(StillWatchingState.WATCHING, viewing.stillWatching.state.value)
    rule.onNodeWithText(prompt).assertDoesNotExist()
    // The next Back works as usual again.
    press(Key.Back, 2)
    assertEquals(1, exits)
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
}
