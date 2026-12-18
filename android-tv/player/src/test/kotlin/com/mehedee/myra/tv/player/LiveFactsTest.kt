package com.mehedee.myra.tv.player

import com.mehedee.myra.tv.player.engine.LiveFacts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LiveFactsTest {
  @Test fun bufferIsTheLoadedFilmAheadOfThePosition() {
    assertEquals(21, LiveFacts.bufferSeconds(10_000, 31_900))
    assertEquals(0, LiveFacts.bufferSeconds(10_000, 9_000))
    assertNull(LiveFacts.bufferSeconds(10_000, androidx.media3.common.C.TIME_UNSET))
  }

  @Test fun bitrateNeedsTheVideoRateAndAddsTheAudioRate() {
    assertEquals(18.4, LiveFacts.bitrateMbit(17_900_000, 500_000)!!, 0.0001)
    assertEquals(17.9, LiveFacts.bitrateMbit(17_900_000, 0)!!, 0.0001)
    assertNull(LiveFacts.bitrateMbit(0, 640_000))
    assertNull(LiveFacts.bitrateMbit(-1, 640_000))
  }

  @Test fun framesNeedAtLeastOneHandledFrame() {
    assertEquals(4 to 31_216, LiveFacts.frames(4, 31_200, 12))
    assertNull(LiveFacts.frames(0, 0, 0))
  }

  @Test fun connectionSpeedWaitsForRealData() {
    assertNull(LiveFacts.connectionMbit(200_000, 62_000_000))
    assertNull(LiveFacts.connectionMbit(5_000_000, -1))
    assertEquals(62.0, LiveFacts.connectionMbit(5_000_000, 62_000_000)!!, 0.0001)
  }

  @Test fun theConnectionRowNamesTheNetworkAndTheSpeed() {
    assertEquals("Wi-Fi · 62 Mbit/s", LiveFacts.connection("Wi-Fi", 62.0))
    assertEquals("Ethernet · 8.5 Mbit/s", LiveFacts.connection("Ethernet", 8.5))
    assertEquals("Wi-Fi", LiveFacts.connection("Wi-Fi", null))
    assertEquals("62 Mbit/s", LiveFacts.connection(null, 62.0))
    assertNull(LiveFacts.connection(null, null))
  }
}
