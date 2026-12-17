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
  ): String {
    if (durationMs <= 0 || speed <= 0f) return ""
    val left = ((durationMs - positionMs).coerceAtLeast(0) / speed).toLong()
    val format = SimpleDateFormat("HH:mm", Locale.ROOT).apply { timeZone = zone }
    return "Ends at ${format.format(Date(nowMs + left))}"
  }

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

  /** A quarter of the app heap, between 24 MB and 64 MB. */
  fun targetBytes(heapClassMb: Int): Int = (heapClassMb / 4).coerceIn(24, 64) * MB
}
