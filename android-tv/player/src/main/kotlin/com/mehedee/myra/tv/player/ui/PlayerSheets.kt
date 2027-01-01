@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.mehedee.myra.tv.player.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.mehedee.myra.tv.player.PictureMode
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.mehedee.myra.tv.player.PlayerTime
import com.mehedee.myra.tv.player.subtitles.StyleField
import com.mehedee.myra.tv.player.subtitles.SubtitleStyle
import com.mehedee.myra.tv.player.subtitles.SubtitleStyleOptions
import com.mehedee.myra.tv.player.tracks.Languages
import com.mehedee.myra.tv.player.tracks.PlayerTrack
import com.mehedee.myra.tv.player.tracks.PreferredLanguages
import com.mehedee.myra.tv.player.tracks.RememberedChoices
import com.mehedee.myra.tv.player.tracks.TrackKind
import com.mehedee.myra.tv.player.tracks.TrackList
import com.mehedee.myra.tv.player.viewing.SleepOption
import com.mehedee.myra.tv.player.viewing.SleepTimerState
import java.util.Locale

/** The speeds that the Speed button offers. */
internal val PlayerSpeeds = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)

internal fun speedLabel(speed: Float): String = "${speed.toString().removeSuffix(".0")}×"

/** The rounded panel that holds every menu of the player. */
@Composable
internal fun SheetSurface(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
  Column(
    modifier
      .background(Tokens.sheet, RoundedCornerShape(16.dp))
      .border(1.dp, Tokens.line, RoundedCornerShape(16.dp))
      .padding(18.dp)
      .focusProperties { exit = { FocusRequester.Cancel } }
      .focusGroup(),
    content = content,
  )
}

@Composable
internal fun SectionLabel(text: String) {
  Text(
    text, Modifier.padding(start = 10.dp, bottom = 6.dp), color = Tokens.section, fontSize = 13.sp,
    fontWeight = FontWeight.SemiBold,
  )
}

@Composable
private fun Rule() {
  Box(Modifier.padding(vertical = 8.dp).fillMaxWidth().height(1.dp).background(Tokens.line))
}

