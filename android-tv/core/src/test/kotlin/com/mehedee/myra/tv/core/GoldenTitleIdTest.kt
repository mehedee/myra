package com.mehedee.myra.tv.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Title IDs derived by hand from the Swift rules. Each line is an encoded path, the expected title
 * ID, and the expected season and episode. `$R` is the source root inside an ID.
 */
class GoldenTitleIdTest {
  private data class Golden(val path: String, val id: String, val season: Int? = null, val episode: Int? = null)

  private val root = "http://172.16.50.14/DHAKA-FLIX-14/"
  private val english = "English%20Movies%20%281080p%29"
  private val onePiece =
    "Anime-TV%20Series%20%E2%99%A6%20N%20%E2%80%94%20S/One%20Piece%20%28TV%20Cartoon%201999%E2%80%93%20%29%201080p%20%5BDual%20Audio%5D"

  private val cases =
    listOf(
      Golden("$english/%282021%29%201080p/Dune.2021.1080p.BluRay.x264.mkv", "movie|dune|2021"),
      Golden("Movies/The.Matrix.1999.1080p.BluRay.x264.mkv", "movie|the matrix|1999"),
      Golden("Movies/Dune%20Part%20Two%20%282024%29%202160p%20WEB-DL.mkv", "movie|dune part two|2024"),
      // A leading year is not a release year, and no later year is then considered.
      Golden("Hindi%20Movies/1917%20%282019%29%20720p.mkv", "folder|\$RHindi%20Movies/|1917 (2019"),
      Golden("Movies/2001%20A%20Space%20Odyssey%201968.mkv", "file|\$RMovies/2001%20A%20Space%20Odyssey%201968.mkv"),
      Golden("Movies/Blade%20Runner%202049%20%282017%29%201080p.mkv", "movie|blade runner|2049"),
      Golden("Movies/Am%C3%A9lie%20%282001%29.mkv", "movie|amelie|2001"),
      Golden("Movies/Pok%C3%A9mon%20Detective%20Pikachu%202019%20720p.mkv", "movie|pokemon detective pikachu|2019"),
      Golden("Movies/Inception.mkv", "file|\$RMovies/Inception.mkv"),
      Golden("Sci/Interstellar%201080p%20BluRay.mkv", "folder|\$RSci/|interstellar"),
      Golden("Sci/Interstellar.2160p.4K.mkv", "folder|\$RSci/|interstellar"),
      Golden("Movies/Movie_Name_2020_HDRip.mkv", "movie|movie name|2020"),
      Golden("Movies/Spider-Man-%20No%20Way%20Home%20%282021%29.mkv", "movie|spider-man- no way home|2021"),
      Golden(
        "TV%20Series/Breaking%20Bad%20%28TV%20Series%202008%E2%80%932013%29%20720p/Season%201/Breaking.Bad.S01E02.720p.mkv",
        "series|breaking bad|2008", 1, 2),
      Golden("TV/The%20Office%20%28US%29/Season%202/The%20Office%202x03.mkv", "series|the office|", 2, 3),
      Golden("TV/Dark/Season%201/Dark.S01E02.mkv", "series|dark|", 1, 2),
      // "S05" folders are not season folders: the file name alone decides.
      Golden("TV/Dark/S05/Dark.S05E01.mkv", "series|dark|", 5, 1),
      Golden("TV/Show/S05/Episode%203.mkv", "file|\$RTV/Show/S05/Episode%203.mkv"),
      Golden(
        "TV/Naruto%20%28TV%20Series%202002%E2%80%932007%29/Season%201/Naruto%20-%20001.mkv",
        "series|naruto|2002", 1, 1),
      Golden(
        "$onePiece/Season%2020%20%28Part-2%29%20%28934-1088%29/%5BKayoanime%5D%20One%20Piece%20-%200958.mkv",
        "series|one piece|1999", 20, 958),
      Golden("$onePiece/Specials/%5BASW%5D%20One%20Piece%20-%2004.mkv", "series|one piece|1999", 0, 4),
      Golden(
        "TV/Chernobyl%20%28TV%20Mini%20Series%202019%29/Chernobyl.E03.mkv",
        "series|chernobyl|2019", 1, 3),
      Golden("TV/Friends/Season%201/Friends%201x02.mkv", "series|friends|", 1, 2),
      Golden("TV/Friends/Season%201/Episode%203.mkv", "series|friends|", 1, 3),
      Golden("TV%20Shows/Season%201/Example.S01E02.mkv", "series|example|", 1, 2),
      Golden("TV/Mr.%20Robot/Season%201/Mr.%20Robot%20S01E01.mkv", "series|mr. robot|", 1, 1),
      Golden("TV/Stranger.Things.2016.720p/Season%201/file%20S01E01.mkv", "series|stranger things 2016|", 1, 1),
      Golden("TV/Money%20Heist%20%5B2017%5D/Season%20ALL/07.mkv", "series|money heist|2017", 1, 7),
      Golden("Anime/Death_Note_%28TV_2006%29/Death_Note_-_05.mkv", "series|death note|2006", 1, 5),
      Golden(
        "TV/The%20Boys%20%28Web%20Series%202019%E2%80%93%20%29/Season%203/The.Boys.S03E01.1080p.WEB-DL.mkv",
        "series|the boys|2019", 3, 1),
      Golden(
        "$english/Season%20of%20the%20Witch%20%282011%29/Season.of.the.Witch.2011.1080p.mkv",
        "movie|season of the witch|2011"),
      Golden("$english/Open%20Season%203%20%282010%29/Open.Season.3.2010.mkv", "movie|open season 3|2010"),
      Golden("TV/Shogun.2024.S01E02.1080p.mkv", "series|shogun|2024", 1, 2),
      Golden("TV/Doctor%20Who%20S10E001.mkv", "series|doctor who|", 10, 1),
      Golden(
        "Anime/%5BSubsPlease%5D%20Frieren%20-%2005%20%281080p%29%20%5BABC123%5D.mkv",
        "folder|\$RAnime/|subsplease] frieren - 05"),
      Golden(
        "$english/Heat%20%281995%29/Heat.mkv",
        "file|\$R$english/Heat%20%281995%29/Heat.mkv"),
      Golden("$english/Alien/Alien%201080p.mkv", "folder|\$R$english/Alien/|alien"),
      Golden("TV/%C3%89lite/Season%202/%C3%89lite%20S02E03.mkv", "series|elite|", 2, 3),
      Golden("Movies/WALL%C2%B7E%20%282008%29.mkv", "movie|wall·e|2008"),
      Golden("Movies/%28500%29%20Days%20of%20Summer%20%282009%29.mkv", "movie|500) days of summer|2009"),
      Golden("Movies/Se7en.1995.REMASTERED.720p.BRRip.mkv", "movie|se7en|1995"),
      Golden("Movies/Avatar%20%282009%29%20%5BHindi%20Dubbed%5D.mkv", "movie|avatar|2009"),
      // Bengali vowel signs are marks and must survive folding.
      Golden("Bangla/%E0%A6%B9%E0%A6%BE%E0%A6%93%E0%A7%9F%E0%A6%BE%20%282022%29.mkv", "movie|হাও\u09DFা|2022"),
      Golden("Movies/Stra%C3%9Fe%20%282015%29.mkv", "movie|strasse|2015"),
      Golden("Movies/M.S.%20Dhoni%20-%20The%20Untold%20Story%20%282016%29.mkv", "movie|m s  dhoni - the untold story|2016"),
      Golden("TV/Loki%20-%20S02E01%20-%20Ouroboros.mkv", "series|loki|", 2, 1),
      Golden(
        "TV/Top%20Gear%20%28TV%20Series%202002%E2%80%93%20%29/Season%204/Top%20Gear%20-%20%5B04x08%5D%20-%202004.07.18%20%5Bm00tv%5D.avi",
        "series|top gear|2002", 4, 8),
      // The next five are Swift output measured on macOS.
      Golden(
        "Bangla/%E0%A6%B9%E0%A6%BE%E0%A6%93%E0%A6%AF%E0%A6%BC%E0%A6%BE%20%282022%29.mkv",
        "movie|হাওয\u09BE\u09BC|2022"),
      Golden("Movies/K%C4%B1r%C4%B1k%20%282014%29.mkv", "movie|k\u0131r\u0131k|2014"),
      Golden("Movies/%E1%BA%9E%20%282014%29.mkv", "movie|ss|2014"),
      Golden("Movies/A%2FB%201080p.mkv", "folder|\$RMovies/|a/b"),
      Golden(
        "Movies/Interstellar%201080p.mkv?token=1#part",
        "folder|\$RMovies/?token=1#part|interstellar"),
    )

