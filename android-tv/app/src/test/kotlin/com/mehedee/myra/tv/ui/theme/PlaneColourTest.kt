package com.mehedee.myra.tv.ui.theme

import com.mehedee.myra.tv.ui.theme.PlaneColour.contrast
import com.mehedee.myra.tv.ui.theme.PlaneColour.over
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaneColourTest {
  private val white = PlaneColour.WHITE

  private fun every(check: (Long, String) -> Unit) {
    for (hue in 0 until 360) for (saturation in 0..100 step 2) {
      check(PlaneColour.of(hue / 360.0, saturation / 100.0), "hue $hue, saturation $saturation")
    }
  }

  @Test fun textIsLegibleOnThePlaneOfEveryHue() = every { plane, name ->
    assertTrue("title on $name", contrast(white, plane) >= 4.5)
    // Quieter text, and the ink of the white button.
    assertTrue("reason on $name", contrast(over(plane, PlaneColour.QUIET), plane) >= 4.5)
  }

  @Test fun aSecondButtonIsLegibleOnThePlaneOfEveryHue() = every { plane, name ->
    assertTrue("button on $name", contrast(white, over(plane, PlaneColour.BUTTON)) >= 4.5)
  }

  @Test fun theNameOnAGeneratedCoverIsLegibleAlsoOnItsDiagonal() {
    for (i in 0 until 2_000) assertTrue("title $i", contrast(white, PlaneColour.diagonal("title $i")) >= 4.5)
  }

  @Test fun aTitleKeepsItsColour() {
    assertEquals(PlaneColour.fallback("Heat"), PlaneColour.fallback("  HEAT "))
    assertNotEquals(PlaneColour.fallback("Heat"), PlaneColour.fallback("Ronin"))
    // FNV-1a 64 of "heat" modulo 3600, as the Mac computes it.
    assertEquals(83 / 3600.0, PlaneColour.hue("Heat"), 1e-9)
  }

  @Test fun theVividPartOfAPictureDecides() {
    val grey = 0xFF808080.toInt()
    val red = 0xFFC02020.toInt()
    val plane = PlaneColour.of(IntArray(256) { if (it % 4 == 0) red else grey })
    assertTrue("red leads", (plane shr 16 and 0xFF) > 1.5 * (plane shr 8 and 0xFF))
    // A picture without colour stays grey.
    val dull = PlaneColour.of(IntArray(256) { grey })
    assertEquals(dull shr 16 and 0xFF, dull and 0xFF)
  }
}