/** One row of a menu: a check, a name and a detail line. */
@Composable
internal fun SheetOption(
  title: String,
  detail: String?,
  checked: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  trailing: (@Composable (Color) -> Unit)? = null,
) {
  PlayerAction(onClick, modifier.fillMaxWidth().heightIn(min = 42.dp), chosen = checked) { ink ->
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
      Text(if (checked) "✓" else "", Modifier.width(24.dp), color = if (ink == Tokens.text) Tokens.accent else ink, fontSize = 15.sp)
      Column(Modifier.weight(1f)) {
        Text(title, color = ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (!detail.isNullOrEmpty()) {
          Text(detail, color = if (ink == Tokens.text) Tokens.text2 else ink, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
      }
      trailing?.invoke(ink)
    }
  }
}

@Composable
private fun Switch(on: Boolean, ink: Color) {
  Box(
    Modifier.size(34.dp, 20.dp)
      .background(if (on) Tokens.accent else Color.White.copy(alpha = 0.25f), RoundedCornerShape(10.dp))
      .padding(2.dp),
    contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart,
  ) { Box(Modifier.size(16.dp).background(if (on) Color.White else ink.copy(alpha = 0.85f), RoundedCornerShape(8.dp))) }
}

/** Moves focus to [target] after the layout has placed it. */
@Composable
internal fun FocusOnOpen(target: FocusRequester) {
  LaunchedEffect(Unit) {
    repeat(5) {
      withFrameNanos { }
      if (runCatching { target.requestFocus() }.isSuccess) return@LaunchedEffect
    }
  }
}

// ---- Audio and subtitles ----

/** What a track row says under its name: codec, layout, and where it came from. */
internal fun trackDetail(track: PlayerTrack, note: String?): String {
  val codec = track.codec?.let { if (it in PICTURE_CODECS) "$it picture" else it }
  val source = if (track.kind == TrackKind.SUBTITLE) (if (track.external) "Separate file" else "In the file") else null
  return listOfNotNull(codec, track.channelLayout, "Forced".takeIf { track.forced }, source, note).joinToString(" · ")
}

private val PICTURE_CODECS = setOf("PGS", "VobSub", "DVB")

/** The name of a track row: the file's own title when it adds to the language, else the language. */
internal fun trackTitle(track: PlayerTrack): String =
  track.label?.takeIf { !it.equals(track.languageName, ignoreCase = true) } ?: track.languageName

/** The row that stands in for the audio list while it is empty. */
internal const val NO_AUDIO_TITLE = "No audio tracks yet"

/** The text of "Prefer English audio", for the language Settings chose, or English when it chose none. */
internal fun preferAudioTitle(languages: PreferredLanguages): String =
  "Prefer ${Languages.displayName(languages.audio ?: Languages.ENGLISH, Locale.ENGLISH)} audio"

/**
 * One sheet with the audio list on the left and the subtitle list on the right. [startOn] picks the
 * column that has focus first; the selected track of that column is focused.
 */
@Composable
internal fun TrackSheet(
  tracks: TrackList,
  remembered: RememberedChoices,
  languages: PreferredLanguages,
  title: String,
  episode: Boolean,
  startOn: TrackKind,
  syncSummary: String,
  onSelect: (PlayerTrack) -> Unit,
  onSubtitlesOff: () -> Unit,
  onLanguagesChange: (PreferredLanguages) -> Unit,
  onSyncAndStyle: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val audioStart = remember { FocusRequester() }
  val subtitleStart = remember { FocusRequester() }
  val selectedAudio = tracks.audio.indexOfFirst { it.selected }.coerceAtLeast(0)
  val selectedSubtitle = if (tracks.subtitlesOff) -1 else tracks.subtitles.indexOfFirst { it.selected }.coerceAtLeast(0)
  FocusOnOpen(if (startOn == TrackKind.AUDIO) audioStart else subtitleStart)

  SheetSurface(modifier.width(668.dp)) {
    Row(Modifier.fillMaxWidth().heightIn(max = 330.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
      Column(
        Modifier.weight(1f).verticalScroll(rememberScrollState()).switchColumn(Key.DirectionRight, subtitleStart),
      ) {
        SectionLabel("Audio")
        // While nothing is listed (buffering, or no playable audio) the placeholder takes the focus,
        // so the column can still be entered and left with the D-pad.
        if (tracks.audio.isEmpty()) {
          SheetOption(
            NO_AUDIO_TITLE, "They show once the file has loaded", false, {},
            Modifier.testTag("audio:none").focusRequester(audioStart),
          )
        }
        tracks.audio.forEachIndexed { index, track ->
          val note = "First in the file".takeIf {
            index == 0 && track.selected && tracks.audio.size > 1 && remembered.audio == null
          }
          SheetOption(
            trackTitle(track), trackDetail(track, note), track.selected, { onSelect(track) },
            Modifier.testTag("audio:${track.id}").then(if (index == selectedAudio) Modifier.focusRequester(audioStart) else Modifier),
          )
        }
        Rule()
        val on = languages.audio != null
        SheetOption(
          preferAudioTitle(languages), "For titles you have not set yourself", false,
          { onLanguagesChange(languages.copy(audio = if (on) null else Languages.ENGLISH)) },
          Modifier.testTag("prefer-audio"),
        ) { ink -> Switch(on, ink) }
        if (remembered.audio != null || remembered.subtitle != null) {
          Column(
            Modifier.padding(top = 8.dp).fillMaxWidth().background(Tokens.selected, RoundedCornerShape(8.dp)).padding(10.dp),
          ) {
            Text(
              if (episode) "Remembered for this series" else "Remembered for this film",
              color = Tokens.selectedText, fontSize = 13.sp, fontWeight = FontWeight.Bold,
            )
            Text(
              if (episode) "Every episode of $title opens with these tracks." else "$title opens with these tracks.",
              color = Tokens.text2, fontSize = 12.sp, lineHeight = 16.sp,
            )
          }
        }
      }
      Column(
        Modifier.weight(1f).verticalScroll(rememberScrollState()).switchColumn(Key.DirectionLeft, audioStart),
      ) {
        SectionLabel("Subtitles")
        SheetOption(
          "Off", null, tracks.subtitlesOff, onSubtitlesOff,
          Modifier.testTag("sub:off").then(if (selectedSubtitle < 0) Modifier.focusRequester(subtitleStart) else Modifier),
        )
        tracks.subtitles.forEachIndexed { index, track ->
          SheetOption(
            trackTitle(track), trackDetail(track, null), track.selected, { onSelect(track) },
            Modifier.testTag("sub:${track.id}").then(if (index == selectedSubtitle) Modifier.focusRequester(subtitleStart) else Modifier),
          )
        }
        Rule()
        SheetOption("Sync and style", syncSummary, false, onSyncAndStyle, Modifier.testTag("sync"))
      }
    }
  }
}

/** Sends [key] to [target] and keeps the opposite arrow from leaving the sheet. */
private fun Modifier.switchColumn(key: Key, target: FocusRequester): Modifier = onPreviewKeyEvent {
  when (it.key) {
    key -> {
      if (it.type == KeyEventType.KeyDown) runCatching { target.requestFocus() }
      true
    }
    Key.DirectionLeft, Key.DirectionRight -> true
    else -> false
  }
}

// ---- Speed and sleep timer ----

@Composable
internal fun SpeedSheet(speed: Float, onChoose: (Float) -> Unit, modifier: Modifier = Modifier) {
  val focus = remember { FocusRequester() }
  FocusOnOpen(focus)
  SheetSurface(modifier.width(240.dp)) {
    SectionLabel("Speed")
    PlayerSpeeds.forEach { value ->
      SheetOption(
        speedLabel(value), null, value == speed, { onChoose(value) },
        Modifier.testTag("speed:$value").then(if (value == speed) Modifier.focusRequester(focus) else Modifier),
      )
    }
  }
}

/** The choices that the sleep timer menu lists, in order; null is "Off". */
internal val SleepChoices: List<SleepOption?> = listOf(
  null, SleepOption.END_OF_ITEM, SleepOption.MINUTES_15, SleepOption.MINUTES_30, SleepOption.MINUTES_60,
)

/** The option that is set now, or null when the timer is off. */
internal fun SleepTimerState.option(): SleepOption? = when (this) {
  is SleepTimerState.Running -> option
  is SleepTimerState.EndOfItem -> SleepOption.END_OF_ITEM
  else -> null
}

/** "Stops at 20:48" for [option]; null for Off. */
internal fun stopsAt(option: SleepOption, nowMs: Long, positionMs: Long, durationMs: Long, speed: Float, hours24: Boolean = true): String? {
  val ms = option.minutes?.let { nowMs + it * 60_000L } ?: run {
    if (durationMs <= 0 || speed <= 0f) return null
    nowMs + ((durationMs - positionMs).coerceAtLeast(0) / speed).toLong()
  }
  return "Stops at ${PlayerTime.clock(ms, hours24 = hours24)}"
}

/**
 * The sleep timer menu. It opens on the timer that runs, else on [last], else on 30 minutes. OK sets
 * the choice and [onChoose] closes the menu.
 */
@Composable
internal fun SleepSheet(
  state: SleepTimerState,
  last: SleepOption?,
  episode: Boolean,
  nowMs: Long,
  positionMs: Long,
  durationMs: Long,
  speed: Float,
  onChoose: (SleepOption?) -> Unit,
  modifier: Modifier = Modifier,
) {
  val hours24 = hours24()
  val current = state.option()
  val wanted = current ?: last ?: SleepOption.MINUTES_30
  val start = if (wanted in SleepChoices) wanted else SleepOption.MINUTES_30
  val focus = remember { FocusRequester() }
  FocusOnOpen(focus)
  SheetSurface(modifier.width(330.dp)) {
    SectionLabel("Sleep timer")
    SleepChoices.forEach { option ->
      val name = when (option) {
        null -> "Off"
        SleepOption.END_OF_ITEM -> if (episode) "End of this episode" else "End of this film"
        else -> option.label
      }
      SheetOption(
        name, option?.let { stopsAt(it, nowMs, positionMs, durationMs, speed, hours24) }, option == current,
        { onChoose(option) },
        Modifier.testTag("sleep:${option?.name ?: "OFF"}").then(if (option == start) Modifier.focusRequester(focus) else Modifier),
      )
    }
  }
}

/** "Sleep timer 28 min" while a timer counts down; null otherwise. */
internal fun sleepValue(state: SleepTimerState): String? = when (state) {
  is SleepTimerState.Running -> "${(state.remainingMs + 59_999) / 60_000} min"
  is SleepTimerState.EndOfItem -> "End"
  else -> null
}

// ---- Picture ----

@Composable
internal fun PictureSheet(picture: PictureMode, onPicture: (PictureMode) -> Unit, modifier: Modifier = Modifier) {
  val focus = remember { FocusRequester() }
  FocusOnOpen(focus)
  SheetSurface(modifier.width(330.dp)) {
    SectionLabel("Picture")
    PictureMode.entries.forEach { mode ->
      SheetOption(
        mode.label, mode.detail, mode == picture, { onPicture(mode) },
        Modifier.testTag("picture:${mode.name}").then(if (mode == picture) Modifier.focusRequester(focus) else Modifier),
      )
    }
  }
}

// ---- More ----

/** Everything that has no button of its own. */
@Composable
internal fun MoreSheet(
  speed: String, sleep: String?, sync: String, chapters: Boolean, onOpen: (Sheet) -> Unit, onPlayInVlc: (() -> Unit)?, modifier: Modifier = Modifier,
) {
  val focus = remember { FocusRequester() }
  FocusOnOpen(focus)
  @Composable fun entry(sheet: Sheet, title: String, detail: String? = null) =
    SheetOption(title, detail, false, { onOpen(sheet) }, Modifier.testTag("more:${sheet.name}").then(if (sheet == Sheet.SPEED) Modifier.focusRequester(focus) else Modifier))
  SheetSurface(modifier.width(330.dp)) {
    SectionLabel("More")
    Column(Modifier.heightIn(max = 350.dp).verticalScroll(rememberScrollState())) {
      entry(Sheet.SPEED, "Speed", speed)
      entry(Sheet.JUMP, "Jump to time")
      if (chapters) entry(Sheet.CHAPTERS, "Chapters")
      entry(Sheet.SLEEP, "Sleep timer", sleep ?: "Off")
      entry(Sheet.SYNC, "Subtitle delay and style", sync)
      entry(Sheet.SKIP, "Intro and credits", "Mark them, so that Myra can skip them")
      entry(Sheet.INFO, "File info")
      if (onPlayInVlc != null) SheetOption("Open in VLC", null, false, onPlayInVlc, Modifier.testTag("more:VLC"))
    }
  }
}

/** Hours, minutes and seconds, each changed with Left and Right. OK on any of them goes there. */
@Composable
internal fun JumpSheet(positionMs: Long, durationMs: Long, onSeek: (Long) -> Unit, modifier: Modifier = Modifier) {
  val focus = remember { FocusRequester() }
  FocusOnOpen(focus)
  // Where the film was when the menu opened: the film goes on meanwhile.
  var target by remember { mutableLongStateOf(positionMs / 1000) }
  val end = if (durationMs > 0) durationMs / 1000 else Long.MAX_VALUE
  fun move(seconds: Long) { target = (target + seconds).coerceIn(0, end) }
  val go = { onSeek(target * 1000) }
  SheetSurface(modifier.width(300.dp)) {
    SectionLabel("Jump to ${PlayerTime.duration(target * 1000)}")
    ValueRow("Hours", "${target / 3600}", { move(it * 3600L) }, Modifier.testTag("jump:hours"), onClick = go)
    ValueRow("Minutes", "${target / 60 % 60}", { move(it * 60L) }, Modifier.focusRequester(focus).testTag("jump:minutes"), onClick = go)
    ValueRow("Seconds", "${target % 60}", { move(it * 5L) }, Modifier.testTag("jump:seconds"), onClick = go)
    Text("Left and Right change it. OK goes there.", Modifier.padding(start = 10.dp, top = 8.dp), color = Tokens.text2, fontSize = 12.sp)
  }
}

@Composable
internal fun ChapterSheet(positionMs: Long, chapters: List<Long>, onSeek: (Long) -> Unit, modifier: Modifier = Modifier) {
  val focus = remember { FocusRequester() }
  FocusOnOpen(focus)
  val current = remember { chapters.indexOfLast { it <= positionMs }.coerceAtLeast(0) }
  SheetSurface(modifier.width(300.dp)) {
    SectionLabel("Chapters")
    Column(Modifier.heightIn(max = 330.dp).verticalScroll(rememberScrollState())) {
      chapters.forEachIndexed { index, mark ->
        SheetOption(
          "Chapter ${index + 1}", PlayerTime.duration(mark), index == current, { onSeek(mark) },
          Modifier.testTag("chapter:$index").then(if (index == current) Modifier.focusRequester(focus) else Modifier),
        )
      }
    }
  }
}

/**
 * Where the intro and the credits are. "Here" is the place the film is at, so the viewer seeks to it first.
 * "Intro starts here" closes the menu for the seek to the end; an intro needs both ends before it is saved.
 */
@Composable
internal fun SkipSheet(
  introRange: LongRange?,
  creditsStartMs: Long?,
  positionMs: Long,
  episode: Boolean,
  onMarkers: (introRange: LongRange?, creditsStartMs: Long?, wholeSeries: Boolean) -> Unit,
  state: OverlayState,
  modifier: Modifier = Modifier,
) {
  val skipStart = remember { FocusRequester() }
  val introEnd = remember { FocusRequester() }
  val wholeSeries = state.wholeSeries
  val start = state.introDraft ?: introRange?.first
  // Back from seeking to the end of the intro, that is the next thing to press.
  FocusOnOpen(if (state.introDraft != null) introEnd else skipStart)
  SheetSurface(modifier.width(360.dp)) {
    SectionLabel("Intro and credits")
    SheetOption(
      "Intro starts here", start?.let { "Now at ${PlayerTime.duration(it)}" } ?: "Not set", false,
      {
        val end = introRange?.last
        if (end != null && end > positionMs) {
          state.introDraft = null
          onMarkers(positionMs..end, creditsStartMs, wholeSeries)
        } else {
          state.introDraft = positionMs
          state.closeSheet()
        }
      },
      Modifier.testTag("skip:start").focusRequester(skipStart),
    )
    SheetOption(
      "Intro ends here",
      when {
        state.introDraft != null && positionMs <= state.introDraft!! -> "Seek to the end of the intro first"
        state.introDraft != null -> "Press OK at the end of the intro"
        introRange != null -> "Now at ${PlayerTime.duration(introRange.last)}"
        else -> "Not set"
      },
      false,
      {
        val from = start ?: 0
        if (positionMs > from) {
          state.introDraft = null
          onMarkers(from..positionMs, creditsStartMs, wholeSeries)
        }
      },
      Modifier.testTag("skip:end").focusRequester(introEnd),
    )
    SheetOption(
      "Credits start here", creditsStartMs?.let { "Now at ${PlayerTime.duration(it)}" } ?: "Not set", false,
      { onMarkers(introRange, positionMs, wholeSeries) }, Modifier.testTag("skip:credits"),
    )
    if (episode) SheetOption(
      "For every episode", "Of this series", false,
      {
        state.wholeSeries = !wholeSeries
        if (state.wholeSeries && (introRange != null || creditsStartMs != null)) onMarkers(introRange, creditsStartMs, true)
      },
      Modifier.testTag("skip:series"),
    ) { ink -> Switch(wholeSeries, ink) }
    if (introRange != null || creditsStartMs != null) SheetOption(
      "Clear these times", null, false,
      {
        state.introDraft = null
        runCatching { skipStart.requestFocus() }
        onMarkers(null, null, wholeSeries)
      },
      Modifier.testTag("skip:clear"),
    )
  }
}

// ---- Sync and style ----

@Composable
private fun ValueRow(
  label: String,
  value: String,
  onStep: (Int) -> Unit,
  modifier: Modifier = Modifier,
  onClick: () -> Unit = {},
) {
  PlayerAction(
    onClick,
    modifier.fillMaxWidth().height(42.dp).onPreviewKeyEvent {
      val delta = when (it.key) {
        Key.DirectionLeft -> -1
        Key.DirectionRight -> 1
        else -> return@onPreviewKeyEvent false
      }
      if (it.type == KeyEventType.KeyDown) onStep(delta)
      true
    },
  ) { ink ->
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
      Text(label, Modifier.weight(1f), color = ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
      Text("‹  $value  ›", color = ink, fontSize = 14.sp, maxLines = 1)
    }
  }
}

/** Subtitle delay and the look of the text, changed with Left and Right while the film plays. */
@Composable
internal fun SyncStyleSheet(
  delayMs: Long,
  style: SubtitleStyle,
  onDelay: (Long) -> Unit,
  onStyle: (SubtitleStyle) -> Unit,
  modifier: Modifier = Modifier,
) {
  val first = remember { FocusRequester() }
  FocusOnOpen(first)
  SheetSurface(modifier.width(360.dp)) {
    SectionLabel("Sync and style")
    ValueRow(
      "Delay", String.format(Locale.ROOT, "%+.1f s", delayMs / 1000f), { onDelay(delayMs + it * 100) },
      Modifier.focusRequester(first), onClick = { onDelay(0) },
    )
    StyleField.entries.forEach { field ->
      ValueRow(field.label, field.valueOf(style), { onStyle(field.step(style, it)) })
    }
  }
}

internal fun syncSummary(delayMs: Long, style: SubtitleStyle): String =
  "Delay ${String.format(Locale.ROOT, "%.1f", delayMs / 1000f)} s · ${SubtitleStyleOptions.summary(style)}"
