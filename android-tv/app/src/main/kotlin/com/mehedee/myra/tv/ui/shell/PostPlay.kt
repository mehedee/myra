@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.mehedee.myra.tv.ui.shell

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import com.mehedee.myra.tv.core.recommend.Thumb
import com.mehedee.myra.tv.ui.components.PillButton
import com.mehedee.myra.tv.ui.components.ThumbButtons
import com.mehedee.myra.tv.ui.model.ThumbPrompt
import com.mehedee.myra.tv.ui.theme.MyraColors
import com.mehedee.myra.tv.ui.theme.MyraShapes
import com.mehedee.myra.tv.ui.theme.MyraType
import kotlinx.coroutines.delay

const val POST_PLAY_MILLIS = 15_000L

/**
 * "Did you like it?" in a corner. It never takes focus: the viewer moves to it with Up, through
 * [entry]. The page stays usable, and the card leaves by itself unless the viewer is on it.
 */
@Composable
fun PostPlayCard(
  prompt: ThumbPrompt,
  entry: FocusRequester,
  focused: Boolean,
  onFocused: (Boolean) -> Unit,
  onThumb: (Thumb) -> Unit,
  onDismiss: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val dismiss by rememberUpdatedState(onDismiss)
  val report by rememberUpdatedState(onFocused)
  BackHandler(enabled = focused, onBack = onDismiss)
  DisposableEffect(Unit) { onDispose { report(false) } }
  LaunchedEffect(prompt, focused) {
    if (focused) return@LaunchedEffect
    delay(POST_PLAY_MILLIS)
    dismiss()
  }
  Column(
    modifier.clip(MyraShapes.panel).background(MyraColors.menu).padding(18.dp)
      .onFocusChanged { report(it.hasFocus) }.focusGroup().testTag("postplay"),
  ) {
    Text("Did you like ${prompt.title}?", Modifier.widthIn(max = 300.dp), style = MyraType.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
    Spacer(Modifier.height(12.dp))
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
      ThumbButtons(null, { it?.let(onThumb) }) { if (it == Thumb.UP) Modifier.focusRequester(entry) else Modifier }
      PillButton("Dismiss", onDismiss, Modifier.testTag("postplay:dismiss"))
    }
    if (!focused) {
      Text("Press Up to rate", Modifier.padding(top = 8.dp), style = MyraType.caption, color = MyraColors.text2)
    }
  }
}
