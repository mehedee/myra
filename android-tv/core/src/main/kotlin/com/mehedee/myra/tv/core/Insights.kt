package com.mehedee.myra.tv.core

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlin.math.roundToInt

/** The period that the Insights page sums up. */
enum class InsightsPeriod(val title: String) {
  THIS_YEAR("This year"),
  LAST_YEAR("Last year"),
  ALL_TIME("All time");

  /** The calendar year of a year period; null for all time. */
  fun year(today: LocalDate): Int? = when (this) {
    THIS_YEAR -> today.year
    LAST_YEAR -> today.year - 1
    ALL_TIME -> null
  }
}

/** One playback fact: the last recorded play of a file, and how far it got. */
data class InsightsSample(
  val titleId: String,
  val titleName: String,
  val kind: Kind,
  /** TMDB genres in their order; empty when none are stored. */
  val genres: List<String>,
  /** Epoch milliseconds; null for a title marked watched without a playback record. */
  val playedAt: Long?,
  val seconds: Double,
)

data class InsightsTitle(val id: String, val name: String, val kind: Kind, val hours: Double)

/** [share] is this genre's part of the hours with a known genre, from 0 to 1. */
data class InsightsGenre(val name: String, val share: Double)

/** What the Insights page shows for one period; the port of the Mac's `InsightsSummary`. Nothing is fetched. */
data class InsightsSummary(
  val period: InsightsPeriod,
  /** "2026" for a year, else "All time". */
  val periodLabel: String,
  val hoursWatched: Double,
  /** Titles marked watched that were played inside the period. */
  val titlesFinished: Int,
  /** Days in a row with playback up to today or yesterday, whatever the period. */
  val currentStreakDays: Int,
  val topGenre: InsightsGenre?,
  /** At most five, most hours first. */
  val mostWatched: List<InsightsTitle>,
  /** Twelve months for a year, empty for all time. */
  val hoursByMonth: List<Double>,
  val hasHistory: Boolean,
) {
  companion object {
    private const val MOST_WATCHED = 5
    private const val HOUR = 3600.0

    fun make(samples: List<InsightsSample>, watched: Set<String>, period: InsightsPeriod, now: Long, zone: ZoneId): InsightsSummary {
      fun day(time: Long): LocalDate = Instant.ofEpochMilli(time).atZone(zone).toLocalDate()
      val today = day(now)
      val year = period.year(today)
      val inPeriod = if (year == null) samples else samples.filter { it.playedAt != null && day(it.playedAt).year == year }

      val played = inPeriod.filter { it.seconds > 0 }
      val mostWatched = played.groupBy { it.titleId }.map { (id, list) ->
        InsightsTitle(id, list.first().titleName, list.first().kind, list.sumOf { it.seconds / HOUR })
      }.sortedWith(
        compareByDescending<InsightsTitle> { it.hours }.thenBy { EntertainmentGrouping.sortKey(it.name) }.thenBy { it.id },
      ).take(MOST_WATCHED)

      // Each title counts toward its first genre only, so the shares add up to 100 percent.
      val genres = played.filter { it.genres.isNotEmpty() }.groupBy { it.genres.first() }.mapValues { (_, list) -> list.sumOf { it.seconds } }
      val topGenre = genres.entries.sortedWith(compareByDescending<Map.Entry<String, Double>> { it.value }.thenBy { it.key })
        .firstOrNull()?.let { InsightsGenre(it.key, it.value / genres.values.sum()) }

      val months = if (year == null) emptyList() else DoubleArray(12).also { all ->
        for (sample in inPeriod) all[day(sample.playedAt!!).monthValue - 1] += sample.seconds / HOUR
      }.toList()

      return InsightsSummary(
        period, year?.toString() ?: InsightsPeriod.ALL_TIME.title, inPeriod.sumOf { it.seconds } / HOUR,
        inPeriod.mapTo(HashSet()) { it.titleId }.count { it in watched },
        currentStreak(samples.mapNotNullTo(HashSet()) { it.playedAt?.let(::day) }, today), topGenre, mostWatched, months, samples.isNotEmpty(),
      )
    }

    /** Counts back from today, or from yesterday when nothing has played today yet. */
    fun currentStreak(playDays: Set<LocalDate>, today: LocalDate): Int {
      val start = if (today in playDays) today else today.minusDays(1)
      return generateSequence(start) { it.minusDays(1) }.takeWhile { it in playDays }.count()
    }

    /** "8.4", or "26" from ten hours on. */
    fun hoursText(hours: Double): String = String.format(Locale.US, if (hours >= 10) "%.0f" else "%.1f", hours)
  }

  /** The top genre's part of the hours in percent. */
  val topGenrePercent: Int get() = topGenre?.let { (it.share * 100).roundToInt() } ?: 0
}

object InsightsHistory {
  /** How far playback of a file got, never past its known duration. */
  fun reached(seconds: Double, duration: Double): Double = maxOf(0.0, if (duration > 0) minOf(seconds, duration) else seconds)

  /** A title marked watched without any playback record: undated, with the running time of a movie. */
  fun marked(id: String, name: String, kind: Kind, genres: List<String>, runtimeMinutes: Int?) =
    InsightsSample(id, name, kind, genres, null, if (kind == Kind.MOVIE) maxOf(0, runtimeMinutes ?: 0) * 60.0 else 0.0)
}
