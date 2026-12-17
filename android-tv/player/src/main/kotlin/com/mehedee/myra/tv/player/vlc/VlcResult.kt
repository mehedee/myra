package com.mehedee.myra.tv.player.vlc

import com.mehedee.myra.tv.player.PlaybackResult
import com.mehedee.myra.tv.player.PlayerTime

/** What VLC sent back. Null means the extra was missing. */
internal data class VlcReturn(val positionMs: Long?, val durationMs: Long?)

internal object VlcResults {
  /**
   * Keeps the start position when VLC reports none, so a failed launch never clears saved progress.
   * Verify on device: the values VLC returns after it plays to the end.
   */
  fun toResult(
    url: String,
    startPositionMs: Long,
    durationHintMs: Long?,
    returned: VlcReturn,
  ): PlaybackResult {
    val duration = returned.durationMs?.takeIf { it > 0 } ?: durationHintMs?.coerceAtLeast(0) ?: 0
    val reported = returned.positionMs?.takeIf { it > 0 } ?: startPositionMs.coerceAtLeast(0)
    val position = if (duration > 0) reported.coerceAtMost(duration) else reported
    return PlaybackResult(url, position, duration, PlayerTime.isCompleted(position, duration))
  }
}
