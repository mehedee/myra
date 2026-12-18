package com.mehedee.myra.tv.player.viewing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StillWatchingTest {
  private var now = 0L
  private val watching = StillWatching { now }

  @Test fun thresholdsAreThreeEpisodesAndNinetyMinutes() {
    assertEquals(3, StillWatching.EPISODES)
    assertEquals(90 * 60_000L, StillWatching.IDLE_MS)
  }

  @Test fun threeAutoPlayedEpisodesAndNinetyIdleMinutesPausesAndPrompts() {
    repeat(3) { watching.onAutoPlayed() }
    now = StillWatching.IDLE_MS - 1
    assertFalse(watching.tick())
    now = StillWatching.IDLE_MS
    assertTrue(watching.tick())
    assertEquals(StillWatchingState.PROMPT, watching.state.value)
    assertFalse("pauses once", watching.tick())
  }

  @Test fun oneEpisodeIsNotEnoughHoweverLongTheWait() {
    watching.onAutoPlayed()
    now = 10 * StillWatching.IDLE_MS
    assertFalse(watching.tick())
    assertEquals(StillWatchingState.WATCHING, watching.state.value)
  }

  @Test fun threeEpisodesWithARecentKeyPressDoNotPrompt() {
    repeat(3) { watching.onAutoPlayed() }
    now = 80 * 60_000L
    assertFalse(watching.onKeyPress())
    now += 60 * 60_000L
    assertFalse(watching.tick())
  }

  @Test fun aKeyPressResetsTheEpisodeCountAsWell() {
    repeat(3) { watching.onAutoPlayed() }
    watching.onKeyPress()
    assertEquals(0, watching.autoPlayedEpisodes)
    now = 2 * StillWatching.IDLE_MS
    assertFalse(watching.tick())
  }

  @Test fun anyKeyAnswersThePromptAndStartsAgain() {
    repeat(3) { watching.onAutoPlayed() }
    now = StillWatching.IDLE_MS
    watching.tick()
    assertTrue("the key only answers the prompt", watching.onKeyPress())
    assertEquals(StillWatchingState.WATCHING, watching.state.value)
    now += StillWatching.IDLE_MS
    assertFalse(watching.tick())
    repeat(3) { watching.onAutoPlayed() }
    assertTrue(watching.tick())
  }

  @Test fun leavingThePlayerStartsTheCountAgain() {
    repeat(3) { watching.onAutoPlayed() }
    now = StillWatching.IDLE_MS - 1
    watching.reset()
    now += 10
    assertFalse(watching.tick())
    assertEquals(0, watching.autoPlayedEpisodes)
  }

  @Test fun theEndOfTheThirdEpisodePromptsBeforeTheFourthStarts() {
    // Two episodes went on by themselves; the third one ends after 90 idle minutes.
    repeat(2) { watching.onAutoPlayed() }
    now = StillWatching.IDLE_MS
    assertTrue(watching.askBeforeAutoPlay())
    assertEquals(StillWatchingState.PROMPT, watching.state.value)
    // The prompt stays until a key answers it, and nothing was counted for the fourth episode.
    assertTrue(watching.askBeforeAutoPlay())
    assertEquals(2, watching.autoPlayedEpisodes)
  }

  @Test fun anEarlierEndStillAutoPlays() {
    watching.onAutoPlayed()
    now = StillWatching.IDLE_MS
    assertFalse(watching.askBeforeAutoPlay())
    assertEquals(StillWatchingState.WATCHING, watching.state.value)
    // Not enough silence: the third transition still goes on.
    watching.onAutoPlayed()
    now = StillWatching.IDLE_MS + 1
    watching.onKeyPress()
    repeat(2) { watching.onAutoPlayed() }
    now += 1
    assertFalse(watching.askBeforeAutoPlay())
  }
}
