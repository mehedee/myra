package com.mehedee.myra.tv.player.vlc

import android.media.session.PlaybackState
import com.mehedee.myra.tv.player.PlaybackResult
import com.mehedee.myra.tv.player.PlayerTime

/**
 * The last position that VLC's media session reported. Times are in [android.os.SystemClock.elapsedRealtime]
 * milliseconds, which stay valid when Android restarts Myra's process but not after a reboot.
 */
data class VlcSnapshot(
  val positionMs: Long,
  /** 0 when the session reported none. */
  val durationMs: Long,
  val playing: Boolean,
  val speed: Float = 1f,
  /** When [positionMs] was true (PlaybackState.getLastPositionUpdateTime). */
  val updatedAt: Long = 0,
) {
  /** While VLC plays, the position moves on after the last update. */
  fun positionAt(now: Long): Long {
    val moved = if (playing && now > updatedAt) ((now - updatedAt) * speed).toLong() else 0
    val position = positionMs + moved
    return if (durationMs > 0) position.coerceAtMost(durationMs) else position
  }
}

/** True when [title] or [uri] of a session's media says that it is the item Myra started. */
object VlcMatch {
  /** Null when the session says nothing about its media: only the timing can tell then. */
  fun matches(title: String?, url: String, metaTitle: String?, metaUri: String?): Boolean? {
    val sessionTitle = metaTitle?.trim().orEmpty()
    val sessionUri = metaUri?.trim().orEmpty()
    if (sessionTitle.isEmpty() && sessionUri.isEmpty()) return null
    if (sessionUri.isNotEmpty() && (sessionUri == url || lastSegment(sessionUri) == lastSegment(url))) return true
    val wanted = title?.trim().orEmpty()
    if (sessionTitle.isNotEmpty() && wanted.isNotEmpty() &&
      (sessionTitle.equals(wanted, ignoreCase = true) || sessionTitle.contains(wanted, ignoreCase = true) ||
        wanted.contains(sessionTitle, ignoreCase = true) || lastSegment(url).equals(sessionTitle, ignoreCase = true))
    ) return true
    return false
  }

  private fun lastSegment(value: String): String {
    val path = value.substringBefore('?').substringBefore('#').trimEnd('/')
    return runCatching { java.net.URLDecoder.decode(path.substringAfterLast('/'), "UTF-8") }.getOrDefault(path.substringAfterLast('/'))
  }
}

/**
 * Follows VLC's media session for one launched item. It needs no Android types besides the
 * PlaybackState constants, so the rules are unit tested.
 */
class VlcSessionRecorder(
  private val title: String?,
  private val url: String,
  /** SystemClock.elapsedRealtime when Myra started VLC. An older update belongs to some earlier playback. */
  private val launchedAt: Long,
  from: VlcSnapshot? = null,
) {
  private var candidate: VlcSnapshot? = from
  private var duration: Long = from?.durationMs ?: 0
  private var matched: Boolean? = null

  /** Null when nothing usable arrived. A mismatch with the item or an update before the launch gives null. */
  fun snapshot(): VlcSnapshot? {
    val state = candidate ?: return null
    if (matched == false) return null
    if (matched == null && state.updatedAt < launchedAt) return null
    return if (duration > 0) state.copy(durationMs = duration) else state
  }

  fun onMetadata(metaTitle: String?, metaUri: String?, durationMs: Long) {
    matched = VlcMatch.matches(title, url, metaTitle, metaUri)
    if (durationMs > 0) duration = durationMs
  }

  /**
   * PLAYING and PAUSED set the position. STOPPED, NONE and ERROR change nothing, but they end a
   * running position at [now]: VLC resets the position to 0 on a stop, and that 0 is not progress.
   */
  fun onState(state: Int, positionMs: Long, speed: Float, updatedAt: Long, now: Long) {
    when (state) {
      PlaybackState.STATE_PLAYING ->
        candidate = VlcSnapshot(positionMs, duration, playing = true, speed = if (speed > 0) speed else 1f, updatedAt = updatedAt)
      PlaybackState.STATE_PAUSED, PlaybackState.STATE_BUFFERING ->
        if (positionMs >= 0) candidate = VlcSnapshot(positionMs, duration, playing = false, updatedAt = updatedAt)
      PlaybackState.STATE_STOPPED, PlaybackState.STATE_NONE, PlaybackState.STATE_ERROR -> candidate?.let {
        if (it.playing) candidate = it.copy(positionMs = it.positionAt(now), playing = false, updatedAt = now)
      }
      else -> Unit
    }
  }
}

object VlcResults {
  /** The share of the film after which it counts as watched. */
  const val COMPLETED_PERCENT = 95
  /** Less movement than this beyond the start is no progress. */
  const val MIN_ADVANCE_MS = 1_000L

  /**
   * [snapshot] is VLC's last reported position, or null without notification access or when VLC
   * said nothing. Such a result keeps the start position and is not [PlaybackResult.advanced], so
   * the saved-progress rules never lower the saved position with it. A snapshot counts as real
   * playback only when it moved more than a second beyond the start, or reached the end.
   * [now] is SystemClock.elapsedRealtime.
   * Verify on device: the values VLC reports after it plays to the end.
   */
  fun toResult(
    url: String,
    startPositionMs: Long,
    durationHintMs: Long?,
    snapshot: VlcSnapshot?,
    now: Long,
  ): PlaybackResult {
    val start = startPositionMs.coerceAtLeast(0)
    val duration = snapshot?.durationMs?.takeIf { it > 0 } ?: durationHintMs?.coerceAtLeast(0) ?: 0
    if (snapshot == null) return PlaybackResult(url, start, duration, completed = false, advanced = false)
    val position = snapshot.positionAt(now).coerceAtLeast(0).let { if (duration > 0) it.coerceAtMost(duration) else it }
    val completed = duration > 0 && position > start &&
      (PlayerTime.isCompleted(position, duration) || position * 100 >= duration * COMPLETED_PERCENT)
    val advanced = completed || position > start + MIN_ADVANCE_MS
    return PlaybackResult(url, if (advanced) position else start, duration, completed, advanced = advanced)
  }
}
