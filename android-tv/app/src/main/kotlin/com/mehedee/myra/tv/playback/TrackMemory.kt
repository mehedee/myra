package com.mehedee.myra.tv.playback

import com.mehedee.myra.tv.data.SavedTrackChoice
import com.mehedee.myra.tv.player.tracks.RememberedChoices
import com.mehedee.myra.tv.player.tracks.RememberedTrack
import com.mehedee.myra.tv.player.tracks.TrackKind

/** Maps between the stored picks and the player's. Pure. */
internal object TrackMemory {
  fun recall(saved: List<SavedTrackChoice>): RememberedChoices = RememberedChoices(
    audio = saved.firstOrNull { !it.subtitle }?.toRemembered(),
    subtitle = saved.firstOrNull { it.subtitle }?.toRemembered(),
  )

  fun store(choice: RememberedTrack) = SavedTrackChoice(
    subtitle = choice.kind == TrackKind.SUBTITLE,
    off = choice.off,
    language = choice.language,
    label = choice.label,
    codec = choice.codec,
    channels = choice.channels,
    forced = choice.forced,
  )

  private fun SavedTrackChoice.toRemembered() = RememberedTrack(
    kind = if (subtitle) TrackKind.SUBTITLE else TrackKind.AUDIO,
    off = off,
    language = language,
    label = label,
    codec = codec,
    channels = channels,
    forced = forced,
  )
}
