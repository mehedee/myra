package com.mehedee.myra.tv.core

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Mac's `InsightsTests`: a fixed clock and time zone, so every number is exact. */
class InsightsTest {
  private val zone = ZoneOffset.UTC
  private fun date(year: Int, month: Int, day: Int) =
    LocalDate.of(year, month, day).atTime(LocalTime.NOON).toInstant(zone).toEpochMilli()

  /** 30 October 2026, noon. */
  private val now = date(2026, 10, 30)
  private val harbour = "series|harbour|2024"
  private val marked = "movie|marked|2024"
  private val watched = setOf(harbour, marked)

  private fun played(id: String, name: String, genre: String, at: Long, seconds: Double, duration: Double = 0.0, kind: Kind = Kind.MOVIE) =
    InsightsSample(id, name, kind, listOf(genre), at, InsightsHistory.reached(seconds, duration))

  private val samples = listOf(
    played(harbour, "Harbour Watch", "Drama", now, 2400.0, 3000.0, Kind.SERIES),
    // Further than the file is long.
    played(harbour, "Harbour Watch", "Drama", date(2026, 10, 29), 3000.0, 2800.0, Kind.SERIES),
    played("movie|sintel|2024", "Sintel", "Animation", date(2026, 3, 14), 900.0),
    played("movie|opened|2024", "Opened Only", "Comedy", date(2026, 10, 5), 0.0),
    played("movie|oldfilm|2024", "Old Film", "Anime", date(2025, 6, 1), 6000.0, 6000.0),
    InsightsHistory.marked(marked, "Marked Movie", Kind.MOVIE, emptyList(), 100),
  )

  private fun summary(period: InsightsPeriod) = InsightsSummary.make(samples, watched, period, now, zone)

  @Test fun progressIsCappedAndAMarkedMovieUsesItsRunningTime() {
    assertEquals(2800.0, samples[1].seconds, 0.0)
    assertEquals(6000.0, samples.last().seconds, 0.0)
    assertEquals(0.0, InsightsHistory.marked("s", "Show", Kind.SERIES, emptyList(), 45).seconds, 0.0)
    assertEquals(0.0, InsightsHistory.reached(-5.0, 0.0), 0.0)
  }

  @Test fun thisYearCountsOnlyPlaybackInsideIt() {
    val summary = summary(InsightsPeriod.THIS_YEAR)
    assertEquals("2026", summary.periodLabel)
    assertEquals(6100.0 / 3600, summary.hoursWatched, .0001)
    assertEquals(1, summary.titlesFinished)
    assertEquals(listOf("Harbour Watch", "Sintel"), summary.mostWatched.map { it.name })
    assertEquals(5200.0 / 3600, summary.mostWatched.first().hours, .0001)
    assertEquals(12, summary.hoursByMonth.size)
    assertEquals(5200.0 / 3600, summary.hoursByMonth[9], .0001)
    assertEquals(900.0 / 3600, summary.hoursByMonth[2], .0001)
  }

  @Test fun theTopGenreIsAShareOfTheHoursWithAGenre() {
    val summary = summary(InsightsPeriod.THIS_YEAR)
    assertEquals("Drama", summary.topGenre!!.name)
    assertEquals(5200.0 / 6100, summary.topGenre!!.share, .0001)
    assertEquals(85, summary.topGenrePercent)
    val tie = listOf(played("a", "A", "Western", now, 60.0), played("b", "B", "Drama", now, 60.0))
    assertEquals("Drama", InsightsSummary.make(tie, emptySet(), InsightsPeriod.ALL_TIME, now, zone).topGenre!!.name)
  }

  @Test fun lastYearAndAllTimeCoverOtherHistory() {
    val last = summary(InsightsPeriod.LAST_YEAR)
    assertEquals("2025", last.periodLabel)
    assertEquals(6000.0 / 3600, last.hoursWatched, .0001)
    assertEquals(0, last.titlesFinished)
    assertEquals("Anime", last.topGenre!!.name)
    assertEquals(6000.0 / 3600, last.hoursByMonth[5], .0001)

    val all = summary(InsightsPeriod.ALL_TIME)
    assertEquals("All time", all.periodLabel)
    assertEquals(18100.0 / 3600, all.hoursWatched, .0001)
    assertEquals(2, all.titlesFinished)
    assertTrue(all.hoursByMonth.isEmpty())
    assertEquals("Anime", all.topGenre!!.name)
  }

  @Test fun theStreakCountsBackFromTodayOrYesterday() {
    val today = LocalDate.of(2026, 10, 30)
    fun streak(vararg days: Int) = InsightsSummary.currentStreak(days.map { LocalDate.of(2026, 10, it) }.toSet(), today)
    assertEquals(2, streak(30, 29, 27))
    assertEquals(2, streak(29, 28))
    assertEquals(0, streak(27))
    for (period in InsightsPeriod.entries) assertEquals(2, summary(period).currentStreakDays)
  }

  @Test fun withoutHistoryThereIsNothingToShow() {
    val summary = InsightsSummary.make(emptyList(), emptySet(), InsightsPeriod.ALL_TIME, now, zone)
    assertFalse(summary.hasHistory)
    assertEquals(0.0, summary.hoursWatched, 0.0)
    assertNull(summary.topGenre)
    assertTrue(summary.mostWatched.isEmpty())
  }

  @Test fun mostWatchedHoldsFiveAndTiesFollowTheName() {
    val many = (1..7).map { played("m$it", "Film ${8 - it}", "Drama", now, 60.0) }
    assertEquals((1..5).map { "Film $it" }, InsightsSummary.make(many, emptySet(), InsightsPeriod.ALL_TIME, now, zone).mostWatched.map { it.name })
  }

  @Test fun hoursAreShort() {
    assertEquals("1.7", InsightsSummary.hoursText(1.694))
    assertEquals("26", InsightsSummary.hoursText(26.2))
  }

  @Test fun periodYearsFollowTheClock() {
    val today = LocalDate.of(2026, 10, 30)
    assertEquals(listOf(2026, 2025, null), InsightsPeriod.entries.map { it.year(today) })
  }
}
