package com.mehedee.myra.tv.core.recommend

import com.mehedee.myra.tv.core.EntertainmentPersonalData
import com.mehedee.myra.tv.core.home.TitleRecord
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

/** What fits into the evening: titles laid end to end on a four-hour line, starting now. */
data class TonightPlan(
  val now: Long,
  val blocks: List<Block>,
  /** Minutes available: the chosen finish time, or the whole line. */
  val limit: Int,
  val hasLimit: Boolean,
  /** The shortest candidate that does not fit, named when nothing can be planned. */
  val blocked: Block?,
  /** Candidates left out because their running time is not known. */
  val unknownRuntime: Int,
) {
  data class Block(
    val titleId: String,
    val minutes: Int,
    /** Minutes from now when the block starts. */
    val start: Int,
    val isResume: Boolean,
    val reasons: List<String>,
  ) {
    val end: Int get() = start + minutes
  }

  val endMinute: Int get() = blocks.lastOrNull()?.end ?: 0
  val ends: Long get() = dateAt(endMinute)
  fun dateAt(minute: Int): Long = now + minute * 60_000L
}

/** The ranking behind the Tonight line and the Recommended row. */
data class TonightRanking(
  val tonight: List<MyraRecommendation>,
  val recommended: List<MyraRecommendation>,
  /** Unwatched titles without a known running time. */
  val unknownRuntime: Int,
)

object TonightPlanner {
  const val LINE_MINUTES = 240
  const val STEP = 15
  const val MAXIMUM_BLOCKS = 4
  private const val RANKED = 24
  /** Days from 0001-01-01 to 1970-01-01, plus one: Swift's day ordinal in the era. */
  private const val ERA_OFFSET = 719_163L

  fun plan(resume: TitleRecord?, ranked: List<MyraRecommendation>, now: Long, finishBy: Long?): TonightPlan {
    val limit =
      if (finishBy == null) LINE_MINUTES else ((finishBy - now) / 60_000).coerceIn(0L, LINE_MINUTES.toLong()).toInt()
    val candidates = ArrayList<Pair<TitleRecord, List<String>>>()
    if (resume != null) candidates.add(resume to listOf("Continue where you left off"))
    for (item in ranked) if (item.id != resume?.id) candidates.add(item.record to item.reasons)
    val blocks = ArrayList<TonightPlan.Block>()
    var cursor = 0
    var unknown = 0
    var shortest: TonightPlan.Block? = null
    for ((record, reasons) in candidates) {
      // A corrupt duration must neither fit the budget nor wrap the cursor round.
      val minutes = record.minutesNeeded?.takeIf { it > 0 }?.coerceAtMost(TitleRecord.MAXIMUM_MINUTES)
      if (minutes == null) {
        unknown++
        continue
      }
      if (blocks.size < MAXIMUM_BLOCKS && minutes <= limit - cursor) {
        blocks.add(TonightPlan.Block(record.id, minutes, cursor, record.isResumable, reasons))
        cursor += minutes
      } else if (shortest == null || minutes < shortest.minutes) {
        shortest = TonightPlan.Block(record.id, minutes, 0, record.isResumable, emptyList())
      }
    }
    return TonightPlan(now, blocks, limit, finishBy != null, if (blocks.isEmpty()) shortest else null, unknown)
  }

  /**
   * Ranks what fits the line and, separately, the general recommendations. The seed changes daily,
   * so picks stay stable through an evening; [shuffle] changes it on demand.
   */
  fun rank(
    records: List<TitleRecord>,
    personal: EntertainmentPersonalData,
    now: Long,
    zone: ZoneId = ZoneId.systemDefault(),
    mood: MyraMood? = null,
    finishBy: Long? = null,
    shuffle: Long = 0,
    weekend: Set<DayOfWeek> = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY),
  ): TonightRanking {
    val day = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().toEpochDay() + ERA_OFFSET
    val context = MyraViewingContext.of(personal, now, zone, mood, day + shuffle, weekend)
    val limit = if (finishBy == null) LINE_MINUTES else ((finishBy - now) / 60_000).coerceIn(1L, LINE_MINUTES.toLong()).toInt()
    val moodLimit = mood?.maximumMinutes ?: LINE_MINUTES
    var fitting =
      MyraRecommender.recommend(records, personal, context.copy(availableMinutes = minOf(limit, moodLimit)), RANKED)
    if (fitting.isEmpty()) {
      // Nothing fits: rank for the whole line, so the line can name what would.
      fitting = MyraRecommender.recommend(records, personal, context.copy(availableMinutes = moodLimit), RANKED)
    }
    val unknown = records.count { it.id !in personal.watched && it.minutesNeeded == null }
    val general = MyraRecommender.recommend(records, personal, context.copy(mood = null, seed = day), RANKED)
    return TonightRanking(fitting, general, unknown)
  }

  private fun millis(time: ZonedDateTime) = time.toInstant().toEpochMilli()

  private fun hourOf(date: Long, zone: ZoneId): ZonedDateTime =
    Instant.ofEpochMilli(date).atZone(zone).truncatedTo(ChronoUnit.HOURS)

  /** The next quarter hour at or after [date], so finish times read as 23:15 and not 23:09. */
  fun quarter(date: Long, zone: ZoneId): Long {
    val minute = Instant.ofEpochMilli(date).atZone(zone).minute
    return millis(hourOf(date, zone)) + (minute + STEP - 1) / STEP * STEP * 60_000L
  }

  /** Every quarter hour from 30 minutes to four hours ahead. */
  fun finishTimes(now: Long, zone: ZoneId): List<Long> {
    val first = quarter(now + 30 * 60_000, zone)
    return (0 until 16).map { first + it * STEP * 60_000L }.filter { it - now <= LINE_MINUTES * 60_000L }
  }

  /** The next full or half hour after [date], where the line draws its first tick. */
  fun halfHour(date: Long, zone: ZoneId): Long {
    val minute = Instant.ofEpochMilli(date).atZone(zone).minute
    return millis(hourOf(date, zone)) + if (minute < 30) 1_800_000L else 3_600_000L
  }
}
