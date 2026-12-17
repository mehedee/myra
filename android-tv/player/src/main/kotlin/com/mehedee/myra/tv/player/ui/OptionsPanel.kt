@file:OptIn(
  androidx.tv.material3.ExperimentalTvMaterial3Api::class,
  androidx.compose.ui.ExperimentalComposeUiApi::class,
)

package com.mehedee.myra.tv.player.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ListItem
import androidx.tv.material3.Text
import com.mehedee.myra.tv.player.VersionOption
import com.mehedee.myra.tv.player.engine.PlayerController
import com.mehedee.myra.tv.player.engine.TrackChoice
import java.util.Locale

private enum class Tab(val title: String) {
  AUDIO("Audio"), SUBTITLES("Subtitles"), SYNC("Subtitle sync"), VERSION("Version"), SPEED("Speed"), PLAYER("Player")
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
  modifier: Modifier = Modifier,
) {
  var tab by remember { mutableStateOf(Tab.AUDIO) }
  val tabFocus = remember {
    Tab.entries.associateWith { if (it == Tab.AUDIO) focusRequester else FocusRequester() }
  }
  Column(
    modifier
      .fillMaxWidth()
      .height(300.dp)
      .background(Tokens.surfaceRaised, RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
      .padding(start = OverscanX, end = OverscanX, top = 16.dp, bottom = OverscanY),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      Tab.entries.filter { it != Tab.VERSION || versions.size > 1 }.forEach { entry ->
        val focus = Modifier.focusRequester(tabFocus.getValue(entry))
        PillButton(
          label = if (entry == tab) "• ${entry.title}" else entry.title,
          onClick = { tab = entry },
          modifier = focus.onFocusChanged { if (it.isFocused) tab = entry },
        )
      }
    }
    // Up from the content returns to the open tab, not to the nearest one.
    Column(
      Modifier
        .focusProperties {
          exit = { if (it == FocusDirection.Up) tabFocus.getValue(tab) else FocusRequester.Default }
        }
        .focusGroup(),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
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
}

@Composable
private fun ChoiceList(choices: List<TrackChoice>) {
  LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    items(choices) { choice ->
      ListItem(
        selected = choice.selected,
        onClick = choice.select,
        headlineContent = { Text(choice.label) },
        trailingContent = if (choice.selected) ({ Text("✓") }) else null,
      )
    }
  }
}
