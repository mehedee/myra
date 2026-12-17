package com.mehedee.myra.tv.player.vlc

import androidx.media3.common.PlaybackException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    val result = VlcResults.toResult("u", 0, null, VlcReturn(120_000, 600_000))
    assertEquals(120_000, result.positionMs)
    assertEquals(600_000, result.durationMs)
    assertFalse(result.completed)
    assertFalse(result.playedNext)
  }

  @Test fun marksTheEndCompleted() {
    assertTrue(VlcResults.toResult("u", 0, null, VlcReturn(598_000, 600_000)).completed)
  }

  @Test fun takesAnExplicitZeroFromASuccessfulResult() {
    assertEquals(0, VlcResults.toResult("u", 90_000, 600_000, VlcReturn(0, 600_000)).positionMs)
  }

  @Test fun keepsTheStartPositionWhenVlcReportsNothing() {
    listOf(VlcReturn(null, null), VlcReturn(0, 0, success = false), VlcReturn(-1, -1)).forEach {
      val result = VlcResults.toResult("u", 90_000, 600_000, it)
      assertEquals(90_000, result.positionMs)
      assertEquals(600_000, result.durationMs)
      assertFalse(result.completed)
    }
  }
}
