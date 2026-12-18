package com.mehedee.myra.tv.player.subtitles

import org.junit.Assert.assertEquals
import org.junit.Test

class SubtitleStyleOptionsTest {
  @Test fun stepsMoveOneValueAndStopAtTheEnds() {
    val style = SubtitleStyle(size = SubtitleSizeStep.MEDIUM)
    assertEquals(SubtitleSizeStep.LARGE, StyleField.SIZE.step(style, 1).size)
    assertEquals(SubtitleSizeStep.EXTRA_SMALL, StyleField.SIZE.step(SubtitleStyle(size = SubtitleSizeStep.EXTRA_SMALL), -1).size)
    assertEquals(SubtitleSizeStep.EXTRA_LARGE, StyleField.SIZE.step(SubtitleStyle(size = SubtitleSizeStep.EXTRA_LARGE), 1).size)
    assertEquals(0, StyleField.POSITION.step(SubtitleStyle(bottomOffset = 0), -1).bottomOffset)
    assertEquals(SubtitleStyle.POSITIONS - 1, StyleField.POSITION.step(SubtitleStyle(bottomOffset = SubtitleStyle.POSITIONS - 1), 1).bottomOffset)
  }

  @Test fun backgroundGoesInSteps() {
    var style = SubtitleStyle(background = SubtitleBackground.NONE)
    val seen = mutableListOf(StyleField.BACKGROUND.valueOf(style))
    repeat(6) {
      style = StyleField.BACKGROUND.step(style, 1)
      seen += StyleField.BACKGROUND.valueOf(style)
    }
    assertEquals(listOf("None", "25%", "50%", "75%", "100%", "100%", "100%"), seen)
  }

  @Test fun labelsAndSummary() {
    assertEquals("Standard", SubtitleStyleOptions.positionLabel(SubtitleStyle.DEFAULT_POSITION))
    assertEquals("Large, outline", SubtitleStyleOptions.summary(SubtitleStyle(size = SubtitleSizeStep.LARGE, edge = SubtitleEdge.OUTLINE)))
    assertEquals("Light grey", StyleField.COLOR.valueOf(SubtitleStyle(color = SubtitleColor.LIGHT_GREY)))
  }

  @Test fun savedStylesStillDecode() {
    val style = SubtitleStyle(SubtitleSizeStep.LARGE, SubtitleColor.LIGHT_GREY, SubtitleEdge.DROP_SHADOW, SubtitleBackground.QUARTER, 3)
    assertEquals(style, SubtitleStyle.decode(style.encode()))
    assertEquals(SubtitleColor.CYAN, SubtitleStyle.decode("color=CYAN").color)
  }
}
