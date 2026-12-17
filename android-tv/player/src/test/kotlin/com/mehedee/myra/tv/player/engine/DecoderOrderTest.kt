package com.mehedee.myra.tv.player.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class DecoderOrderTest {
  private fun order(vararg names: String) = DecoderOrder.video(
    names.toList(),
    isHardware = { it.startsWith("hw") },
    isSoftwareOnly = { it.startsWith("sw") },
  )

  @Test fun putsHardwareFirstAndDropsSoftware() {
    assertEquals(listOf("hw1", "hw2", "other"), order("sw1", "other", "hw1", "sw2", "hw2"))
  }

  @Test fun keepsEveryDecoderWhenThereIsNoHardware() {
    assertEquals(listOf("sw1", "other"), order("sw1", "other"))
    assertEquals(emptyList<String>(), order())
  }
}
