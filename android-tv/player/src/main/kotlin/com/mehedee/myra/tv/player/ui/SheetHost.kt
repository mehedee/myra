package com.mehedee.myra.tv.player.ui

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.mehedee.myra.tv.player.PlaybackRequest
import com.mehedee.myra.tv.player.VersionOption
import com.mehedee.myra.tv.player.subtitles.SubtitleStyle
import com.mehedee.myra.tv.player.tracks.PlayerTrack
import com.mehedee.myra.tv.player.tracks.PreferredLanguages
import com.mehedee.myra.tv.player.tracks.RememberedChoices
import com.mehedee.myra.tv.player.tracks.TrackKind
import com.mehedee.myra.tv.player.tracks.TrackList
import com.mehedee.myra.tv.player.viewing.SleepOption
import com.mehedee.myra.tv.player.viewing.SleepTimerState

/**
 * What the Info button's panel needs to show and to act on. The Info panel gets this and calls
 * [close] to return to the buttons.
 */
class InfoContext(
  val request: PlaybackRequest,
  val positionMs: Long,
  val onSwitchVersion: (VersionOption) -> Unit,
  val onPlayInVlc: () -> Unit,
  val close: () -> Unit,
)

/** Everything a sheet reads and calls. Plain values, so tests can drive the sheets with no player. */
internal class SheetActions(
  val onSelect: (PlayerTrack) -> Unit,
  val onSubtitlesOff: () -> Unit,
  val onLanguages: (PreferredLanguages) -> Unit,
  val onDelay: (Long) -> Unit,
  val onStyle: (SubtitleStyle) -> Unit,
  val onSpeed: (Float) -> Unit,
  val onSleep: (SleepOption?) -> Unit,
)

/** The sheet that [state] has open, above its button. */
@Composable
internal fun SheetHost(
  state: OverlayState,
  request: PlaybackRequest,
  tracks: TrackList,
  remembered: RememberedChoices,
  languages: PreferredLanguages,
  delayMs: Long,
  style: SubtitleStyle,
  speed: Float,
  sleep: SleepTimerState,
  lastSleep: SleepOption?,
  positionMs: Long,
  durationMs: Long,
  nowMs: Long,
  actions: SheetActions,
  info: @Composable (InfoContext) -> Unit,
  infoContext: InfoContext,
) {
  val open = state.sheet ?: return
  val density = LocalDensity.current
  BoxWithConstraints(Modifier.fillMaxSize()) {
    fun start(button: QuickButton, width: Dp): Dp {
      val left = with(density) { (state.buttonLeft[button] ?: 0f).toDp() }
      return left.coerceAtMost(maxWidth - width - 50.dp).coerceAtLeast(50.dp)
    }
    val episode = request.isEpisode()
    val at = Modifier.align(Alignment.BottomStart)
    when (open) {
      Sheet.AUDIO, Sheet.SUBTITLES -> TrackSheet(
        tracks = tracks, remembered = remembered, languages = languages, title = request.title, episode = episode,
        startOn = if (open == Sheet.AUDIO) TrackKind.AUDIO else TrackKind.SUBTITLE,
        syncSummary = syncSummary(delayMs, style),
        onSelect = actions.onSelect, onSubtitlesOff = actions.onSubtitlesOff,
        onLanguagesChange = actions.onLanguages, onSyncAndStyle = { state.open(Sheet.SYNC) },
        modifier = at.padding(start = 50.dp, bottom = 93.dp),
      )
      Sheet.SYNC -> SyncStyleSheet(
        delayMs, style, actions.onDelay, actions.onStyle,
        at.padding(start = start(QuickButton.SUBTITLES, 360.dp), bottom = 93.dp),
      )
      Sheet.SPEED -> SpeedSheet(speed, { actions.onSpeed(it); state.closeSheet() }, at.padding(start = start(QuickButton.SPEED, 240.dp), bottom = 93.dp))
      Sheet.SLEEP -> SleepSheet(
        sleep, lastSleep, episode, nowMs, positionMs, durationMs, speed,
        { actions.onSleep(it); state.closeSheet() },
        at.padding(start = start(QuickButton.SLEEP, 330.dp), bottom = 93.dp),
      )
      Sheet.INFO -> Box(at.padding(start = start(QuickButton.INFO, 420.dp), bottom = 93.dp)) { info(infoContext) }
    }
  }
}

/**
 * Stands in for the Info panel until it is built. It keeps what the old options panel offered for
 * a release (the version list and VLC), so no feature is lost.
 */
@Composable
internal fun DefaultInfoSheet(context: InfoContext, modifier: Modifier = Modifier) {
  val focus = remember { FocusRequester() }
  FocusOnOpen(focus)
  SheetSurface(modifier.width(420.dp)) {
    SectionLabel("INFO")
    val versions = context.request.versions
    if (versions.size > 1) {
      versions.forEachIndexed { index, version ->
        val current = version.url == context.request.url
        SheetOption(
          version.label, null, current, { context.onSwitchVersion(version) },
          if (index == versions.indexOfFirst { it.url == context.request.url }.coerceAtLeast(0)) Modifier.focusRequester(focus) else Modifier,
        )
      }
    }
    SheetOption(
      "Play in VLC", null, false, context.onPlayInVlc,
      if (versions.size <= 1) Modifier.focusRequester(focus) else Modifier,
    )
  }
}
