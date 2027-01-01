package com.mehedee.myra.tv.player.ui

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mehedee.myra.tv.player.PictureMode
import com.mehedee.myra.tv.player.PlaybackFacts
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
 * What the Info button's panel needs to show and to act on. The panel calls [close] to return to the
 * buttons. [facts] reads the live numbers when called; [versionsOpen] and [setVersionsOpen] keep the
 * choice of version in the overlay, so that Back closes it first.
 */
class InfoContext internal constructor(
  val request: PlaybackRequest,
  val positionMs: Long,
  val onSwitchVersion: (VersionOption) -> Unit,
  val onPlayInVlc: () -> Unit,
  val close: () -> Unit,
  internal val facts: () -> PlaybackFacts = { PlaybackFacts() },
  internal val vlcInstalled: Boolean = false,
  internal val onReconnect: () -> Unit = {},
  internal val versionsOpen: Boolean = false,
  internal val setVersionsOpen: (Boolean) -> Unit = {},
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
  val onSeek: (Long) -> Unit = {},
  val onPicture: (PictureMode) -> Unit = {},
  val onMarkers: (introRange: LongRange?, creditsStartMs: Long?, wholeSeries: Boolean) -> Unit = { _, _, _ -> },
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
  picture: PictureMode = PictureMode.FIT,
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
      Sheet.TRACKS -> TrackSheet(
        tracks = tracks, remembered = remembered, languages = languages, title = request.title, episode = episode,
        startOn = TrackKind.AUDIO,
        syncSummary = syncSummary(delayMs, style),
        onSelect = actions.onSelect, onSubtitlesOff = actions.onSubtitlesOff,
        onLanguagesChange = actions.onLanguages, onSyncAndStyle = { state.open(Sheet.SYNC) },
        modifier = at.padding(start = 50.dp, bottom = 93.dp),
      )
      Sheet.SYNC -> SyncStyleSheet(
        delayMs, style, actions.onDelay, actions.onStyle,
        at.padding(start = start(state.lastButton, 360.dp), bottom = 93.dp),
      )
      Sheet.SPEED -> SpeedSheet(speed, { actions.onSpeed(it); state.closeSheet() }, at.padding(start = start(QuickButton.MORE, 240.dp), bottom = 93.dp))
      Sheet.SLEEP -> SleepSheet(
        sleep, lastSleep, episode, nowMs, positionMs, durationMs, speed,
        { actions.onSleep(it); state.closeSheet() },
        at.padding(start = start(QuickButton.MORE, 330.dp), bottom = 93.dp),
      )
      Sheet.PICTURE -> PictureSheet(picture, actions.onPicture, at.padding(start = start(QuickButton.PICTURE, 330.dp), bottom = 93.dp))
      Sheet.MORE -> MoreSheet(
        speedLabel(speed), sleepValue(sleep), syncSummary(delayMs, style), request.chapterMarks.isNotEmpty(),
        { state.open(it) }, infoContext.onPlayInVlc.takeIf { infoContext.vlcInstalled },
        at.padding(start = start(QuickButton.MORE, 330.dp), bottom = 93.dp),
      )
      Sheet.JUMP -> JumpSheet(positionMs, durationMs, { actions.onSeek(it); state.closeSheet() }, at.padding(start = start(QuickButton.MORE, 300.dp), bottom = 93.dp))
      Sheet.CHAPTERS -> ChapterSheet(
        positionMs, request.chapterMarks, { actions.onSeek(it); state.closeSheet() }, at.padding(start = start(QuickButton.MORE, 300.dp), bottom = 93.dp),
      )
      Sheet.SKIP -> SkipSheet(
        request.introRange, request.creditsStartMs, positionMs, episode, actions.onMarkers, state,
        at.padding(start = start(QuickButton.MORE, 360.dp), bottom = 93.dp),
      )
      // The Info panel sits at the right, so the film stays in view; it places itself.
      Sheet.INFO -> Box(Modifier.fillMaxSize()) { info(infoContext) }
    }
  }
}
