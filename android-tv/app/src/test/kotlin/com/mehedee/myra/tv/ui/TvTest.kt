@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.mehedee.myra.tv.ui

import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import com.mehedee.myra.tv.data.Film
import com.mehedee.myra.tv.data.TestLibrary
import com.mehedee.myra.tv.data.receive.ReceiverState
import com.mehedee.myra.tv.library.Receiving
import com.mehedee.myra.tv.library.TvLibrary
import com.mehedee.myra.tv.ui.components.LocalFixedTime
import java.time.LocalTime
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.test.platform.app.InstrumentationRegistry
import com.github.takahirom.roborazzi.captureRoboImage
import com.mehedee.myra.tv.ui.shell.MyraApp
import com.mehedee.myra.tv.ui.shell.PlayActions
import com.mehedee.myra.tv.ui.shell.PlaybackHost
import com.mehedee.myra.tv.ui.components.decoding
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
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

  protected val disk by lazy { TestLibrary() }
  protected val receiver = MutableStateFlow(ReceiverState(address = "192.0.2.7:47820"))
  protected val asked = mutableListOf<String>()
  protected val library by lazy {
    TvLibrary(disk.library, Receiving(
      receiver,
      startPairing = { receiver.value = receiver.value.copy(code = "482716") }, stopPairing = { receiver.value = receiver.value.copy(code = null) },
      forget = { asked += "forget:${it.id}" }, seen = { receiver.value = receiver.value.copy(transfer = com.mehedee.myra.tv.data.receive.Transfer.Idle) },
    ), today = { "2026-01-01" })
  }

  /** Two channels: films, and films with two series. One series lacks an episode. */
  protected fun install() = runBlocking {
    disk.install(
      (1..124).map { Film("", "Film%20$it%20(2020)%201080p.mkv", added = 1_000L + it) } +
        listOf("2160p", "1080p").map { Film("", "Dune%20(2021)%20$it.mkv", added = 2_000) } +
        listOf(1 to 1, 1 to 2, 1 to 4, 2 to 1).map { (s, e) -> Film("Ember%20Tide/", "Ember.Tide.S0${s}E0$e.mkv", added = 1_500, channel = 2) } +
        Film("", "Orbit%20(2019).mkv", added = 1_400, channel = 2),
      roots = listOf("http://127.0.0.1:9/Movies/", "http://127.0.0.1:9/Series/"),
    )
  }

  protected fun launch(installed: Boolean = true, playback: PlaybackHost? = null) {
    if (installed) install()
    val play = PlayActions(
      onPlay = { id, version -> played += id to version },
      onPlayInVlc = { id, version -> played += "vlc:$id" to version },
    )
    rule.setContent {
      CompositionLocalProvider(LocalFixedTime provides LocalTime.of(20, 18)) {
        MyraApp(library, play, onExit = { exits++ }, playback = playback)
      }
    }
    settle()
  }

  /** Lets focus requests, scrolls and the delayed backdrop crossfade finish. */
  protected fun settle() {
    repeat(3) {
      // The library is read on other threads.
      Thread.sleep(15)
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

  protected fun assertFocused(tag: String) {
    val focused = rule.onAllNodes(isFocused()).fetchSemanticsNodes().mapNotNull { it.config.getOrNull(SemanticsProperties.TestTag) }
    assertEquals(listOf(tag), focused)
  }

  protected fun shot(name: String) = rule.onRoot().captureRoboImage("screenshots/$name.png")
}
