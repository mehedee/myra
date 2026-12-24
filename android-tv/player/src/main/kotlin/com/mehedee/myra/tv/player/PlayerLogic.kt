package com.mehedee.myra.tv.player

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Pure playback rules. No Android imports, so they run in JVM tests. */
object PlayerTime {
  /** "4:05" or "1:02:03". */
  fun duration(ms: Long): String {
    val total = ms.coerceAtLeast(0) / 1_000
    val hours = total / 3_600
    val minutes = total / 60 % 60
    val seconds = total % 60
    return if (hours > 0) String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds)
    else String.format(Locale.ROOT, "%d:%02d", minutes, seconds)
  }

  /** Empty when the duration is unknown. */
  fun remaining(positionMs: Long, durationMs: Long): String =
    if (durationMs <= 0) "" else "${duration(durationMs - positionMs)} left"

  /** "Ends at 22:41", allowing for playback speed. Empty when the duration is unknown. */
  fun endsAt(
    nowMs: Long,
    positionMs: Long,
    durationMs: Long,
    speed: Float = 1f,
    zone: TimeZone = TimeZone.getDefault(),
    hours24: Boolean = true,
  ): String {
    if (durationMs <= 0 || speed <= 0f) return ""
    val left = ((durationMs - positionMs).coerceAtLeast(0) / speed).toLong()
    return "Ends at ${clock(nowMs + left, zone, hours24)}"
  }

  /** "20:40", or "8:40 PM" where the TV is not set to 24 hours: the wall clock time at [ms]. */
  fun clock(ms: Long, zone: TimeZone = TimeZone.getDefault(), hours24: Boolean = true): String =
    SimpleDateFormat(if (hours24) "HH:mm" else "h:mm a", Locale.ENGLISH).apply { timeZone = zone }.format(Date(ms))

  /** "+4:28" or "−1:05": how far a seek from [fromMs] to [toMs] jumps. */
  fun jump(fromMs: Long, toMs: Long): String {
    val delta = toMs - fromMs
    return (if (delta < 0) "\u2212" else "+") + duration(kotlin.math.abs(delta))
  }

  /** The 1-based chapter that [positionMs] is in. [marks] are the start times of chapters 2 and later. */
  fun chapterAt(positionMs: Long, marks: List<Long>): Int = 1 + marks.count { it in 1..positionMs }

  /** The same rule as Myra for macOS (SeriesOutline.isFinished): within 10 s of the end. */
  fun isCompleted(positionMs: Long, durationMs: Long): Boolean =
    durationMs > 0 && positionMs >= durationMs - 10_000

  /**
   * Whether to mark an item watched when the player leaves it. Going to the next item does not
   * count by itself. [countdownFinished] means the Up Next countdown ran out in its window.
   */
  fun marksCompleted(positionMs: Long, durationMs: Long, ended: Boolean, countdownFinished: Boolean): Boolean =
    ended || countdownFinished || isCompleted(positionMs, durationMs)
}

internal object UpNext {
  const val WINDOW_MS = 30_000L
  const val COUNTDOWN_MS = 10_000L

  /**
   * From [creditsStartMs] when it is set and inside the item. Otherwise the last 30 s, or the
   * last 10% of an item shorter than 5 minutes.
   */
  fun inWindow(positionMs: Long, durationMs: Long, creditsStartMs: Long? = null): Boolean {
    val credits = creditsStartMs?.takeIf { it > 0 && (durationMs <= 0 || it < durationMs) }
    if (credits != null) return positionMs >= credits
    return durationMs > 0 && positionMs >= durationMs - minOf(WINDOW_MS, durationMs / 10)
  }

  /** Whole seconds to show, from the playing time already spent on the card. */
  fun secondsLeft(elapsedMs: Long): Int = ((COUNTDOWN_MS - elapsedMs).coerceAtLeast(0) + 999).toInt() / 1000
}

internal object Seek {
  const val STEP_MS = 10_000L
  private const val RESYNC_NUDGE_MS = 50L

  /**
   * A position next to [positionMs]. ExoPlayer ignores a seek to the current millisecond, so a
   * seek that only resets the renderers must move a little. Forward stays inside the buffer.
   */
  fun resyncTarget(positionMs: Long, durationMs: Long): Long =
    if (durationMs > 0 && positionMs + RESYNC_NUDGE_MS >= durationMs) {
      (positionMs - RESYNC_NUDGE_MS).coerceAtLeast(0)
    } else {
      positionMs + RESYNC_NUDGE_MS
    }

