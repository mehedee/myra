package com.mehedee.myra.tv.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ResumeGuardTest {
  private fun check(start: Long, seekable: Boolean, position: Long, vlc: Boolean = true, auto: Boolean = true) =
    ResumeGuard.check(start, seekable, position, vlc, auto)

  @Test fun anUnseekableFileHandsOffToVlcWhenItIsInstalledAndAllowed() {
    assertEquals(ResumeAction.HAND_OFF_TO_VLC, check(3_000_000, seekable = false, position = 0))
  }

  @Test fun withoutVlcOrWithAutoSwitchOffItPlaysFromTheStart() {
    assertEquals(ResumeAction.PLAY_FROM_START, check(3_000_000, false, 0, vlc = false))
    assertEquals(ResumeAction.PLAY_FROM_START, check(3_000_000, false, 0, auto = false))
  }

  @Test fun aSeekableFileThatLandedFarBelowTheStartCountsAsMissed() {
    assertEquals(ResumeAction.HAND_OFF_TO_VLC, check(3_000_000, seekable = true, position = 1_000))
  }

  @Test fun aSeekableFileThatLandedNearTheStartIsFine() {
    assertEquals(ResumeAction.NONE, check(3_000_000, true, 2_990_000))
    assertEquals(ResumeAction.NONE, check(3_000_000, true, 3_000_000))
  }

  // A 20 s start that lands at 0 used to pass: the fixed 30 s tolerance was larger than the start.
  @Test fun aShortStartThatLandedAtTheBeginningCountsAsMissed() {
    assertEquals(ResumeAction.HAND_OFF_TO_VLC, check(20_000, seekable = true, position = 0))
    assertEquals(ResumeAction.PLAY_FROM_START, check(20_000, true, 0, vlc = false))
    assertEquals(ResumeAction.NONE, check(20_000, true, 16_000))
    assertEquals(ResumeAction.HAND_OFF_TO_VLC, check(20_000, true, 14_000))
  }

  @Test fun theToleranceIsTenPercentBetweenFiveAndThirtySeconds() {
    assertEquals(5_000, ResumeGuard.tolerance(20_000))
    assertEquals(6_000, ResumeGuard.tolerance(60_000))
    assertEquals(30_000, ResumeGuard.tolerance(3_000_000))
    assertEquals(ResumeAction.NONE, check(120_000, true, 108_000))
    assertEquals(ResumeAction.HAND_OFF_TO_VLC, check(120_000, true, 107_000))
  }

  @Test fun aShortOrMissingStartNeverTriggersIt() {
    assertEquals(ResumeAction.NONE, check(0, false, 0))
    assertEquals(ResumeAction.NONE, check(ResumeGuard.MIN_RESUME_MS, false, 0))
    assertEquals(ResumeAction.PLAY_FROM_START, check(ResumeGuard.MIN_RESUME_MS + 1, false, 0, vlc = false))
  }
}

class SavedProgressTest {
  private fun result(position: Long, duration: Long = 6_000_000, advanced: Boolean = true, completed: Boolean = false) =
    PlaybackResult("u", position, duration, completed, advanced = advanced)

  @Test fun aHigherOrEqualPositionIsAlwaysSaved() {
    assertTrue(SavedProgress.shouldSave(1_000, result(2_000, advanced = false)))
    assertTrue(SavedProgress.shouldSave(1_000, result(1_000, advanced = false)))
    assertTrue(SavedProgress.shouldSave(null, result(0, advanced = false)))
  }

  @Test fun aLowerPositionNeedsRealPlaybackAndAKnownDuration() {
    assertFalse(SavedProgress.shouldSave(3_000_000, result(1_000, advanced = false)))
    assertFalse(SavedProgress.shouldSave(3_000_000, result(1_000, duration = 0)))
    assertTrue(SavedProgress.shouldSave(3_000_000, result(1_000)))
  }

  @Test fun aCompletedTitleIsAlwaysSaved() {
    assertTrue(SavedProgress.shouldSave(5_990_000, result(5_000, advanced = false, completed = true)))
  }
}

class ResumeOutcomeTest {
  private fun result(
    failedStart: Long? = 3_000_000,
    seeked: Boolean = false,
    position: Long,
    duration: Long = 6_000_000,
    completed: Boolean = false,
    progressed: Boolean = false,
  ) = ResumeOutcome.result("u", failedStart, seeked, position, duration, completed, false, progressed)

  @Test fun aWorkingResumeReportsTheLivePosition() {
    val r = result(failedStart = null, position = 1_000, progressed = true)
    assertEquals(1_000, r.positionMs)
    assertTrue(r.advanced)
  }

  @Test fun aFailedResumeKeepsTheSavedStartWhilePlayingFromTheBeginning() {
    val r = result(position = 600_000, progressed = true)
    assertEquals(3_000_000, r.positionMs)
    assertFalse(r.advanced)
    assertFalse(r.completed)
  }

  @Test fun aFailedResumeThatPlayedPastTheStartSavesTheNewPosition() {
    val r = result(position = 3_500_000, progressed = true)
    assertEquals(3_500_000, r.positionMs)
    assertTrue(r.advanced)
  }

  @Test fun aFailedResumeWatchedToTheEndIsCompleted() {
    val r = result(position = 5_995_000, completed = true, progressed = true)
    assertTrue(r.completed)
    assertEquals(5_995_000, r.positionMs)
    assertTrue(SavedProgress.shouldSave(3_000_000, r))
  }

  @Test fun anExplicitSeekAfterAFailedResumeSavesTheLowPosition() {
    val r = result(seeked = true, position = 600_000, progressed = true)
    assertEquals(600_000, r.positionMs)
    assertTrue(r.advanced)
    assertTrue(SavedProgress.shouldSave(3_000_000, r))
  }

  @Test fun theKeptStartNeverLowersSavedProgress() {
    val r = result(position = 2_000, progressed = true)
    assertEquals(3_000_000, r.positionMs)
    assertTrue(SavedProgress.shouldSave(3_000_000, r)) // equal position: kept as it was
    assertFalse(SavedProgress.shouldSave(3_200_000, r))
  }
}
