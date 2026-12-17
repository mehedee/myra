package com.mehedee.myra.tv.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Port of Swift `SeriesFolderTests` (the category cases belong to the later assignment). */
class SeriesFolderTest {
  private fun url(path: String) = MediaUrl.fromFilePath("/srv/$path").toString()

  private fun place(path: String) =
    EntertainmentGrouping.placement(path.substringAfterLast('/'), url(path))

  @Test
  fun releaseGroupNumberingJoinsOneSeriesAcrossSeasons() {
    val show = "Anime-TV Series ♦ N — S/One Piece (TV Cartoon 1999– ) 1080p [Dual Audio]/"
    val a = place(show + "Season 20 (Part-2) (934-1088) [Dual Audio]/[Kayoanime] One Piece - 0958.mkv")
    val b = place(show + "Season 10 (337-381)/[AnimeRG] One Piece - 347 [1080p] [Dual-Audio] [x265].mkv")
    assertEquals("series|one piece|1999", a.key)
    assertEquals(a.key, b.key)
    assertEquals(listOf(20, 958), listOf(a.season, a.episode))
    assertEquals(listOf(10, 347), listOf(b.season, b.episode))
    assertEquals(Kind.SERIES, a.kind)
  }

  @Test
  fun episodeNumberShapes() {
    val cases: List<Triple<String, Int?, Int?>> =
      listOf(
        Triple("Ore no Imouto - Ep05.mkv", null, 5),
        Triple("[Cleo]Rikei_ga_Koi_-_08_(Dual Audio_10bit_BD1080p_x265).mkv", null, 8),
        Triple("Top Gear - [04x08] - 2004.07.18 [m00tv].avi", 4, 8),
        Triple("Power Rangers - 10x25 - Reinforcements - Part-2.mkv", 10, 25),
        Triple("[AniDL].Pretty.Guardian.Sailor.Moon.S.Ep.117.[BD.480p].mkv", null, 117),
        Triple("Digimon Fusion - 29 - Fall of the Final Code Crown.mkv", null, 29),
        Triple("[IFA1]_HnG!_S1-27.mkv", 1, 27),
        Triple("15. Trojan Egg.mkv", null, 15),
        Triple("[NoobSubs] Amagami SS 05 (720p Blu-ray 8bit AAC).mp4", null, 5),
        Triple("Devon Ke Dev... Mahadev {S18-Ep07}.mkv", 18, 7),
        Triple("Blood Lad 09 Sins of the Eyeglasses [1080p].mkv", null, 9),
        Triple("[Hatsuyuki]_Black_Bullet_-_01_[1280x720][98616049].mkv", null, 1),
        Triple("[Judas] Kishuku Gakkou no Juliet S1 - 03 [1080p].mkv", 1, 3),
        Triple("235 Meal Time.m4v", null, 235),
        Triple("FLCL E04 [1080p x265].mkv", null, 4),
        Triple("Making of 1999.mkv", null, null),
        Triple("Creditless Opening.mkv", null, null),
      )
    for ((name, season, episode) in cases) {
      val found = EpisodeNumber.read(name)
      assertEquals(name, season, found?.season)
      assertEquals(name, episode, found?.episode)
    }
  }

  @Test
  fun specialsAndUnnumberedFilesStayInTheSeries() {
    val special = place("One Piece (TV Cartoon 1999– )/Specials/[ASW] One Piece - 04.mkv")
    assertEquals(listOf(0, 4), listOf(special.season, special.episode))
    val other = place("One Piece (TV Cartoon 1999– )/Season 1/Creditless Opening.mkv")
    assertEquals(special.key, other.key)
    assertNull(other.season)
    assertNull(other.episode)
  }

  @Test
  fun moviesAreNeverReadAsSeries() {
    for (path in listOf(
      "English Movies/(2017)/Base (2017) 720p WEBRip/Base.2017.720p.mkv",
      "English Movies/Season of the Witch (2011)/Season.of.the.Witch.2011.1080p.mkv",
      "English Movies/Open Season 3 (2010)/Open.Season.3.2010.mkv",
    )) {
      val result = place(path)
      assertEquals(path, Kind.MOVIE, result.kind)
      assertEquals(path, EntertainmentGrouping.filePlacement(path.substringAfterLast('/'), url(path)), result)
    }
  }

  @Test
  fun genericParentFolderFallsBackToTheFileName() {
    val result = place("TV Shows/Season 1/Example.S01E02.mkv")
    assertEquals("series|example|", result.key)
    assertEquals(2, result.episode)
  }
}
