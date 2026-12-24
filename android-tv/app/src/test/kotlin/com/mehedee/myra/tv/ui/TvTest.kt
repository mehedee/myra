@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.mehedee.myra.tv.ui

import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import com.mehedee.myra.tv.ui.pages.SetupUiState
import kotlinx.coroutines.flow.flowOf
import com.mehedee.myra.tv.ui.components.LocalFixedTime
import java.time.LocalTime
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.test.platform.app.InstrumentationRegistry
import com.github.takahirom.roborazzi.captureRoboImage
import com.mehedee.myra.tv.ui.model.LibraryUiSource
import com.mehedee.myra.tv.ui.sample.SampleLibrary
import com.mehedee.myra.tv.ui.shell.MyraApp
import com.mehedee.myra.tv.ui.shell.PlayActions
import com.mehedee.myra.tv.ui.shell.PlaybackHost
import com.mehedee.myra.tv.ui.components.decoding
import kotlinx.coroutines.Dispatchers
import org.junit.Before
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A 1080p TV (960 x 540 dp at xhdpi) driven only by remote keys. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi-keyshidden-dpad", application = android.app.Application::class)
abstract class TvTest {
  @get:Rule
  val rule = createAndroidComposeRule<ComponentActivity>()

  protected val played = mutableListOf<Pair<String, String?>>()
  protected var exits = 0

  @Before
  fun leaveTouchMode() {
    InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
    // Compose scrolls in another way on a device with this feature: the focused element goes to a fixed place.
    shadowOf(InstrumentationRegistry.getInstrumentation().targetContext.packageManager).setSystemFeature(PackageManager.FEATURE_LEANBACK, true)
    // Pictures are ready when the test looks at them.
    decoding = Dispatchers.Unconfined
  }

  protected fun launch(source: LibraryUiSource = SampleLibrary(), playback: PlaybackHost? = null) {
    val play = PlayActions(
      onPlay = { id, version -> played += id to version },
      onPlayInVlc = { id, version -> played += id to version },
      onTrailer = {},
    )
    rule.setContent {
      CompositionLocalProvider(LocalFixedTime provides LocalTime.of(20, 18)) {
        MyraApp(source, play, onExit = { exits++ }, setup = flowOf(SetupUiState("http://192.168.1.42:8080", "482716")), playback = playback)
      }
    }
    settle()
  }

  /** Lets focus requests, scrolls and the delayed backdrop crossfade finish. */
  protected fun settle() {
    repeat(3) {
      rule.mainClock.advanceTimeBy(500)
      rule.waitForIdle()
    }
  }

  protected fun press(key: Key, times: Int = 1) {
    repeat(times) {
      rule.onRoot().performKeyInput { pressKey(key) }
      settle()
    }
  }

  protected fun longPressOk() {
    rule.onRoot().performKeyInput {
      keyDown(Key.DirectionCenter)
      advanceEventTime(800)
      keyUp(Key.DirectionCenter)
    }
    settle()
  }

  /** In an open menu, moves to the entry [label] and presses OK. */
  protected fun choose(label: String) {
    var steps = 0
    fun reached() = rule.onAllNodes(isFocused() and hasText(label)).fetchSemanticsNodes().isNotEmpty()
    while (!reached() && steps++ < 20) press(Key.DirectionDown)
    check(reached()) { "No menu entry $label" }
    press(Key.DirectionCenter)
  }

  protected fun assertFocused(tag: String) = rule.onNodeWithTag(tag).assertIsFocused()

  protected fun shot(name: String) = rule.onRoot().captureRoboImage("screenshots/$name.png")
}
