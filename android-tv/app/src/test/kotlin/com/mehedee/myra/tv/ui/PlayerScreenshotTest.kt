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
import com.mehedee.myra.tv.player.ui.PlayerTheme
import com.mehedee.myra.tv.player.ui.UpNextCard
import org.junit.Test

/** Up Next and Skip Intro. The overlay, the menus and the prompt are in [PlayerOverlayTest]. */
class PlayerScreenshotTest : TvTest() {
  @Test fun upNext() {
    val current = PlaybackRequest("fixture", "Ember Tide", "S4 E7   ·   The Far Shore")
    val next = NextUp("The Sounding", PlaybackRequest("next", "Ember Tide", "S4 E8   ·   The Sounding", durationHintMs = 2760000))
    rule.setContent {
      val focus = remember { FocusRequester() }
      PlayerTheme {
        Box(Modifier.fillMaxSize()) {
          Image(painterResource(R.drawable.sample_ember), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
          UpNextCard(current, next, 7, false, focus, {}, {})
        }
      }
      LaunchedEffect(Unit) { withFrameNanos { }; focus.requestFocus() }
    }
    settle()
    rule.onNodeWithText("Play now").assertIsFocused()
    shot("up_next")
    press(Key.DirectionRight)
    rule.onNodeWithText("Watch credits").assertIsFocused()
  }
}
