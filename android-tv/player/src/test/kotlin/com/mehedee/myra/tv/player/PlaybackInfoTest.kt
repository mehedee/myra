package com.mehedee.myra.tv.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackInfoTest {
  private val good = PlaybackFacts(
    hardwareDecoder = true, videoMime = "video/hevc", videoWidth = 3840, videoHeight = 2160, frameRate = 23.976f,
    lumaBitDepth = 10, hdr = HdrKind.HDR10, audioMime = "audio/eac3", audioChannels = 6, audioLanguage = "English",
    container = "MKV",
  )

  private fun build(f: PlaybackFacts, versions: Int = 1, vlc: Boolean = true, copy: Boolean = false) =
    PlaybackInfoModel.build(f, versions, vlc, copy)

  @Test fun theFormatsReadLikeTheDesign() {
    assertEquals("HEVC 10-bit · 2160p · 23.976 fps", PlaybackInfoModel.video(good))
    assertEquals("English · E-AC-3 · 5.1", PlaybackInfoModel.audio(good))
    assertEquals("H.264 · 1080p · 24 fps", PlaybackInfoModel.video(PlaybackFacts(videoMime = "video/avc", videoWidth = 1920, videoHeight = 1080, frameRate = 24f)))
    // Wide films are cropped in height, so the width decides too.
    assertEquals("720p", PlaybackInfoModel.resolution(1280, 536))
    assertEquals("1080p", PlaybackInfoModel.resolution(1920, 800))
    assertEquals("2160p", PlaybackInfoModel.resolution(3840, 1600))
    assertEquals("640 × 360", PlaybackInfoModel.resolution(640, 360))
    assertNull(PlaybackInfoModel.video(PlaybackFacts()))
    assertNull(PlaybackInfoModel.audio(PlaybackFacts()))
  }

  @Test fun anUnknownFilmStillGetsASentenceAndTheEngineRow() {
    val state = build(PlaybackFacts())
    assertEquals(HealthLevel.GOOD, state.level)
    assertEquals("Playing", state.verdict)
    assertEquals(listOf(InfoRow("Engine", "Myra player")), state.rows)
    assertTrue("no numbers are made up", state.stats.isEmpty())
  }

  @Test fun theRowsListWhatIsKnownInOrder() {
    val rows = build(good).rows
    assertEquals(
      listOf("Engine", "Video", "Dynamic range", "Audio", "File"),
      rows.map { it.label },
    )
    assertEquals("Myra player · Hardware decoder", rows.first().value)
  }

  @Test fun theVlcReasonIsOnlyShownWhenThereIsOne() {
    assertFalse(build(good).rows.any { it.label == "Why VLC" })
    val vlc = build(good.copy(engine = PlayerEngine.VLC, vlcReason = "Myra player cannot decode DTS-HD"))
    assertEquals("VLC · Hardware decoder", vlc.rows.first().value)
    assertEquals(InfoRow("Why VLC", "Myra player cannot decode DTS-HD"), vlc.rows[1])
  }

  @Test fun aFullBufferIsPlayingWell() {
    val state = build(good.copy(bufferSeconds = 21, bufferTargetSeconds = 24, bitrateMbit = 18.4, droppedFrames = 4, totalFrames = 31_216))
    assertEquals(HealthLevel.GOOD, state.level)
    assertEquals("Playing well", state.verdict)
    assertEquals(listOf("Buffer", "Bitrate", "Dropped frames"), state.stats.map { it.label })
    assertEquals("21 s", state.stats[0].value)
    assertEquals("of 24 s", state.stats[0].caption)
    assertEquals("4", state.stats[2].value)
    assertEquals("of 31,216", state.stats[2].caption)
  }

  @Test fun aLowBufferOnASlowNetworkNamesTheCauseAndPutsReconnectFirst() {
    val state = build(
      good.copy(bufferSeconds = 2, bufferTargetSeconds = 24, bitrateMbit = 18.4, connectionMbit = 11.0, droppedFrames = 61, totalFrames = 31_216),
      versions = 2, copy = true,
    )
    assertEquals(HealthLevel.WARNING, state.level)
    assertEquals("The network is too slow", state.verdict)
    assertEquals("The file needs 18.4 Mbit/s. The server sends 11.0.", state.why)
    assertEquals(listOf(InfoAction.RECONNECT, InfoAction.VERSION, InfoAction.PLAY_IN_VLC, InfoAction.COPY_DIAGNOSTICS), state.actions)
    // Only the number that is wrong turns yellow.
    assertEquals(HealthLevel.WARNING, state.stats[0].level)
    assertEquals(HealthLevel.GOOD, state.stats[2].level)
  }

  @Test fun frameDropsPastFivePercentWarn() {
    val ok = build(good.copy(bufferSeconds = 20, droppedFrames = 50, totalFrames = 1_000))
    assertEquals(HealthLevel.GOOD, ok.level)
    val bad = build(good.copy(bufferSeconds = 20, droppedFrames = 51, totalFrames = 1_000))
    assertEquals(HealthLevel.WARNING, bad.level)
    assertEquals("The TV is dropping frames", bad.verdict)
  }

  @Test fun anErrorIsRedAndSaysWhy() {
    val state = build(good.copy(errorMessage = "Playback failed (ERROR_CODE_IO_UNSPECIFIED)."))
    assertEquals(HealthLevel.BAD, state.level)
    assertEquals("The film has stopped", state.verdict)
    assertEquals(InfoAction.RECONNECT, state.actions.first())
  }

  @Test fun pausedAndLoadingAreNeutral() {
    assertEquals("Paused", build(good.copy(playing = false)).verdict)
    assertEquals("Loading", build(good.copy(buffering = true)).verdict)
    assertEquals(HealthLevel.NEUTRAL, build(good.copy(buffering = true)).level)
  }

  @Test fun withoutAProblemTheDiagnosticsComeFirstAndVlcFollows() {
    val state = build(good, versions = 1, copy = true)
    assertEquals(listOf(InfoAction.COPY_DIAGNOSTICS, InfoAction.PLAY_IN_VLC), state.actions)
  }

  @Test fun versionAppearsOnlyWithSeveralReleasesAndVlcOnlyWhenInstalled() {
    assertEquals(listOf(InfoAction.PLAY_IN_VLC), build(good).actions)
    assertEquals(listOf(InfoAction.VERSION), build(good, versions = 3, vlc = false).actions)
    assertEquals(emptyList<InfoAction>(), build(good, vlc = false).actions)
  }
}
