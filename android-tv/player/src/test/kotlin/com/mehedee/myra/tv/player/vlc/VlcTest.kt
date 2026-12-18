package com.mehedee.myra.tv.player.vlc

import androidx.media3.common.PlaybackException
import android.media.session.PlaybackState
import com.mehedee.myra.tv.player.PlaybackResult
import com.mehedee.myra.tv.player.SavedProgress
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

  private fun snap(position: Long, duration: Long = 600_000, playing: Boolean = false, at: Long = 1_000, speed: Float = 1f) =
    VlcSnapshot(position, duration, playing, speed, at)

  @Test fun aPausedSnapshotGivesItsPosition() {
    val result = VlcResults.toResult("u", 0, null, snap(120_000), now = 50_000)
    assertEquals(120_000, result.positionMs)
    assertEquals(600_000, result.durationMs)
    assertTrue(result.advanced)
    assertFalse(result.completed)
    assertFalse(result.playedNext)
  }

  @Test fun aPlayingSnapshotMovesOnAtItsSpeed() {
    val playing = snap(100_000, playing = true, at = 1_000, speed = 2f)
    assertEquals(100_000L + 20_000, playing.positionAt(11_000))
    assertEquals(120_000, VlcResults.toResult("u", 0, null, playing, now = 11_000).positionMs)
    // A paused one does not.
    assertEquals(100_000, snap(100_000).positionAt(99_000))
  }

  @Test fun theElapsedTimeStopsAtTheDuration() {
    assertEquals(600_000, snap(590_000, playing = true).positionAt(1_000_000))
  }

  @Test fun theEndIsCompletedAbove95PercentOrWithinTenSeconds() {
    assertTrue(VlcResults.toResult("u", 0, null, snap(570_000), 0).completed)
    assertFalse(VlcResults.toResult("u", 0, null, snap(569_000), 0).completed)
    assertTrue(VlcResults.toResult("u", 0, null, snap(5_995_000, 6_000_000), 0).completed)
    // Within 10 s of a long film, though under 95% cannot happen; the 95% rule alone covers a short clip.
    assertTrue(VlcResults.toResult("u", 3_000_000, null, snap(5_995_000, 6_000_000), 0).advanced)
  }

  @Test fun movementOfOneSecondOrLessIsNoProgress() {
    val still = VlcResults.toResult("u", 90_000, 600_000, snap(91_000), 0)
    assertFalse(still.advanced)
    assertEquals(90_000, still.positionMs)
    assertTrue(VlcResults.toResult("u", 90_000, 600_000, snap(91_001), 0).advanced)
  }

  @Test fun aPositionBelowTheStartIsNotRealProgress() {
    // The user restarted the film in VLC: it must not lower the saved position.
    val result = VlcResults.toResult("u", 3_000_000, 6_000_000, snap(600_000, 6_000_000), 0)
    assertFalse(result.advanced)
    assertEquals(3_000_000, result.positionMs)
  }

  @Test fun noSnapshotKeepsTheStartAndDurationHint() {
    val result = VlcResults.toResult("u", 90_000, 600_000, null, 0)
    assertEquals(90_000, result.positionMs)
    assertEquals(600_000, result.durationMs)
    assertFalse(result.completed)
    assertFalse(result.advanced)
    // Never lowers a saved position.
    assertFalse(SavedProgress.shouldSave(120_000, result))
    assertTrue(SavedProgress.shouldSave(90_000, result))
  }

  @Test fun theSavedProgressRulesStayTheSame() {
    val real = PlaybackResult("u", 10_000, 600_000, completed = false, advanced = true)
    assertTrue(SavedProgress.shouldSave(120_000, real))
    assertFalse(SavedProgress.shouldSave(120_000, real.copy(advanced = false)))
    assertTrue(SavedProgress.shouldSave(120_000, real.copy(completed = true, advanced = false)))
    assertTrue(SavedProgress.shouldSave(null, real.copy(advanced = false)))
  }

  private fun recorder(from: VlcSnapshot? = null) = VlcSessionRecorder("Dune", "http://tv/Dune.2021.mkv", launchedAt = 1_000, from)

  @Test fun theRecorderKeepsTheLastPlayingOrPausedPosition() {
    val r = recorder()
    r.onMetadata("Dune", null, 600_000)
    r.onState(PlaybackState.STATE_PLAYING, 10_000, 1f, 2_000, now = 2_000)
    r.onState(PlaybackState.STATE_PAUSED, 50_000, 1f, 4_000, now = 4_000)
    assertEquals(snap(50_000, 600_000, false, 4_000), r.snapshot())
  }

  @Test fun aStopIgnoresVlcsResetToZeroAndFreezesAPlayingPosition() {
    val r = recorder()
    r.onMetadata("Dune", null, 600_000)
    r.onState(PlaybackState.STATE_PLAYING, 10_000, 1f, 2_000, now = 2_000)
    r.onState(PlaybackState.STATE_STOPPED, 0, 0f, 9_000, now = 9_000)
    val s = r.snapshot()!!
    assertEquals(17_000, s.positionMs)
    assertFalse(s.playing)
    // Later time does not move a frozen position.
    assertEquals(17_000, s.positionAt(1_000_000))
  }

  @Test fun aStopAfterAPauseKeepsThePausedPosition() {
    val r = recorder()
    r.onState(PlaybackState.STATE_PAUSED, 50_000, 1f, 4_000, now = 4_000)
    r.onState(PlaybackState.STATE_STOPPED, 0, 0f, 9_000, now = 9_000)
    assertEquals(50_000, r.snapshot()!!.positionMs)
  }

  @Test fun aStopWithNothingBeforeItGivesNoSnapshot() {
    val r = recorder()
    r.onState(PlaybackState.STATE_STOPPED, 0, 0f, 9_000, now = 9_000)
    assertNull(r.snapshot())
  }

  @Test fun anUpdateFromBeforeTheLaunchIsIgnoredWithoutMetadata() {
    val r = recorder()
    r.onState(PlaybackState.STATE_PAUSED, 50_000, 1f, 500, now = 3_000)
    assertNull(r.snapshot())
    r.onState(PlaybackState.STATE_PLAYING, 1_000, 1f, 1_500, now = 1_500)
    assertEquals(1_000, r.snapshot()!!.positionMs)
  }

  @Test fun metadataThatNamesAnotherItemRejectsTheSession() {
    val r = recorder()
    r.onState(PlaybackState.STATE_PAUSED, 50_000, 1f, 4_000, now = 4_000)
    r.onMetadata("Other Film", "http://tv/Other.mkv", 700_000)
    assertNull(r.snapshot())
    r.onMetadata("Dune", null, 600_000)
    assertEquals(600_000, r.snapshot()!!.durationMs)
  }

  @Test fun theSessionMatchesByTitleOrUri() {
    assertTrue(VlcMatch.matches("Dune", "http://tv/Dune.mkv", "dune", null)!!)
    assertTrue(VlcMatch.matches("Other", "http://tv/Dune%202021.mkv", null, "http://tv/Dune%202021.mkv?x=1")!!)
    assertTrue(VlcMatch.matches("Other", "http://tv/Dune%202021.mkv", "Dune 2021.mkv", null)!!)
    assertFalse(VlcMatch.matches("Dune", "http://tv/Dune.mkv", "Arrival", "http://tv/Arrival.mkv")!!)
    assertNull(VlcMatch.matches("Dune", "http://tv/Dune.mkv", null, ""))
  }

  @Test fun aRestartedRecorderContinuesFromTheStoredSnapshot() {
    val r = recorder(from = snap(70_000, at = 3_000))
    assertEquals(70_000, r.snapshot()!!.positionMs)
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
