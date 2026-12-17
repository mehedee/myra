package com.mehedee.myra.tv.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Port of Swift `SeriesOutlineTests`. */
class SeriesOutlineTest {
  private fun episode(season: Int, number: Int) =
    version("S${season}E$number.mkv", season = season, episode = number)

  private fun series(vararg seasons: Pair<Int, IntRange>) =
    seasons.flatMap { (season, range) -> range.map { episode(season, it) } }

  @Test
  fun twentyTwoSeasonsStayInOrderWithSpecialsLast() {
    val files =
      series(*(1..22).map { it to 1..24 }.toTypedArray()) + episode(0, 1) + version("Interview.mkv")
    val outline = SeriesOutline(files, null)
    assertEquals((1..22).toList(), outline.seasons.map { it.number })
    assertEquals(1, outline.specials?.entries?.size)
    assertEquals(1, outline.otherFiles.size)
  }

  @Test
  fun missingEpisodesAndSeasonsAreShownNotRenumbered() {
    val outline = SeriesOutline(series(1 to 1..2, 3 to 1..1) + episode(1, 5), null)
    assertEquals(listOf(1, 2, 3, 4, 5), outline.season(1)?.entries?.map { it.number })
    assertEquals(2, outline.season(1)?.missing)
    assertEquals(true, outline.season(2)?.isMissing)
  }

  @Test
  fun nextSkipsGapsAndCrossesSeasons() {
    val outline = SeriesOutline(series(1 to 1..2, 3 to 1..1) + episode(1, 5) + episode(0, 1), null)
    val next = outline.neighbour(outline.season(1)!!.entries[1].versions[0].id, 1)!!
    assertEquals("S1 E5", next.code)
    assertEquals("S3 E1", outline.neighbour(next.versions[0].id, 1)?.code)
    assertNull(outline.neighbour(outline.season(3)!!.entries[0].versions[0].id, 1))
    assertNull(outline.neighbour(outline.specials!!.entries[0].versions[0].id, 1))
  }

  @Test
  fun absoluteNumbersContinueFromThePreviousSeason() {
    val outline = SeriesOutline(series(1 to 1..61, 2 to 62..77, 21 to 892..1088), null)
    assertEquals(62, outline.season(2)?.entries?.first()?.number)
    assertEquals(197, outline.season(21)?.entries?.size)
    assertEquals("S21 E958", outline.find("958", 1)?.code)
  }

  @Test
  fun longSeasonsUseRangesOfTwentyFive() {
    val season = SeriesOutline(series(1 to 1..57), null).season(1)!!
    assertEquals(listOf("1–25", "26–50", "51–57"), SeriesOutline.ranges(season).map { it.title })
    assertEquals(51, SeriesOutline.entries(season, 2).first().number)
    assertEquals(1, SeriesOutline.rangeIndex(50, season))
    assertTrue(SeriesOutline.ranges(SeriesOutline(series(1 to 1..30), null).season(1)!!).isEmpty())
  }

  @Test
  fun goToEpisodeUnderstandsCommonForms() {
    val outline = SeriesOutline(series(1 to 1..13, 14 to 1..22), null)
    for (text in listOf("S14E3", "s14 e3", "14x3", "14x03")) {
      assertEquals(text, "S14 E3", outline.find(text, 1)?.code)
    }
    assertEquals("S14 E9", outline.find("9", 14)?.code)
    assertNull(outline.find("S30E1", 1))
    assertNull(outline.find("hello", 1))
  }

  @Test
  fun nextUpFollowsTheLastEpisodeWatched() {
    fun files(seconds: Double) =
      listOf(
        version("1.mkv", season = 1, episode = 1, seconds = seconds, duration = 1200.0, played = 5_000),
        version("2.mkv", season = 1, episode = 2),
      )
    assertEquals(2, SeriesOutline(files(1200.0), null).nextUp?.number)
    val next = SeriesOutline(files(600.0), null).nextUp
    assertEquals(1, next?.number)
    assertEquals(10, next?.minutesLeft)
  }

  @Test
  fun unairedEpisodesAreNotMissing() {
    val metadata =
      Metadata(
        1, "Show", "",
        seasonCounts = mapOf("1" to 4),
        episodes = mapOf("1|4" to EpisodeInfo(name = "Finale", airDate = "2999-01-01")),
      )
    val outline = SeriesOutline(series(1 to 1..2), metadata)
    assertEquals(listOf(1, 2, 3), outline.season(1)?.entries?.map { it.number })
  }

  @Test
  fun releasesRankByResolutionThenSmallestKnownSize() {
    val files =
      listOf(
        version("Film.mkv", size = 10),
        version("Film.1080p.big.mkv", size = 9),
        version("Film.1080p.unknown.mkv"),
        version("Film.1080p.small.mkv", size = 3),
        version("Film.2160p.mkv", size = 40),
      )
    assertEquals(
      listOf("Film.2160p.mkv", "Film.1080p.small.mkv", "Film.1080p.big.mkv", "Film.1080p.unknown.mkv", "Film.mkv"),
      BestVersionPicker.ranked(files).map { it.media.entry.name },
    )
  }
}
