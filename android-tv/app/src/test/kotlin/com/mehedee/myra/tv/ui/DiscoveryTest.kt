package com.mehedee.myra.tv.ui

import android.Manifest
import android.graphics.BitmapFactory
import android.os.Bundle
import android.speech.SpeechRecognizer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowSpeechRecognizer

class DiscoveryTest : TvTest() {
  private fun focusedTag(): String = rule.onNode(isFocused()).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.TestTag]

  private fun back() {
    rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
    settle()
  }

  private fun destination(steps: Int) {
    launch()
    press(Key.DirectionLeft)
    if (steps > 0) press(Key.DirectionDown, steps) else press(Key.DirectionUp)
    press(Key.DirectionCenter)
  }

  @Test fun movies() {
    destination(1)
    assertFocused("facet:Genre")
    press(Key.DirectionDown)
    assertFocused("grid:movie|the last orbit|2025")
    shot("movies")
    press(Key.DirectionDown, 4)
    press(Key.DirectionCenter)
    back()
    press(Key.DirectionUp, 5)
    press(Key.DirectionLeft, 5)
    press(Key.DirectionRight)
    var steps = 0
    while (!focusedTag().startsWith("facet:") && steps++ < 3) press(Key.DirectionDown)
    press(Key.DirectionRight, 6)
    assertFocused("more")
    press(Key.DirectionCenter)
    assertFocused("more:library")
    shot("movies_filters")
    press(Key.DirectionCenter)
    assertFocused("value:English 1080p")
    press(Key.DirectionDown)
    press(Key.DirectionCenter)
    // The panel stays open for more values; Back steps out.
    back()
    assertFocused("more:library")
    back()
    assertFocused("more")
  }

  @Test fun seriesGrid() {
    destination(2)
    press(Key.DirectionDown)
    assertFocused("grid:series|ember tide|")
    shot("series_grid")
  }

  @Test fun pick() {
    launch()
    press(Key.DirectionDown, 2)
    press(Key.DirectionRight)
    press(Key.DirectionCenter)
    assertFocused("pick:play")
    press(Key.DirectionRight)
    assertFocused("pick:another")
    shot("pick")
    press(Key.DirectionCenter)
    assertFocused("pick:another")
    rule.onNodeWithText("Monsoon Letters").assertDoesNotExist()
    press(Key.DirectionUp)
    press(Key.DirectionDown)
    assertFocused("pick:another")
    // Everything else, also "Not tonight", is in the title's menu.
    longPressOk()
    choose("Not tonight")
    assertFocused("pick:another")
    back()
    assertFocused("moods:cosy")
    assertTrue(played.isEmpty())
  }

  @Test fun settingsAndSetup() {
    destination(5)
    assertFocused("settings:Sources")
    shot("settings")
    press(Key.DirectionCenter)
    assertFocused("setup:help")
    shot("setup")
    // Decode the actual render, including the quiet zone, not the input matrix.
    val image = BitmapFactory.decodeFile("screenshots/setup.png")
    val rgb = IntArray(image.width * image.height)
    image.getPixels(rgb, 0, image.width, 0, 0, image.width, image.height)
    val source = RGBLuminanceSource(image.width, image.height, rgb)
    val decoded = QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source)))
    assertEquals("http://192.168.1.42:8080", decoded.text)
    press(Key.DirectionCenter)
    rule.onNodeWithText("Close help").assertExists()
    back()
    assertFocused("setup:help")
    back()
    assertFocused("settings:Sources")
  }

  @Test fun systemAndNumericInput() {
    destination(-1)
    press(Key.DirectionUp)
    press(Key.DirectionRight)
    rule.onNodeWithText("System input").assertIsFocused()
    press(Key.DirectionCenter)
    rule.onNode(hasSetTextAction()).performTextInput("বাংলা")
    back()
    rule.onNodeWithText("বাংলা").assertExists()
    assertFocused("key:A")
    press(Key.DirectionDown, 4)
    press(Key.DirectionRight, 2)
    press(Key.DirectionCenter)
    assertFocused("key:ABC")
    rule.onNodeWithText("1").assertExists()
    press(Key.DirectionDown)
    press(Key.DirectionRight)
    press(Key.DirectionCenter)
    rule.onNodeWithText("Recent searches").assertExists()
  }

  @Test fun keyboard() {
    destination(-1)
    assertFocused("key:A")
    press(Key.DirectionCenter)
    rule.onNodeWithText("a").assertExists()
    press(Key.DirectionRight, 6)
    assertFocused("result:movie|the last orbit|2025")
    press(Key.DirectionCenter)
    back()
    rule.onNodeWithText("a").assertExists()
    assertFocused("result:movie|the last orbit|2025")
    back()
    assertFocused("hero:play")
  }

  @Test fun listening() {
    shadowOf(rule.activity.application).grantPermissions(Manifest.permission.RECORD_AUDIO)
    launch()
    press(Key.Search)
    assertFocused("mic")
    val recognizer = shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
    rule.runOnUiThread {
      recognizer.triggerOnPartialResults(Bundle().apply {
        putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf("wintar"))
      })
    }
    settle()
    rule.onNodeWithText("wintar").assertExists()
    rule.onNodeWithText("Matches for “winter”").assertExists()
    shot("search_listening")
    back()
    assertTrue(recognizer.isDestroyed)
    assertFocused("mic")
    back()
    assertFocused("hero:play")
  }
}
