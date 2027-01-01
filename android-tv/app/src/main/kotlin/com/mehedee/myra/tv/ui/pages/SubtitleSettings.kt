@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.mehedee.myra.tv.ui.pages

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import com.mehedee.myra.tv.R
import com.mehedee.myra.tv.player.subtitles.StyleField
import com.mehedee.myra.tv.player.subtitles.SubtitleStyle
import com.mehedee.myra.tv.player.tracks.Languages
import com.mehedee.myra.tv.player.tracks.PreferredLanguages
import com.mehedee.myra.tv.player.ui.PreviewSample
import com.mehedee.myra.tv.player.ui.SubtitlePreview
import com.mehedee.myra.tv.ui.components.FocusSurface
import com.mehedee.myra.tv.ui.components.ReturnLabel
import com.mehedee.myra.tv.ui.components.TvClock
import com.mehedee.myra.tv.ui.shell.LocalShell
import com.mehedee.myra.tv.ui.theme.MyraColors
import com.mehedee.myra.tv.ui.theme.MyraShapes
import com.mehedee.myra.tv.ui.theme.MyraType
import java.util.Locale
import kotlinx.coroutines.launch

/** The subtitle languages that Settings can pick, with "Off" first. */
internal val SubtitleLanguageChoices: List<String?> = listOf<String?>(null) + com.mehedee.myra.tv.player.tracks.PreferredLanguages.CHOICES

/** The audio languages that Settings can pick, with the file's own audio first. */
internal val AudioLanguageChoices: List<String?> = SubtitleLanguageChoices

internal fun languageName(code: String?, none: String): String =
  code?.let { Languages.displayName(it, Locale.ENGLISH) } ?: none

private fun step(choices: List<String?>, current: String?, delta: Int): String? =
  choices[((choices.indexOf(current).takeIf { it >= 0 } ?: 0) + delta).coerceIn(0, choices.lastIndex)]

private class SettingRow(
  val key: String,
  val label: String,
  val value: String,
  val swatch: Color? = null,
  val change: (Int) -> Unit,
)

/**
 * Settings → Subtitles: every value of the subtitle style and the two preferred languages, with a
 * preview over a film frame. Left and Right change the focused value; OK shows the sample full
 * screen; Back leaves it (the caller pops the page).
 */
