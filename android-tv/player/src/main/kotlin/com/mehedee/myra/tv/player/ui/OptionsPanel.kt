@file:OptIn(
  androidx.tv.material3.ExperimentalTvMaterial3Api::class,
  androidx.compose.ui.ExperimentalComposeUiApi::class,
)

package com.mehedee.myra.tv.player.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.mehedee.myra.tv.player.VersionOption
import com.mehedee.myra.tv.player.engine.PlayerController
import com.mehedee.myra.tv.player.engine.TrackChoice
import java.util.Locale

internal enum class Tab(val title: String) {
  AUDIO("Audio"), SUBTITLES("Subtitles"), SYNC("Subtitle sync"), VERSION("Quality / version"), SPEED("Speed"), PLAYER("Player")
}

private val speeds = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)

@Composable
internal fun OptionsPanel(
  controller: PlayerController,
  focusRequester: FocusRequester,
  versions: List<VersionOption>,
  currentUrl: String,
  onSwitchVersion: (VersionOption) -> Unit,
  onPlayInVlc: () -> Unit,
  onTransport: () -> Unit,
) {
  OptionsLayout(focusRequester, versions.size > 1, onTransport) { tab ->
    when (tab) {
      Tab.AUDIO, Tab.SUBTITLES -> {
        // Reading the version redraws the list when the player changes tracks.
        val version = controller.tracksVersion
        val choices = remember(tab, version) {
          if (tab == Tab.AUDIO) controller.audioChoices() else controller.subtitleChoices()
        }
        if (choices.isEmpty()) Text("No audio tracks", color = Tokens.text2, fontSize = 16.sp)
        else ChoiceList(choices)
      }
      Tab.SYNC -> {
        val offset = controller.subtitleOffsetMs
        Text(
          "Delay ${String.format(Locale.ROOT, "%+.1f", offset / 1000f)} s",
          color = Tokens.text,
          fontSize = 20.sp,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
          PillButton("Earlier 0.1 s", { controller.changeSubtitleOffset(offset - 100) })
          PillButton("Later 0.1 s", { controller.changeSubtitleOffset(offset + 100) })
          PillButton("Reset", { controller.changeSubtitleOffset(0) })
        }
      }
      Tab.VERSION -> ChoiceList(
        versions.map { version ->
          TrackChoice(version.label, version.url == currentUrl) { onSwitchVersion(version) }
        },
      )
      Tab.SPEED -> ChoiceList(
        speeds.map { speed ->
          TrackChoice("${speed.toString().removeSuffix(".0")}×", speed == controller.speed) {
            controller.changeSpeed(speed)
          }
        },
      )
      Tab.PLAYER -> PillButton("Play in VLC", onPlayInVlc)
    }
  }
}

@Composable
internal fun OptionsLayout(
  focusRequester: FocusRequester,
  hasVersions: Boolean,
  onTransport: () -> Unit,
  content: @Composable (Tab) -> Unit,
) {
  var tab by remember { mutableStateOf(Tab.AUDIO) }
  val tabFocus = remember(focusRequester) {
    Tab.entries.associateWith { if (it == Tab.AUDIO) focusRequester else FocusRequester() }
  }
  Column(
    Modifier.padding(start = 50.dp, top = 102.dp).size(560.dp, 217.dp)
      .background(Color(0xF7121822), RoundedCornerShape(16.dp))
      .border(1.dp, Tokens.line, RoundedCornerShape(16.dp))
      .padding(horizontal = 13.dp, vertical = 14.dp)
      .focusProperties { exit = { FocusRequester.Cancel } }.focusGroup(),
  ) {
    Row(
      Modifier.horizontalScroll(rememberScrollState()).padding(6.dp)
        .onPreviewKeyEvent {
          if (it.key != Key.DirectionUp) false else {
            if (it.type == KeyEventType.KeyDown) onTransport()
            true
          }
        }.focusGroup(),
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Tab.entries.filter { it != Tab.VERSION || hasVersions }.forEach { entry ->
        PlayerAction(
          { tab = entry },
          Modifier.focusRequester(tabFocus.getValue(entry))
            .onFocusChanged { if (it.isFocused) tab = entry }.height(31.dp),
          chosen = tab == entry,
        ) { ink -> Text(entry.title, color = ink, fontSize = 13.sp, letterSpacing = 0.sp, maxLines = 1) }
      }
    }
    Column(
      Modifier.fillMaxWidth().padding(top = 5.dp)
        .focusProperties {
          exit = { if (it == FocusDirection.Up) tabFocus.getValue(tab) else FocusRequester.Cancel }
        }.focusGroup(),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) { key(tab) { content(tab) } }
  }
}

@Composable
internal fun ChoiceList(choices: List<TrackChoice>) {
  LazyColumn(contentPadding = PaddingValues(6.dp)) {
    items(choices.size, key = { "$it:${choices[it].label}" }) { index ->
      val choice = choices[index]
      PlayerAction(choice.select, Modifier.fillMaxWidth().height(43.dp).drawBehind {
        drawLine(Tokens.line, Offset.Zero, Offset(size.width, 0f), 1.dp.toPx())
      }, chosen = choice.selected) { ink ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
          Text(if (choice.selected) "✓" else "", Modifier.width(25.dp), color = ink, fontSize = 16.sp)
          Text(choice.label.substringBefore(" · "), Modifier.weight(1f), color = ink, fontSize = 15.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
          Text(choice.label.substringAfter(" · ", ""), Modifier.widthIn(max = 260.dp), fontSize = 14.sp,
            color = if (ink == Tokens.text) Tokens.text2 else ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
      }
    }
  }
}
