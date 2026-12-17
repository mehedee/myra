package com.mehedee.myra.tv.ui.pages

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import com.mehedee.myra.tv.ui.components.*
import com.mehedee.myra.tv.ui.theme.*
import com.mehedee.myra.tv.update.UpdateState
import com.mehedee.myra.tv.update.Updater

@Composable
fun UpdatesScreen(updater: Updater, onBack: () -> Unit) {
  val state by updater.state.collectAsStateWithLifecycle()
  val busy by updater.busy.collectAsStateWithLifecycle()
  val button = remember { FocusRequester() }
  fun leave() {
    updater.cancel()
    onBack()
  }
  BackHandler(onBack = ::leave)
  // The button's label changes with the state; focus stays on it.
  LaunchedEffect(Unit) { withFrameNanos { }; runCatching { button.requestFocus() } }

  val title = when (val now = state) {
    UpdateState.Idle -> "Updates"
    UpdateState.Checking -> "Checking for updates…"
    is UpdateState.UpToDate -> "Myra ${now.versionName} is up to date"
    is UpdateState.Available -> "Myra ${now.version.versionName} is available"
    is UpdateState.NeedsPermission -> "Myra ${now.version.versionName} is available"
    is UpdateState.Downloading -> "Downloading Myra ${now.version.versionName}"
    is UpdateState.Installing -> "Installing Myra ${now.version.versionName}"
    is UpdateState.AwaitingConfirmation -> "Waiting for confirmation"
    is UpdateState.Failed -> "Update"
  }
  val message = when (val now = state) {
    is UpdateState.Available -> now.message ?: "Myra closes while Android installs it. Your library stays on the TV."
    is UpdateState.NeedsPermission -> now.message
    is UpdateState.Downloading -> "${(now.progress * 100).toInt()}%"
    is UpdateState.Installing -> "Confirm the install when Android asks."
    is UpdateState.AwaitingConfirmation -> "Choose Continue to answer Android's install question."
    is UpdateState.Failed -> now.message
    else -> ""
  }
  // While a try is still ending, nothing may start another one.
  val actions: List<Pair<String, () -> Unit>> = when (state) {
    is UpdateState.Available -> if (busy) emptyList() else listOf("Install" to updater::install)
    is UpdateState.NeedsPermission -> listOf("Open settings" to updater::openInstallSettings, "Install" to updater::install)
    is UpdateState.Installing -> if (busy) emptyList() else listOf("Try again" to updater::install)
    is UpdateState.AwaitingConfirmation -> listOf("Continue" to updater::confirm)
    is UpdateState.Failed -> if (busy) emptyList() else listOf("Try again" to updater::check)
    else -> emptyList()
  } + ("Back" to ::leave)

  Column(
    Modifier.fillMaxSize().background(MyraColors.bg).padding(start = 64.dp, top = 113.dp, end = 64.dp),
    verticalArrangement = Arrangement.spacedBy(20.dp),
  ) {
    Text(title, style = MyraType.headline)
    Text(message, Modifier.width(560.dp), style = MyraType.body, color = MyraColors.body)
    (state as? UpdateState.Downloading)?.let { ProgressBar(it.progress, Modifier.width(560.dp)) }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      actions.forEachIndexed { index, (label, run) ->
        key(index) {
          PillButton(
            label, run,
            (if (index == 0) Modifier.focusRequester(button) else Modifier).testTag("update:$label"),
          )
        }
      }
    }
  }
}