@Composable
internal fun SubtitleSettingsPage(
  style: SubtitleStyle,
  languages: PreferredLanguages,
  onStyle: (SubtitleStyle) -> Unit,
  onLanguages: (PreferredLanguages) -> Unit,
  modifier: Modifier = Modifier,
) {
  var sample by remember { mutableStateOf(PreviewSample.ENGLISH) }
  var full by remember { mutableStateOf(false) }
  val first = remember { FocusRequester() }
  LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
  BackHandler(enabled = full) { full = false }

  val rows = buildList {
    StyleField.entries.forEach { field ->
      add(SettingRow(field.name.lowercase(), field.label, field.valueOf(style),
        swatch = Color(style.color.argb).takeIf { field == StyleField.COLOR }) { onStyle(field.step(style, it)) })
    }
    add(SettingRow("audio", "Preferred audio", languageName(languages.audio, "Original")) {
      onLanguages(languages.copy(audio = step(AudioLanguageChoices, languages.audio, it)))
    })
    add(SettingRow("subtitles", "Preferred subtitles", languageName(languages.subtitles, "Off")) {
      onLanguages(languages.copy(subtitles = step(SubtitleLanguageChoices, languages.subtitles, it)))
    })
    add(SettingRow("sample", "Preview language", sample.label) {
      sample = PreviewSample.entries[(sample.ordinal + it).coerceIn(0, PreviewSample.entries.lastIndex)]
    })
  }

  Box(
    modifier.fillMaxSize().onPreviewKeyEvent {
      // While the sample shows full screen, any key but Back returns to the rows. Back goes to the BackHandler.
      if (!full || it.key == Key.Back) false else {
        if (it.type == KeyEventType.KeyDown) full = false
        true
      }
    },
  ) {
    Column(Modifier.padding(start = 52.dp, top = 34.dp)) {
      ReturnLabel("Settings")
      Spacer(Modifier.height(8.dp))
      Text("Subtitles", style = MyraType.headline)
      Spacer(Modifier.height(18.dp))
      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        rows.forEachIndexed { index, row ->
          FocusSurface(
            { full = true }, "${row.label}, ${row.value}", MyraShapes.card,
            Modifier.width(340.dp).height(38.dp).testTag("subs:${row.key}")
              .then(if (index == 0) Modifier.focusRequester(first) else Modifier)
              .focusProperties { left = FocusRequester.Cancel; right = FocusRequester.Cancel }
              .onPreviewKeyEvent {
                val delta = when (it.key) {
                  Key.DirectionLeft -> -1
                  Key.DirectionRight -> 1
                  else -> return@onPreviewKeyEvent false
                }
                if (it.type == KeyEventType.KeyDown) row.change(delta)
                true
              },
            containerColor = MyraColors.surface, focusedContainerColor = MyraColors.focusFill, focusedContentColor = MyraColors.ink,
          ) {
            Row(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
              Text(row.label, Modifier.weight(1f), style = MyraType.label)
              row.swatch?.let {
                Box(Modifier.padding(end = 8.dp).size(12.dp).clip(MyraShapes.pill).background(it))
              }
              Text(row.value, style = MyraType.label)
            }
          }
        }
        FocusSurface(
          { onStyle(SubtitleStyle.DEFAULT) }, "Reset to standard", MyraShapes.pill,
          Modifier.padding(top = 6.dp).height(34.dp).testTag("subs:reset")
            .focusProperties { left = FocusRequester.Cancel },
          containerColor = MyraColors.surfaceRaised, focusedContainerColor = MyraColors.focusFill, focusedContentColor = MyraColors.ink,
        ) {
          Text("Reset to standard", Modifier.align(Alignment.Center).padding(horizontal = 18.dp), style = MyraType.action)
        }
      }
    }
    TvClock(Modifier.align(Alignment.TopEnd).padding(top = 31.dp, end = 51.dp))
    Column(Modifier.padding(start = 440.dp, top = 104.dp).width(468.dp)) {
      Box(Modifier.fillMaxWidth().height(263.dp).clip(MyraShapes.card).testTag("subs:preview")) {
        Image(painterResource(R.drawable.sample_ember), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        SubtitlePreview(style, sample.lines, Modifier.fillMaxSize())
      }
      Spacer(Modifier.height(14.dp))
      Text(
        "The preview shows about half of the real size. Press OK on any row to see it on the full screen.",
        style = MyraType.detail, color = MyraColors.text2,
      )
      Text(
        "These settings do not change picture subtitles (PGS).",
        Modifier.padding(top = 4.dp), style = MyraType.detail, color = MyraColors.text3,
      )
    }
    if (full) {
      Box(Modifier.fillMaxSize().background(Color.Black).testTag("subs:full")) {
        Image(painterResource(R.drawable.sample_ember), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        SubtitlePreview(style, sample.lines, Modifier.fillMaxSize())
      }
    }
  }
}

/** The page of the shell. It follows the saved style and languages and saves each change. */
@Composable
internal fun SubtitleSettingsScreen() {
  val library = LocalShell.current.library
  val scope = rememberCoroutineScope()
  LaunchedEffect(library) { library.loadPlayerSettings() }
  val style by library.subtitleStyle.collectAsState()
  val languages by library.languages.collectAsState()
  SubtitleSettingsPage(
    style = style ?: return,
    languages = languages ?: return,
    onStyle = { scope.launch { library.saveSubtitleStyle(it) } },
    onLanguages = { scope.launch { library.saveLanguages(it) } },
  )
}
