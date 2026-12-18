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