  /** [repeat] is the key repeat count: 0 for a press, then it grows while the key is held. */
  fun stepMs(repeat: Int): Long = when {
    repeat <= 0 -> STEP_MS
    repeat < 10 -> 3_000L
    repeat < 30 -> 10_000L
    else -> 30_000L
  }

  fun target(fromMs: Long, direction: Int, repeat: Int, durationMs: Long): Long {
    val next = (fromMs + direction * stepMs(repeat)).coerceAtLeast(0)
    return if (durationMs > 0) next.coerceAtMost(durationMs) else next
  }
}

internal object Buffers {
  private const val MB = 1024 * 1024

  /** The most that the player reads ahead, in seconds. The Info panel shows the buffer against it. */
  const val MAX_AHEAD_SECONDS = 30

  /** A quarter of the app heap, between 24 MB and 64 MB. */
  fun targetBytes(heapClassMb: Int): Int = (heapClassMb / 4).coerceIn(24, 64) * MB
}

/** What to do when a film should start part way in. */
enum class ResumeAction { NONE, HAND_OFF_TO_VLC, PLAY_FROM_START }

object ResumeGuard {
  /** A start under this is not worth a hand-off: playing from the start loses little. */
  const val MIN_RESUME_MS = 5_000L

  /** The most that the first position may sit below the start before the seek counts as missed. */
  const val MISSED_BY_MAX_MS = 30_000L

  /** The least tolerance: a seek that lands a few seconds early is not a miss. */
  const val MISSED_BY_MIN_MS = 5_000L

  /**
   * How far below [startMs] the first position may be: 10% of the start, between 5 s and 30 s. A
   * 20 s start that lands at 0 is a miss; a 3 hour film may land 30 s early.
   */
  fun tolerance(startMs: Long): Long = (startMs / 10).coerceIn(MISSED_BY_MIN_MS, MISSED_BY_MAX_MS)

  /**
   * Decides after the first ready state. Media3 1.5.1 marks some large MKV files unseekable when it
   * cannot use their Cues (androidx/media#2780, #3377), and then ignores the start position.
   */
  fun check(
    startMs: Long,
    seekable: Boolean,
    positionMs: Long,
    vlcInstalled: Boolean,
    autoSwitchToVlc: Boolean,
  ): ResumeAction {
    if (startMs <= MIN_RESUME_MS) return ResumeAction.NONE
    val missed = !seekable || positionMs < startMs - tolerance(startMs)
    if (!missed) return ResumeAction.NONE
    return if (vlcInstalled && autoSwitchToVlc) ResumeAction.HAND_OFF_TO_VLC else ResumeAction.PLAY_FROM_START
  }

  const val CANNOT_RESUME = "This file can't jump to where you left off"
}

/** Keeps a failed or empty result from replacing the progress already saved. */
object SavedProgress {
  /**
   * [savedMs] is the saved position, or null when there is none. A result at or above it is always
   * kept, and so is one that completed the title. A lower one is kept only when playback really
   * advanced and the duration is known.
   */
  fun shouldSave(savedMs: Long?, result: PlaybackResult): Boolean {
    if (result.completed) return true
    if (savedMs == null || result.positionMs >= savedMs) return true
    return result.advanced && result.durationMs > 0
  }
}

/** What to report when the player closes after a failed resume. Keeps the saved start from dropping. */
object ResumeOutcome {
  /**
   * [failedStartMs] is the start that the file ignored, or null when the resume worked. The result
   * never goes below it, except when the title was completed or [userSeeked] (the user moved on
   * purpose). It counts as advanced only when playback went past the start.
   */
  fun result(
    url: String,
    failedStartMs: Long?,
    userSeeked: Boolean,
    positionMs: Long,
    durationMs: Long,
    completed: Boolean,
    playedNext: Boolean,
    progressed: Boolean,
  ): PlaybackResult {
    if (failedStartMs == null || userSeeked || completed) {
      return PlaybackResult(url, positionMs, durationMs, completed, playedNext, advanced = progressed)
    }
    val position = maxOf(failedStartMs, positionMs)
    return PlaybackResult(url, position, durationMs, false, playedNext, advanced = progressed && positionMs > failedStartMs)
  }
}