  @Test
  fun titleIdsMatchSwift() {
    val actual = cases.map { case ->
      val url = root + case.path
      val name = MediaUrl.parse(url)!!.lastPathComponent
      val placement = EntertainmentGrouping.placement(name, url)
      Golden(case.path, placement.key.replace(root, "\$R"), placement.season, placement.episode)
    }
    assertEquals(cases.joinToString("\n"), actual.joinToString("\n"))
  }

  @Test
  fun urlsFollowFoundation() {
    assertEquals("A/B 1080p.mkv", MediaUrl.parse(root + "Movies/A%2FB%201080p.mkv")!!.lastPathComponent)
    assertEquals(
      root + "Movies/?token=1#part",
      MediaUrl.parse(root + "Movies/a.mkv?token=1#part")!!.deletingLastPathComponent().toString())
    assertEquals(
      "http://xn--mnich-kva.example/a%20b", MediaUrl.parse("http://münich.example/a b").toString())
    assertNull(MediaUrl.parse("http://[bad/path"))
    assertNull(MediaUrl.parse("http://bad]/path"))
    assertEquals("http://[::1]:80/a", MediaUrl.parse("http://[::1]:80/a").toString())
  }

  @Test
  fun listingKeepsServerEncodingSoIdsMatch() {
    val base = root + "$english/"
    val html =
      """<pre><a href="Alien%201080p.mkv">x</a><a href="Heat [1995] é.mkv">y</a></pre>"""
    val urls = DirectoryListingParser.parse(html, base, UrlBoundary.of(root)).map { it.url }.sorted()
    assertEquals(listOf(base + "Alien%201080p.mkv", base + "Heat%20%5B1995%5D%20%C3%A9.mkv"), urls)
  }
}
