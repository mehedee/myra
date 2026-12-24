package com.mehedee.myra.tv.ui.model

import androidx.compose.runtime.Immutable
import com.mehedee.myra.tv.core.recommend.TonightPlan
import com.mehedee.myra.tv.core.recommend.TonightPlanner
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/** What the viewer asked of the Tonight line. It lasts as long as the app runs. */
data class TonightChoice(
  /** A [Mood] id; null for any mood. */
  val mood: String? = null,
  /** Epoch milliseconds; null for any time. A time that has passed counts as none. */
  val finishBy: Long? = null,
  /** Another number gives another order. */
  val shuffle: Long = 0,
  /** Shows a plain list in place of the line. */
  val list: Boolean = false,
)

/** One title on the line. */
@Immutable
data class TonightBlock(val card: TitleCard, val start: Int, val minutes: Int, val resume: Boolean) {
  val end: Int get() = start + minutes
}

/** A time the evening may end at. */
@Immutable
data class FinishTime(val at: Long, val time: LocalTime)

/** The clock [minutes] after [now], also where the clocks change in between. */
fun timeAfter(now: Long, minutes: Int, zone: ZoneId): LocalTime =
  Instant.ofEpochMilli(now + minutes * 60_000L).atZone(zone).toLocalTime()

/** The evening from [start], in epoch milliseconds. Minutes count from there. */
@Immutable
data class TonightFeed(
  val start: Long,
  val zone: ZoneId,
  val blocks: List<TonightBlock>,
  val choice: TonightChoice,
  val finish: LocalTime?,
  /** Minutes until [finish], or the whole line. */
  val limit: Int,
  /** The shortest title that is too long, when nothing fits. */
  val blocked: TonightBlock?,
  val finishTimes: List<FinishTime>,
) {
  val now: LocalTime get() = time(0)
  fun time(minute: Int): LocalTime = timeAfter(start, minute, zone)
}

/** [choice]'s finish time, while it lies ahead. */
internal fun TonightChoice.finishAfter(now: Long): Long? = finishBy?.takeIf { it > now }

internal fun TonightPlan.feed(choice: TonightChoice, zone: ZoneId, cards: Map<String, TitleCard>): TonightFeed {
  fun time(at: Long) = timeAfter(at, 0, zone)
  fun block(block: TonightPlan.Block) = cards[block.titleId]?.let { card ->
    TonightBlock(card.copy(reason = block.reasons.firstOrNull() ?: card.reason), block.start, block.minutes, block.isResume)
  }
  return TonightFeed(
    now, zone, blocks.mapNotNull(::block), choice, choice.finishAfter(now)?.let(::time), limit, blocked?.let(::block),
    TonightPlanner.finishTimes(now, zone).map { FinishTime(it, time(it)) },
  )
}
