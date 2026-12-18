@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.mehedee.myra.tv.player.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.mehedee.myra.tv.player.HealthLevel
import com.mehedee.myra.tv.player.InfoAction
import com.mehedee.myra.tv.player.InfoPanelState
import com.mehedee.myra.tv.player.InfoStat
import com.mehedee.myra.tv.player.PlaybackInfoModel
import com.mehedee.myra.tv.player.VersionOption
import kotlinx.coroutines.delay

private val panelShape = RoundedCornerShape(16.dp)
private val section = Color(0xFF92CBFF)
private val muted = Color(0xFFBEC8D6)

private fun HealthLevel.color(): Color = when (this) {
  HealthLevel.GOOD -> Color(0xFF30D158)
  HealthLevel.WARNING -> Color(0xFFFFD60A)
  HealthLevel.BAD -> Color(0xFFFF453A)
  HealthLevel.NEUTRAL -> muted
}

private fun InfoAction.label(first: Boolean, problem: Boolean) = when (this) {
  InfoAction.RECONNECT -> "Reconnect"
  InfoAction.VERSION -> "Version"
  InfoAction.PLAY_IN_VLC -> "Play in VLC"
  InfoAction.COPY_DIAGNOSTICS -> if (problem || !first) "Copy to phone" else "Copy diagnostics to phone"
}

private fun InfoAction.hint() = when (this) {
  InfoAction.RECONNECT -> "Reconnect opens a new connection and keeps your place."
  InfoAction.VERSION -> "Choose a smaller or different version of this film."
  InfoAction.PLAY_IN_VLC -> "Opens this film in VLC at the same place."
  InfoAction.COPY_DIAGNOSTICS ->
    "Shows a code to scan on your phone. Passwords and full addresses are removed. Nothing is uploaded."
}

/**
 * The Info panel: one plain sentence, then the live numbers that are known, then the details, then the
 * best fix first. It sits at the right so the film stays in view. Focus goes straight to the first
 * action: the details are for reading only. The diagnostics action waits for the phone code.
 */
