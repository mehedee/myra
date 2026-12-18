package com.mehedee.myra.tv.player.viewing

import com.mehedee.myra.tv.player.subtitles.SubtitleStyle
import com.mehedee.myra.tv.player.tracks.TrackChoices
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * What one run of the player keeps across the episodes it plays: the sleep timer, the "Still
 * watching?" prompt, the remembered track choices and the subtitle style. The caller creates it
 * with the session and passes it to PlayerScreen. The overlays read these members.
 */
class ViewingSession(
  clock: () -> Long = System::currentTimeMillis,
  initialStyle: SubtitleStyle = SubtitleStyle.DEFAULT,
  val trackChoices: TrackChoices = TrackChoices(),
  /** Saves a style change from the player. */
  private val saveStyle: (SubtitleStyle) -> Unit = {},
) {
  val sleepTimer = SleepTimer(clock)
  val stillWatching = StillWatching(clock)

  private val style = MutableStateFlow(initialStyle)
  val subtitleStyle: StateFlow<SubtitleStyle> = style.asStateFlow()

  /** Applies and saves a new style at once. */
  fun updateSubtitleStyle(next: SubtitleStyle) {
    if (style.value == next) return
    style.value = next
    saveStyle(next)
  }

  /** Follows the saved setting without saving it again, for example when Settings changed it. */
  fun followSubtitleStyle(next: SubtitleStyle) {
    style.value = next
  }
}
