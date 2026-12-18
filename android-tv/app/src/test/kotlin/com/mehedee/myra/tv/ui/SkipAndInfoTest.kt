@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.mehedee.myra.tv.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import com.mehedee.myra.tv.R
import com.mehedee.myra.tv.player.HdrKind
import com.mehedee.myra.tv.player.InfoAction
import com.mehedee.myra.tv.player.NextUp
import com.mehedee.myra.tv.player.PlaybackFacts
import com.mehedee.myra.tv.player.PlaybackInfoModel
import com.mehedee.myra.tv.player.PlaybackRequest
import com.mehedee.myra.tv.player.Skip
import com.mehedee.myra.tv.player.SkipKind
import com.mehedee.myra.tv.player.SkipOffer
import com.mehedee.myra.tv.player.ui.InfoPanel
import com.mehedee.myra.tv.player.ui.PlayerTheme
import com.mehedee.myra.tv.player.ui.SkipHost
import com.mehedee.myra.tv.player.ui.SkipState
import com.mehedee.myra.tv.player.ui.UpNextCard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Skip Intro, Skip Credits, the Up next card and the Info panel, over a film frame. */
class SkipAndInfoTest : TvTest() {
  private val intro = SkipOffer(SkipKind.INTRO, 90_000)
  private val credits = SkipOffer(SkipKind.CREDITS, 2_900_000)
  private val skipped = mutableListOf<SkipOffer>()

