package com.mehedee.myra.tv.ui

import androidx.compose.runtime.*
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import com.mehedee.myra.tv.player.subtitles.SubtitleBackground
import com.mehedee.myra.tv.player.subtitles.SubtitleColor
import com.mehedee.myra.tv.player.subtitles.SubtitleEdge
import com.mehedee.myra.tv.player.subtitles.SubtitleSizeStep
import com.mehedee.myra.tv.player.subtitles.SubtitleStyle
import com.mehedee.myra.tv.player.tracks.PreferredLanguages
import com.mehedee.myra.tv.ui.components.LocalFixedTime
import com.mehedee.myra.tv.ui.pages.SubtitleSettingsPage
import com.mehedee.myra.tv.ui.theme.MyraTheme
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Test

/** Settings → Subtitles, driven by the remote only. */
class SubtitleSettingsTest : TvTest() {
  private var style by mutableStateOf(SubtitleStyle(SubtitleSizeStep.LARGE, SubtitleColor.WHITE, SubtitleEdge.OUTLINE, SubtitleBackground.QUARTER, 1))
  private var languages by mutableStateOf(PreferredLanguages())

  private fun page() {
    rule.setContent {
      CompositionLocalProvider(LocalFixedTime provides LocalTime.of(20, 18)) {
        MyraTheme { SubtitleSettingsPage(style, languages, { style = it }, { languages = it }) }
      }
    }
    settle()
  }

  @Test fun leftAndRightChangeTheFocusedValue() {
    page()
    assertFocused("subs:size")
    press(Key.DirectionRight)
    assertEquals(SubtitleSizeStep.EXTRA_LARGE, style.size)
    press(Key.DirectionLeft, 2)
    assertEquals(SubtitleSizeStep.MEDIUM, style.size)
    press(Key.DirectionDown)
    press(Key.DirectionRight)
    assertEquals(SubtitleColor.YELLOW, style.color)
    press(Key.DirectionDown)
    assertFocused("subs:edge")
    press(Key.DirectionLeft)
    assertEquals(SubtitleEdge.NONE, style.edge)
    press(Key.DirectionDown)
    press(Key.DirectionRight)
    assertEquals(SubtitleBackground.HALF, style.background)
    press(Key.DirectionDown)
    press(Key.DirectionRight)
    assertEquals(2, style.bottomOffset)
    // Left does not leave the page for a rail.
    assertFocused("subs:position")
  }

  @Test fun languagesAndPreviewSampleChange() {
    page()
    press(Key.DirectionDown, 5)
    assertFocused("subs:audio")
    press(Key.DirectionLeft)
    assertEquals(null, languages.audio)
    press(Key.DirectionDown)
    press(Key.DirectionRight)
    assertEquals("hi", languages.subtitles)
    press(Key.DirectionDown)
    assertFocused("subs:sample")
    press(Key.DirectionRight)
    rule.onNodeWithText("আমি প্রতি রাতে আলো জ্বালিয়ে রাখতাম।", substring = true).assertExists()
    press(Key.DirectionRight)
    rule.onNodeWithText("मैं हर रात", substring = true).assertExists()
  }

  @Test fun okShowsTheSampleFullScreenAndAKeyReturns() {
    page()
    press(Key.DirectionCenter)
    rule.onNodeWithTag("subs:full").assertExists()
    press(Key.DirectionDown)
    rule.onNodeWithTag("subs:full").assertDoesNotExist()
    assertFocused("subs:size")
  }

  @Test fun resetGoesBackToTheStandardStyle() {
    page()
    press(Key.DirectionDown, 8)
    assertFocused("subs:reset")
    press(Key.DirectionCenter)
    assertEquals(SubtitleStyle.DEFAULT, style)
  }

  @Test fun subtitlesSettingsFrame() {
    page()
    press(Key.DirectionDown, 2)
    rule.onNodeWithTag("subs:edge").assertIsFocused()
    shot("settings_subtitles")
  }
}
