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
  /** The sum of the playing intervals seen so far, up to [updatedAt]. Real viewing even after a rewind. */
  val playedMs: Long = 0,
) {
  /** The playing time up to [now]; a running position adds the time since its last update. */
  fun playedAt(now: Long): Long = playedMs + if (playing && now > updatedAt) ((now - updatedAt) * speed).toLong() else 0

  /** While VLC plays, the position moves on after the last update. */
  fun positionAt(now: Long): Long {
    val moved = if (playing && now > updatedAt) ((now - updatedAt) * speed).toLong() else 0
    val position = positionMs + moved
    return if (durationMs > 0) position.coerceAtMost(durationMs) else position
  }
}

/** Tells whether a session's media is the item Myra started. */
object VlcMatch {
  /**
   * Null when the session says nothing about its media: only the timing can tell then.
   * A reported URI decides alone: it must equal [url]. Without one the title decides. Episodes share
   * the series [title], so an item with a [subtitle] matches by "title · subtitle", or by its file name.
   */
  fun matches(title: String?, url: String, metaTitle: String?, metaUri: String?, subtitle: String? = null): Boolean? {
    val sessionTitle = metaTitle?.trim().orEmpty()
    val sessionUri = metaUri?.trim().orEmpty()
    if (sessionTitle.isEmpty() && sessionUri.isEmpty()) return null
    if (sessionUri.isNotEmpty()) return sameUri(sessionUri, url)
    val wanted = title?.trim().orEmpty()
    val episode = subtitle?.trim().orEmpty()
    if (sessionTitle.equals(lastSegment(url), ignoreCase = true)) return true
    if (wanted.isEmpty()) return false
    if (episode.isNotEmpty()) return sessionTitle.equals(display(wanted, episode), ignoreCase = true)
    return sessionTitle.equals(wanted, ignoreCase = true) || sessionTitle.contains(wanted, ignoreCase = true) ||
      wanted.contains(sessionTitle, ignoreCase = true)
  }

  /** The title that VLC is given and then reports: the episode is part of it. */
  fun display(title: String, subtitle: String?): String =
    listOfNotNull(title.takeIf { it.isNotBlank() }, subtitle?.takeIf { it.isNotBlank() }).joinToString(" · ")

  private fun sameUri(a: String, b: String) = a == b || decode(a.trimEnd('/')) == decode(b.trimEnd('/'))

  private fun decode(value: String) = runCatching { java.net.URLDecoder.decode(value.replace("+", "%2B"), "UTF-8") }.getOrDefault(value)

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
  /** The episode line, for an item whose [title] is shared with the other episodes of its series. */
  private val subtitle: String? = null,
) {
  private var candidate: VlcSnapshot? = from
  private var duration: Long = from?.durationMs ?: 0
  private var matched: Boolean? = null
  /** VLC moved on to another item after ours: nothing that follows is ours. */
  private var left = false

  /** Null when nothing usable arrived. A mismatch with the item, or no update after the launch, gives null. */
  fun snapshot(): VlcSnapshot? {
    val state = candidate ?: return null
    if (matched == false && !left) return null
    if (state.updatedAt < launchedAt) return null
    return if (duration > 0) state.copy(durationMs = duration) else state
  }

  /** [now] is the clock when VLC's media changed; without it a running position stays at its last update. */
  fun onMetadata(metaTitle: String?, metaUri: String?, durationMs: Long, now: Long = -1) {
    if (left) return
    val verdict = VlcMatch.matches(title, url, metaTitle, metaUri, subtitle)
    if (verdict == false && matched == true) {
      // Our item ended and VLC went on to another one: keep what ours reached, frozen.
      if (now >= 0) freezeAt(now) else onSessionLost()
      left = true
      return
    }
    matched = verdict
    if (durationMs > 0) duration = durationMs
  }

  /**
   * PLAYING and PAUSED set the position. STOPPED, NONE and ERROR change nothing, but they end a
   * running position at [now]: VLC resets the position to 0 on a stop, and that 0 is not progress.
   */
  fun onState(state: Int, positionMs: Long, speed: Float, updatedAt: Long, now: Long) {
    if (left) return
    val before = candidate
    when (state) {
      PlaybackState.STATE_PLAYING ->
        candidate = VlcSnapshot(
          positionMs, duration, playing = true, speed = if (speed > 0) speed else 1f, updatedAt = updatedAt,
          playedMs = played(before, positionMs, updatedAt),
        )
      PlaybackState.STATE_PAUSED, PlaybackState.STATE_BUFFERING ->
        if (positionMs >= 0) candidate = VlcSnapshot(
          positionMs, duration, playing = false, updatedAt = updatedAt, playedMs = played(before, positionMs, updatedAt),
        )
      PlaybackState.STATE_STOPPED, PlaybackState.STATE_NONE, PlaybackState.STATE_ERROR -> freezeAt(now)
      else -> Unit
    }
  }

  /** The session vanished at [now] without a last state: a playing position stops where it was then. */
  fun onSessionGone(now: Long) = freezeAt(now)

  /**
   * The session is gone and nobody saw when, for example after Myra's process died: nothing proves
   * that VLC played on after its last update, so the position stays there.
   */
  fun onSessionLost() {
    candidate?.let { if (it.playing) candidate = it.copy(playing = false) }
  }

  private fun freezeAt(now: Long) {
    candidate?.let {
      if (!it.playing) return
      val at = now.coerceAtLeast(it.updatedAt)
      candidate = it.copy(
        positionMs = it.positionAt(at), playing = false, updatedAt = at,
        playedMs = it.playedMs + ((at - it.updatedAt) * it.speed).toLong(),
      )
    }
  }

  /** The playing time that a new update adds: never more than the clock or the position moved. */
  private fun played(before: VlcSnapshot?, positionMs: Long, updatedAt: Long): Long {
    before ?: return 0
    if (!before.playing || updatedAt <= before.updatedAt) return before.playedMs
    val byClock = ((updatedAt - before.updatedAt) * before.speed).toLong()
    val byPosition = (positionMs - before.positionMs).coerceAtLeast(0)
    return before.playedMs + minOf(byClock, byPosition)
  }
}

object VlcResults {
  /** The share of the film after which it counts as watched. */
  const val COMPLETED_PERCENT = 95
  /** Less movement than this beyond the start is no progress. */
  const val MIN_ADVANCE_MS = 1_000L
  /** Playing this long counts as watching even when the final position lies below the start (a rewind). */
  const val MIN_REWATCH_MS = 60_000L

  /**
   * [snapshot] is VLC's last reported position, or null without notification access or when VLC
   * said nothing. Such a result keeps the start position and is not [PlaybackResult.advanced], so
   * the saved-progress rules never lower the saved position with it. A snapshot counts as real
   * playback only when it moved more than a second beyond the start, reached the end, or showed a minute
   * of continuous playing (a rewind and watch).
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
    val advanced = completed || position > start + MIN_ADVANCE_MS || snapshot.playedAt(now) >= MIN_REWATCH_MS
    return PlaybackResult(url, if (advanced) position else start, duration, completed, advanced = advanced)
  }
}
