package com.mehedee.myra.tv.player.vlc

import androidx.media3.common.PlaybackException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VlcTest {
  @Test fun handsOffFormatAndDecoderErrors() {
    listOf(
      PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
      PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
      PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
      PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
    ).forEach { assertTrue("code $it", VlcHandoff.shouldHandOff(it, autoSwitch = true)) }
  }

  @Test fun keepsNetworkErrorsAndRespectsTheSetting() {
    assertFalse(VlcHandoff.shouldHandOff(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, true))
    assertFalse(VlcHandoff.shouldHandOff(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, true))
    assertFalse(VlcHandoff.shouldHandOff(PlaybackException.ERROR_CODE_DECODER_INIT_FAILED, false))
  }

  @Test fun spotsTracksThatCannotPlay() {
    assertTrue(VlcHandoff.hasUnplayableTracks(true, false, true, true))
    assertTrue(VlcHandoff.hasUnplayableTracks(true, true, true, false))
    assertFalse(VlcHandoff.hasUnplayableTracks(true, true, true, true))
    assertFalse(VlcHandoff.hasUnplayableTracks(false, false, true, true))
  }

  @Test fun readsTheVlcPosition() {
    val result = VlcResults.toResult("u", 0, null, VlcReturn(120_000, 600_000))!!
    assertEquals(120_000, result.positionMs)
    assertEquals(600_000, result.durationMs)
    assertFalse(result.completed)
    assertFalse(result.playedNext)
  }

  @Test fun marksTheEndCompleted() {
    assertTrue(VlcResults.toResult("u", 0, null, VlcReturn(598_000, 600_000))!!.completed)
  }

  // Changed on purpose: a position 0 from VLC is no longer taken as the user going back to the start.
  // VLC fills it from its service, so 0 also means that nothing loaded, and it must not lower progress.
  @Test fun aZeroPositionFromASuccessfulResultIsNotRealPlayback() {
    val result = VlcResults.toResult("u", 90_000, 600_000, VlcReturn(0, 600_000))!!
    assertEquals(90_000, result.positionMs)
    assertFalse(result.advanced)
  }

  @Test fun keepsTheStartPositionWhenVlcReportsNothing() {
    listOf(VlcReturn(null, null), VlcReturn(-1, -1)).forEach {
      val result = VlcResults.toResult("u", 90_000, 600_000, it)!!
      assertEquals(90_000, result.positionMs)
      assertEquals(600_000, result.durationMs)
      assertFalse(result.completed)
      assertFalse(result.advanced)
    }
  }

  @Test fun anEmptyOkResultWithoutDurationIsIgnored() {
    // RESULT_OK, a position but no duration: VLC's service had not loaded the media.
    val result = VlcResults.toResult("u", 90_000, 600_000, VlcReturn(5_000, 0))!!
    assertEquals(90_000, result.positionMs)
    assertFalse(result.advanced)
  }

  // Changed on purpose: a failed or cancelled result used to come back as a result that kept the start
  // position. It still stamped the title's history; it now returns null, so nothing is written.
  @Test fun failedOrCancelledResultsWriteNoHistoryAtAll() {
    // 0 is RESULT_CANCELED. VideoPlayerActivity: RESULT_FIRST_USER (1) + 1 connection failed, + 2 playback error, + 3 video track lost.
    listOf(0, 2, 3, 4).forEach { code ->
      assertNull("code $code", VlcResults.toResult("u", 90_000, 600_000, VlcReturn(30_000, 600_000, success = false, resultCode = code)))
    }
    assertNull(VlcResults.toResult("u", 0, null, VlcReturn(0, 0, success = false)))
  }

  @Test fun aFailureResultWithADurationDoesNotLeakItIntoAResult() {
    assertNull(VlcResults.toResult("u", 0, 600_000, VlcReturn(null, 7_200_000, success = false, resultCode = 2)))
  }

  // Decision: RESULT_OK at position 0 keeps the old bookmark (the comment on VlcResults.toResult says so).
  @Test fun anOkResultAtPositionZeroKeepsTheOldBookmark() {
    val result = VlcResults.toResult("u", 90_000, 600_000, VlcReturn(0, 600_000))!!
    assertEquals(90_000, result.positionMs)
    assertFalse(result.advanced)
    assertFalse(result.completed)
  }

  @Test fun aRealResultBelowTheStartPositionCountsAsAdvanced() {
    // The user restarted the film in VLC and watched 10 minutes of it.
    val result = VlcResults.toResult("u", 3_000_000, 6_000_000, VlcReturn(600_000, 6_000_000))!!
    assertEquals(600_000, result.positionMs)
    assertTrue(result.advanced)
  }

  @Test fun aTitleThatPlayedToTheEndIsCompleted() {
    val result = VlcResults.toResult("u", 3_000_000, 6_000_000, VlcReturn(5_995_000, 6_000_000))!!
    assertTrue(result.completed)
    assertTrue(result.advanced)
  }

  @Test fun theLauncherRetriesOnceWithThePackageOnlyIntent() {
    var direct = 0
    var fallback = 0
    val started = VlcLaunch.start({ direct++; throw SecurityException("no") }, { fallback++ })
    assertTrue(started)
    assertEquals(1, direct)
    assertEquals(1, fallback)
  }

  @Test fun theLauncherReportsFailureWhenBothAttemptsAreRefused() {
    var fallback = 0
    val started = VlcLaunch.start({ throw SecurityException("no") }, { fallback++; throw SecurityException("no") })
    assertFalse(started)
    assertEquals(1, fallback)
  }

  @Test fun theLauncherDoesNotRetryAfterASuccess() {
    var fallback = 0
    assertTrue(VlcLaunch.start({}, { fallback++ }))
    assertEquals(0, fallback)
  }
}
