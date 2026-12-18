package com.mehedee.myra.tv.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.onNodeWithText
import com.mehedee.myra.tv.R
import com.mehedee.myra.tv.player.NextUp
import com.mehedee.myra.tv.player.PlaybackRequest
import com.mehedee.myra.tv.player.engine.TrackChoice
import com.mehedee.myra.tv.player.ui.ChoiceList
import com.mehedee.myra.tv.player.ui.ControlsOverlay
import com.mehedee.myra.tv.player.ui.OptionsLayout
import com.mehedee.myra.tv.player.ui.PlayerTheme
import com.mehedee.myra.tv.player.ui.SkipIntroButton
import com.mehedee.myra.tv.player.ui.UpNextCard
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Test

class PlayerScreenshotTest : TvTest() {
  private fun overlay(content: @Composable (FocusRequester) -> Unit) {
    rule.setContent {
      val focus = remember { FocusRequester() }
      PlayerTheme {
        Box(Modifier.fillMaxSize()) {
          Image(painterResource(R.drawable.sample_ember), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
          content(focus)
        }
      }
      LaunchedEffect(Unit) { withFrameNanos { }; focus.requestFocus() }
    }
    settle()
  }

  @Test fun playerPanel() {
    val clock = LocalDate.now().atTime(20, 18, 30).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    val chapters = listOf(5L, 19, 31, 47, 58, 77, 94).map { it * 26400 }
    val current = PlaybackRequest("fixture", "Ember Tide", "S4 E5   ·   The Lightkeeper", chapterMarks = chapters)
    overlay { focus ->
      ControlsOverlay(current, { 82000 }, 2640000, 1f, false, false, clock)
      SkipIntroButton(remember { FocusRequester() }, {})
      OptionsLayout(focus, true, {}) {
        ChoiceList(listOf(
          TrackChoice("English · Original · 5.1", true) {},
          TrackChoice("Bangla · Stereo", false) {},
          TrackChoice("Hindi · Stereo", false) {},
        ))
      }
    }
    rule.onNodeWithText("Audio").assertIsFocused()
    shot("player_panel")
    press(Key.DirectionRight)
    press(Key.DirectionDown)
    press(Key.DirectionUp)
    rule.onNodeWithText("Subtitles").assertIsFocused()
  }

  @Test fun upNext() {
    val current = PlaybackRequest("fixture", "Ember Tide", "S4 E7   ·   The Far Shore")
    val next = NextUp("The Sounding", PlaybackRequest("next", "Ember Tide", "S4 E8   ·   The Sounding", durationHintMs = 2760000))
    overlay { focus -> UpNextCard(current, next, 7, false, focus, {}, {}) }
    rule.onNodeWithText("Play now").assertIsFocused()
    shot("up_next")
    press(Key.DirectionRight)
    rule.onNodeWithText("Watch credits").assertIsFocused()
  }
}
