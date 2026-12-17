package com.mehedee.myra.tv.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Grouping and identity cases from Swift `DiscoveryTests` and `LibraryIndexTests`. */
class GroupingTest {
  @Test
  fun parsesFileNames() {
    val movie = MediaIdentity.parse("The.Matrix.1999.1080p.BluRay.x264.mkv")
    assertEquals("The Matrix", movie.title)
    assertEquals("1999", movie.year)
    assertEquals("the matrix|1999|||", movie.cacheKey)
    val episode = MediaIdentity.parse("Some.Show.S02E03.1080p.mkv")
    assertEquals(listOf("Some Show", "2", "3"), listOf(episode.title, episode.season, episode.episode))
    assertEquals("Dr. Strange", deletingPathExtension("Dr. Strange"))
    assertEquals("mkv", MediaIdentity.parse(".mkv").title)
    assertNull(MediaIdentity.parse("1917.mkv").year)
  }

  @Test
  fun groupsYearAndQualityVariantsButNotDifferentMovies() {
    val grouped =
      EntertainmentGrouping.group(
        listOf(
          version("Movie.2025.1080p.WEB-DL.mkv"), version("Movie.2025.2160p.BluRay.mkv"),
          version("Movie.1995.1080p.mkv"), version("Other.2025.1080p.mkv"),
        )
      )
    assertEquals(3, grouped.size)
    assertEquals(2, grouped.first { it.year == "2025" && it.name == "Movie" }.versions.size)
  }

  @Test
  fun yearlessQualityVariantsOnlyGroupInSameFolder() {
    val values =
      EntertainmentGrouping.group(
        listOf(
          version("Movie.1080p.mkv"), version("Movie.2160p.mkv"),
          version("Movie.720p.mkv", folder = "Elsewhere"), version("Movie.mkv"),
        )
      )
    assertEquals(3, values.size)
    assertEquals(1, values.count { it.versions.size == 2 })
  }

  @Test
  fun episodesGroupIntoOneSeriesInNaturalOrder() {
    val title =
      EntertainmentGrouping.group(
        listOf(version("Show.S01E10.1080p.mkv"), version("Show.S01E02.1080p.mkv"), version("Show.S01E02.2160p.mkv"))
      ).single()
    assertEquals(Kind.SERIES, title.kind)
    assertEquals(listOf(2, 2, 10), title.versions.map { it.episode })
    assertEquals("tmdb|series|show||0|1:10,1:2", title.metadataCacheKey())
  }

  @Test
  fun titlesSortByNameWithNumbersAsNumbers() {
    val names =
      EntertainmentGrouping.group(
        listOf(version("Part 10 2000.mkv"), version("Part 2 2000.mkv"), version("Éclair 2000.mkv"), version("alpha 2000.mkv"))
      ).map { it.name }
    assertEquals(listOf("alpha", "Éclair", "Part 2", "Part 10"), names)
  }

  @Test
  fun correctionRenamesAndMergesOneFile() {
    val file = version("unknown.mkv")
    val title =
      EntertainmentGrouping.group(listOf(file), mapOf(file.id to MatchCorrection("Corrected Name", "2001", Kind.MOVIE))).single()
    assertEquals("movie|corrected name|2001", title.id)
  }

  @Test
  fun qualityTokensKeepFixedOrder() {
    assertTrue(Version.qualityTokens("a.x265.HDR.4k.mkv") == listOf("4K", "HDR", "x265"))
  }
}
