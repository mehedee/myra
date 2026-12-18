package com.mehedee.myra.tv.player.vlc

import com.mehedee.myra.tv.player.PlaybackResult
import com.mehedee.myra.tv.player.PlayerTime

/**
 * What VLC sent back. Null means the extra was missing. [success] is RESULT_OK. [resultCode] is the
 * raw code: VideoPlayerActivity uses RESULT_FIRST_USER + 1 for a failed connection, + 2 for a
 * playback error and + 3 for a lost video track, and RESULT_CANCELED when the user backs out of VLC's
 * start screen.
 */
data class VlcReturn(
  val positionMs: Long?,
  val durationMs: Long?,
  val success: Boolean = true,
  val resultCode: Int = if (success) -1 else 0,
)

object VlcResults {
  /**
   * Only RESULT_OK with a duration and a position above 0 is real playback. VLC fills both from its
   * service, so a 0 means the service had loaded nothing (for example a film that VLC could not seek
   * in); that and every failure code keep the start position and never lower saved progress.
   * Verify on device: the values VLC returns after it plays to the end.
   */
  fun toResult(
    url: String,
    startPositionMs: Long,
    durationHintMs: Long?,
    returned: VlcReturn,
  ): PlaybackResult {
    val start = startPositionMs.coerceAtLeast(0)
    val reportedDuration = returned.durationMs?.takeIf { it > 0 }
    val duration = reportedDuration ?: durationHintMs?.coerceAtLeast(0) ?: 0
    val played = returned.success && reportedDuration != null && (returned.positionMs ?: 0) > 0
    val reported = if (played) returned.positionMs!! else start
    val position = if (duration > 0) reported.coerceAtMost(duration) else reported
    return PlaybackResult(url, position, duration, played && PlayerTime.isCompleted(position, duration), advanced = played)
  }
}