@Composable
internal fun InfoPanel(
  state: InfoPanelState,
  focusRequester: FocusRequester,
  onAction: (InfoAction) -> Unit,
  modifier: Modifier = Modifier,
) {
  var focused by remember { mutableStateOf(state.actions.firstOrNull()) }
  val problem = state.level == HealthLevel.WARNING || state.level == HealthLevel.BAD
  Column(
    modifier.width(410.dp)
      .background(Color(0xF7121822), panelShape)
      .border(1.dp, Tokens.line, panelShape)
      .padding(horizontal = 21.dp, vertical = 19.dp)
      .focusProperties { exit = { FocusRequester.Cancel } }
      // With no action the panel itself takes focus, so Back and the remote keep working.
      .then(if (state.actions.isEmpty()) Modifier.focusRequester(focusRequester).focusable() else Modifier)
      .focusGroup()
      .testTag("info"),
  ) {
    Text("PLAYBACK", color = section, fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 2.sp, fontWeight = FontWeight.Bold)
    Row(Modifier.padding(top = 5.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
      Box(Modifier.size(10.dp).background(state.level.color(), RoundedCornerShape(99.dp)))
      Text(state.verdict, color = Tokens.text, fontSize = 19.sp, lineHeight = 23.sp, fontWeight = FontWeight.SemiBold)
    }
    Text(state.why, Modifier.padding(top = 3.dp), color = Tokens.text2, fontSize = 13.sp, lineHeight = 17.sp)
    if (state.stats.isNotEmpty()) {
      Row(Modifier.fillMaxWidth().padding(top = 13.dp, bottom = 11.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        state.stats.forEach { Stat(it, Modifier.weight(1f)) }
      }
    } else {
      Box(Modifier.height(11.dp))
    }
    state.rows.forEach { row ->
      Box(Modifier.fillMaxWidth().height(1.dp).background(Tokens.line))
      Row(
        Modifier.fillMaxWidth().padding(vertical = 3.9.dp),
      ) {
        Text(row.label, Modifier.width(104.dp), color = muted, fontSize = 13.sp, lineHeight = 17.sp, maxLines = 1)
        Text(
          row.value, Modifier.weight(1f), color = Tokens.text, fontSize = 13.sp, lineHeight = 17.sp,
          fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
      }
    }
    if (state.actions.isNotEmpty()) {
      // Four actions do not fit one line, so the last wraps instead of being cut.
      FlowRow(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        state.actions.forEachIndexed { index, action ->
          PillButton(
            action.label(index == 0, problem), { onAction(action) },
            Modifier.then(if (index == 0) Modifier.focusRequester(focusRequester) else Modifier)
              .onFocusChanged { if (it.isFocused) focused = action }
              .testTag("info:$action"),
          )
        }
      }
      (focused ?: state.actions.first()).let {
        Text(it.hint(), Modifier.padding(top = 10.dp), color = muted, fontSize = 12.sp, lineHeight = 16.sp)
      }
    }
  }
}

@Composable
private fun Stat(stat: InfoStat, modifier: Modifier = Modifier) {
  Column(modifier) {
    Text(stat.label, color = muted, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 1)
    Text(
      stat.value, color = if (stat.level == HealthLevel.GOOD) Tokens.text else stat.level.color(),
      fontSize = 22.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
    )
    // The bar keeps its place when it is hidden, so the three numbers line up.
    Box(Modifier.padding(vertical = 3.dp).fillMaxWidth().height(3.dp)) {
      stat.fraction?.let { fraction ->
        Box(Modifier.fillMaxWidth().height(3.dp).background(Color(0x38FFFFFF), RoundedCornerShape(9.dp)))
        Box(Modifier.fillMaxWidth(fraction).height(3.dp).background(
          if (stat.level == HealthLevel.GOOD) Tokens.accent else stat.level.color(), RoundedCornerShape(9.dp)))
      }
    }
    Text(stat.caption, color = muted, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 1)
  }
}

/** The choice of release, from the Info panel. Back returns to the panel. */
@Composable
internal fun VersionPicker(
  versions: List<VersionOption>,
  currentUrl: String,
  focusRequester: FocusRequester,
  onPick: (VersionOption) -> Unit,
  modifier: Modifier = Modifier,
) {
  val current = versions.indexOfFirst { it.url == currentUrl }.coerceAtLeast(0)
  SheetSurface(modifier.width(410.dp).heightIn(max = 360.dp).testTag("versions")) {
    SectionLabel("VERSION")
    versions.forEachIndexed { index, version ->
      SheetOption(
        version.label, null, version.url == currentUrl, { onPick(version) },
        if (index == current) Modifier.focusRequester(focusRequester) else Modifier,
      )
    }
  }
}

/**
 * The Info button's default panel: the playback health with the live numbers, the details, and the
 * best fix first, at the right. "Version" opens the list of versions in its place. The numbers are
 * read again every second.
 */
@Composable
internal fun DefaultInfoSheet(context: InfoContext, modifier: Modifier = Modifier) {
  var tick by remember { mutableIntStateOf(0) }
  LaunchedEffect(Unit) {
    while (true) {
      delay(1_000)
      tick++
    }
  }
  val versions = context.request.versions
  val corner = Modifier.padding(top = 27.dp, end = 48.dp)
  Box(modifier.fillMaxSize()) {
    val at = Modifier.align(Alignment.TopEnd).then(corner)
    val focus = remember(context.versionsOpen) { FocusRequester() }
    androidx.compose.runtime.key(context.versionsOpen) { FocusOnOpen(focus) }
    if (context.versionsOpen) {
      VersionPicker(
        versions = versions,
        currentUrl = context.request.url,
        focusRequester = focus,
        onPick = { version ->
          context.setVersionsOpen(false)
          context.onSwitchVersion(version)
        },
        modifier = at,
      )
    } else {
      val state = remember(tick, context.positionMs / 1000, versions.size, context.vlcInstalled) {
        PlaybackInfoModel.build(context.facts(), versions.size, context.vlcInstalled, canCopyDiagnostics = false)
      }
      InfoPanel(
        state = state,
        focusRequester = focus,
        onAction = { action ->
          when (action) {
            InfoAction.RECONNECT -> { context.onReconnect(); context.close() }
            InfoAction.VERSION -> context.setVersionsOpen(true)
            InfoAction.PLAY_IN_VLC -> context.onPlayInVlc()
            // The phone code is not built yet; the action is not offered before then.
            InfoAction.COPY_DIAGNOSTICS -> Unit
          }
        },
        modifier = at,
      )
    }
  }
}
