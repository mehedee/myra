package com.mehedee.myra.tv.player.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import com.mehedee.myra.tv.player.Skip
import com.mehedee.myra.tv.player.SkipKind
import com.mehedee.myra.tv.player.SkipOffer
import kotlinx.coroutines.delay

/** Whether the skip button for one offer is hidden, and when its 8 s run out. One per offer. */
internal class SkipState {
  var hidden by mutableStateOf(false)
    private set
  var kick by mutableIntStateOf(0)
    private set

  /** Back, or the 8 s running out. */
  fun hide() {
    hidden = true
  }

  /** The controls were shown: a hidden button returns and its 8 s start again. */
  fun reveal() {
    hidden = false
    kick++
  }

  fun visible(offer: SkipOffer?, blocked: Boolean) = offer != null && !hidden && !blocked
}

/** A new offer (another kind or target) gets a fresh state. */
@Composable
internal fun rememberSkipState(offer: SkipOffer?): SkipState = remember(offer?.key) { SkipState() }

/**
 * Shows Skip Intro or Skip Credits for [offer], takes focus at once, and hides it after 8 s.
 * [blocked] hides it, for example behind an Up Next card or an error. [focusBlocked] keeps focus away,
 * for example while a menu is open. OK on the focused button calls [onSkip]. The host does not read
 * Play/Pause or Back: the player handles them before focus, so Play/Pause always pauses.
 */
@Composable
internal fun SkipHost(
  state: SkipState,
  offer: SkipOffer?,
  blocked: Boolean,
  focusBlocked: Boolean,
  focusRequester: FocusRequester,
  onSkip: (SkipOffer) -> Unit,
) {
  val visible = state.visible(offer, blocked)
  LaunchedEffect(offer?.key, state.kick, visible) {
    if (visible) {
      delay(Skip.HIDE_AFTER_MS)
      state.hide()
    }
  }
  LaunchedEffect(visible, focusBlocked) {
    if (visible && !focusBlocked) {
      withFrameNanos { }
      runCatching { focusRequester.requestFocus() }
    }
  }
  if (offer == null || !visible) return
  val keepOut = Modifier.focusProperties { canFocus = !focusBlocked }
  val jump = { onSkip(offer) }
  if (offer.kind == SkipKind.INTRO) SkipIntroButton(focusRequester, jump, keepOut)
  else SkipCreditsButton(focusRequester, jump, keepOut)
}
