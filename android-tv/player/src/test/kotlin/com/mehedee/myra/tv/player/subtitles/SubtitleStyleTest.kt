package com.mehedee.myra.tv.player.subtitles

import androidx.media3.ui.CaptionStyleCompat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleStyleTest {
  @Test fun aStyleRoundTripsThroughItsSavedText() {
    val style = SubtitleStyle(
      SubtitleSizeStep.EXTRA_LARGE, SubtitleColor.CYAN, SubtitleEdge.DROP_SHADOW, SubtitleBackground.MOST, 3,
    )
    assertEquals(style, SubtitleStyle.decode(style.encode()))
  }

  @Test fun everyChoiceRoundTrips() {
    for (size in SubtitleSizeStep.entries) for (color in SubtitleColor.entries) for (edge in SubtitleEdge.entries) {
      for (bg in SubtitleBackground.entries) for (pos in 0 until SubtitleStyle.POSITIONS) {
        val style = SubtitleStyle(size, color, edge, bg, pos)
        assertEquals(style, SubtitleStyle.decode(style.encode()))
      }
    }
  }

  @Test fun missingOrUnknownPartsFallBack() {
    val fallback = SubtitleStyle(color = SubtitleColor.YELLOW)
    assertEquals(fallback, SubtitleStyle.decode(null, fallback))
    assertEquals(fallback, SubtitleStyle.decode("", fallback))
    assertEquals(fallback, SubtitleStyle.decode("garbage", fallback))
    val partial = SubtitleStyle.decode("size=LARGE;edge=HALO;pos=99", fallback)
    assertEquals(SubtitleSizeStep.LARGE, partial.size)
    assertEquals(fallback.edge, partial.edge)
    assertEquals(SubtitleStyle.POSITIONS - 1, partial.bottomOffset)
    assertEquals(SubtitleColor.YELLOW, partial.color)
  }

  @Test fun fiveSizesFiveSteps() {
    assertEquals(5, SubtitleSizeStep.entries.size)
    assertEquals(listOf(0.7f, 0.85f, 1f, 1.3f, 1.6f), SubtitleSizeStep.entries.map { it.scale })
  }

  @Test fun choicesMapToMedia3Values() {
    assertEquals(CaptionStyleCompat.EDGE_TYPE_NONE, SubtitleEdge.NONE.edgeType)
    assertEquals(CaptionStyleCompat.EDGE_TYPE_OUTLINE, SubtitleEdge.OUTLINE.edgeType)
    assertEquals(CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW, SubtitleEdge.DROP_SHADOW.edgeType)
    assertEquals(listOf(0, 25, 50, 75, 100), SubtitleBackground.entries.map { it.percent })
    assertEquals(0x3F000000, SubtitleBackground.QUARTER.argb)
    assertEquals(0xFF000000.toInt(), SubtitleBackground.FULL.argb)
    assertEquals(0x00000000, SubtitleBackground.NONE.argb)
    assertEquals(0x7F000000, SubtitleBackground.HALF.argb)
    assertEquals(0xBF000000.toInt(), SubtitleBackground.MOST.argb)
    assertEquals(0xFFFFFFFF.toInt(), SubtitleColor.WHITE.argb)
  }

  @Test fun theCaptionStyleCarriesTheChoices() {
    val caption = SubtitleStyle(color = SubtitleColor.YELLOW, edge = SubtitleEdge.OUTLINE, background = SubtitleBackground.HALF).toCaptionStyle()
    assertEquals(SubtitleColor.YELLOW.argb, caption.foregroundColor)
    assertEquals(SubtitleBackground.HALF.argb, caption.backgroundColor)
    assertEquals(CaptionStyleCompat.EDGE_TYPE_OUTLINE, caption.edgeType)
  }

  @Test fun positionLiftsTheTextByStepsAndStaysInRange() {
    val fractions = (0 until SubtitleStyle.POSITIONS).map { SubtitleStyle(bottomOffset = it).bottomPaddingFraction }
    assertTrue(fractions.zipWithNext().all { (a, b) -> b > a })
    assertEquals(fractions.first(), SubtitleStyle(bottomOffset = -4).bottomPaddingFraction, 0f)
    assertEquals(fractions.last(), SubtitleStyle(bottomOffset = 40).bottomPaddingFraction, 0f)
    assertTrue(fractions.last() < 0.5f)
  }

  @Test fun theSystemCaptionSettingsAreTheStartingPoint() {
    val system = SystemCaptions(
      enabled = true, foregroundColor = 0xFFFFFF00.toInt(), backgroundColor = 0x80000000.toInt(), edgeType = 2, fontScale = 1.5f,
    )
    val style = SubtitleStyle.fromSystem(system)
    assertEquals(SubtitleColor.YELLOW, style.color)
    assertEquals(SubtitleEdge.DROP_SHADOW, style.edge)
    assertEquals(SubtitleBackground.HALF, style.background)
    assertEquals(SubtitleSizeStep.EXTRA_LARGE, style.size)
  }

  @Test fun withoutSystemCaptionsTheAppDefaultApplies() {
    assertEquals(SubtitleStyle.DEFAULT, SubtitleStyle.fromSystem(null))
    assertEquals(SubtitleStyle.DEFAULT, SubtitleStyle.fromSystem(SystemCaptions(false, 0, 0xFF000000.toInt(), 0, 2f)))
  }

  @Test fun theOldFourSizesKeepTheirLook() {
    assertEquals(
      listOf(SubtitleSizeStep.SMALL, SubtitleSizeStep.MEDIUM, SubtitleSizeStep.LARGE, SubtitleSizeStep.EXTRA_LARGE),
      (0..3).map { SubtitleStyle.legacySize(it) },
    )
    assertEquals(SubtitleSizeStep.MEDIUM, SubtitleStyle.legacySize(9))
  }
}