  private fun film(content: @Composable BoxScope.(FocusRequester) -> Unit) {
    rule.setContent {
      val focus = remember { FocusRequester() }
      PlayerTheme {
        Box(Modifier.fillMaxSize()) {
          Image(painterResource(R.drawable.sample_ember), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
          content(focus)
        }
      }
    }
    settle()
  }

  private fun skipHost(state: SkipState, offer: SkipOffer?, blocked: Boolean = false, focusBlocked: Boolean = false) = film { focus ->
    SkipHost(state, offer, blocked, focusBlocked, focus, onSkip = { skipped += it })
  }

  private fun key(key: Key) {
    rule.onRoot().performKeyInput { pressKey(key) }
    rule.waitForIdle()
  }

  @Test fun skipIntroTakesFocusAtOnceAndOkSkips() {
    val state = SkipState()
    skipHost(state, intro)
    rule.onNodeWithText("Skip Intro").assertIsFocused()
    shot("skip_intro")
    key(Key.DirectionCenter)
    assertEquals(listOf(intro), skipped)
  }

  @Test fun playPauseNeverSkips() {
    val state = SkipState()
    skipHost(state, intro)
    key(Key.MediaPlayPause)
    assertTrue("Play/Pause is left to the player, which pauses", skipped.isEmpty())
    rule.onNodeWithText("Skip Intro").assertIsFocused()
  }

  @Test fun theButtonHidesAfterEightSeconds() {
    val state = SkipState()
    skipHost(state, intro)
    // settle() in skipHost has run 1.5 s of the 8.
    rule.mainClock.advanceTimeBy(5_000)
    rule.onNodeWithText("Skip Intro").assertExists()
    rule.mainClock.advanceTimeBy(2_000)
    rule.waitForIdle()
    rule.onNodeWithText("Skip Intro").assertDoesNotExist()
    assertTrue(state.hidden)
  }

  @Test fun showingTheControlsBringsTheButtonBackForAnotherEightSeconds() {
    val state = SkipState()
    skipHost(state, intro)
    rule.mainClock.advanceTimeBy(7_000)
    rule.waitForIdle()
    rule.onNodeWithText("Skip Intro").assertDoesNotExist()
    rule.runOnIdle { state.reveal() }
    settle() // 1.5 s of the new 8
    rule.onNodeWithText("Skip Intro").assertIsFocused()
    rule.mainClock.advanceTimeBy(5_000)
    rule.onNodeWithText("Skip Intro").assertExists()
    rule.mainClock.advanceTimeBy(2_000)
    rule.waitForIdle()
    rule.onNodeWithText("Skip Intro").assertDoesNotExist()
  }

  @Test fun hidingItByBackRemovesIt() {
    val state = SkipState()
    skipHost(state, intro)
    rule.runOnIdle { state.hide() }
    rule.waitForIdle()
    rule.onNodeWithText("Skip Intro").assertDoesNotExist()
  }

  @Test fun anOpenMenuKeepsFocusAwayAndGivesItBack() {
    val state = SkipState()
    var open by mutableStateOf(true)
    film { focus -> SkipHost(state, intro, blocked = false, focusBlocked = open, focusRequester = focus, onSkip = {}) }
    rule.onNodeWithText("Skip Intro").assertIsNotFocused()
    rule.runOnIdle { open = false }
    settle()
    rule.onNodeWithText("Skip Intro").assertIsFocused()
  }

  @Test fun aBlockedOfferShowsNothing() {
    skipHost(SkipState(), intro, blocked = true)
    rule.onNodeWithText("Skip Intro").assertDoesNotExist()
  }

  @Test fun skipCreditsNamesTheSceneAfterTheCredits() {
    skipHost(SkipState(), credits)
    rule.onNodeWithText("Skip Credits").assertIsFocused()
    rule.onNodeWithText("There is a scene after the credits").assertExists()
    shot("skip_credits")
    key(Key.DirectionCenter)
    assertEquals(listOf(credits), skipped)
  }

  @Test fun theOfferTimerIsEightSeconds() {
    assertEquals(8_000L, Skip.HIDE_AFTER_MS)
  }

  @Test fun upNextOffersWatchCreditsInsteadOfCancel() {
    val current = PlaybackRequest("fixture", "Ember Tide", "S4 E5   ·   The Lightkeeper")
    val next = NextUp("The Far Shore", PlaybackRequest("next", "Ember Tide", "S4 E6   ·   The Far Shore", durationHintMs = 2_760_000))
    var watched = 0
    film { focus ->
      LaunchedEffect(Unit) { withFrameNanos { }; focus.requestFocus() }
      UpNextCard(current, next, 10, false, focus, {}, { watched++ }, tracksLine = "English audio  ·  English subtitles")
    }
    rule.onNodeWithText("Up next in 10 s").assertExists()
    rule.onNodeWithText("Cancel").assertDoesNotExist()
    rule.onNodeWithText("Play now").assertIsFocused()
    shot("up_next_credits")
    key(Key.DirectionRight)
    rule.onNodeWithText("Watch credits").assertIsFocused()
    key(Key.DirectionCenter)
    assertEquals(1, watched)
  }

  private val wellFacts = PlaybackFacts(
    hardwareDecoder = true, videoMime = "video/hevc", videoWidth = 3840, videoHeight = 2160, frameRate = 23.976f,
    lumaBitDepth = 10, hdr = HdrKind.HDR10, audioMime = "audio/eac3", audioChannels = 6, audioLanguage = "English",
    audioOutput = "Passthrough to the TV", subtitles = "English · SRT · In the file", server = "Living room server · MKV · 6.1 GB",
    connection = "Wi-Fi · 62 Mbit/s", bufferSeconds = 21, bufferTargetSeconds = 24, bitrateMbit = 18.4, droppedFrames = 4, totalFrames = 31_216,
  )

  private fun info(facts: PlaybackFacts, versions: Int, copy: Boolean, actions: MutableList<InfoAction> = mutableListOf()) {
    val state = PlaybackInfoModel.build(facts, versions, vlcInstalled = true, canCopyDiagnostics = copy)
    film { focus ->
      LaunchedEffect(Unit) { withFrameNanos { }; focus.requestFocus() }
      InfoPanel(state, focus, { actions += it }, Modifier.align(Alignment.TopEnd).padding(top = 27.dp, end = 48.dp))
    }
  }

  @Test fun infoPanelAllIsWell() {
    info(wellFacts, versions = 1, copy = true)
    rule.onNodeWithText("Playing well").assertExists()
    rule.onNodeWithText("Copy diagnostics to phone").assertIsFocused()
    shot("info_panel_ok")
    key(Key.DirectionRight)
    rule.onNodeWithText("Play in VLC").assertIsFocused()
  }

  @Test fun infoPanelWithAProblemPutsTheFixFirst() {
    val bad = wellFacts.copy(bufferSeconds = 2, connectionMbit = 11.0, droppedFrames = 61, server = null, connection = "Wi-Fi · 11 Mbit/s")
    val actions = mutableListOf<InfoAction>()
    info(bad, versions = 2, copy = true, actions)
    rule.onNodeWithText("The network is too slow").assertExists()
    rule.onNodeWithText("Reconnect").assertIsFocused()
    rule.onNodeWithText("Reconnect opens a new connection and keeps your place.").assertExists()
    shot("info_panel_problem")
    key(Key.DirectionCenter)
    assertEquals(listOf(InfoAction.RECONNECT), actions)
    key(Key.DirectionRight)
    rule.onNodeWithText("Version").assertIsFocused()
  }

  @Test fun infoPanelWithOnlyWhatThePlayerKnowsHidesTheLiveNumbers() {
    val known = wellFacts.copy(
      bufferSeconds = null, bufferTargetSeconds = null, bitrateMbit = null, droppedFrames = null, totalFrames = null,
      audioOutput = null, subtitles = null, server = null, connection = null, container = "MKV",
    )
    info(known, versions = 1, copy = false)
    rule.onNodeWithText("Buffer").assertDoesNotExist()
    rule.onNodeWithText("Bitrate").assertDoesNotExist()
    rule.onNodeWithText("Dropped frames").assertDoesNotExist()
    rule.onNodeWithText("HEVC 10-bit · 2160p · 23.976 fps").assertExists()
    rule.onNodeWithText("Play in VLC").assertIsFocused()
    shot("info_panel_known")
  }
}
