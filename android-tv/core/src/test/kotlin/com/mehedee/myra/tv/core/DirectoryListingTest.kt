package com.mehedee.myra.tv.core

import java.time.LocalDateTime
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Port of the parser, boundary and sort cases in Swift `DirectoryServiceTests`. */
class DirectoryListingTest {
  private val root = "http://172.16.50.14/DHAKA-FLIX-14/English%20Movies%20%281080p%29/"
  private val boundary = UrlBoundary.of(root)

  private fun parse(html: String) = DirectoryListingParser.parse(html, root, boundary, ZoneOffset.UTC)

  private fun millis(y: Int, m: Int, d: Int, h: Int, min: Int) =
    LocalDateTime.of(y, m, d, h, min).toInstant(ZoneOffset.UTC).toEpochMilli()

  @Test
  fun parsesH5aiFallbackTable() {
    val entries =
      parse(
        """
        <html><body><table>
          <tr><td><img alt="folder-parent"></td><td><a href="..">Parent Directory</a></td></tr>
          <tr><td><img alt="folder"></td><td><a href="%282026%29%201080p/">(2026) 1080p</a></td><td>2026-07-01 15:17</td><td></td></tr>
          <tr><td><img alt="file"></td><td><a href="Movie%20One.mkv">Movie One.mkv</a></td><td>2026-07-02 10:20</td><td>1.5 GB</td></tr>
        </table></body></html>
        """
      )
    assertEquals(2, entries.size)
    assertEquals(EntryKind.FOLDER, entries[0].kind)
    assertEquals("(2026) 1080p", entries[0].name)
    assertEquals(EntryKind.FILE, entries[1].kind)
    assertEquals(1_610_612_736L, entries[1].size)
    assertEquals(millis(2026, 7, 2, 10, 20), entries[1].modifiedAt)
  }

  @Test
  fun parsesNginxAutoIndexAnchors() {
    val entries =
      parse(
        """
        <html><body><pre>
        <a href="../">../</a>
        <a href="Hindi%20Movies/">Hindi Movies/</a>
        <a href="sample.mp4">sample.mp4</a>   01-Jul-2026 15:17   734003200
        </pre></body></html>
        """
      )
    assertEquals(listOf("Hindi Movies", "sample.mp4"), entries.map { it.name })
  }

  @Test
  fun parsesApacheTableAndSkipsSortLinks() {
    val entries =
      parse(
        """
        <table>
          <tr><th><a href="?C=N;O=D">Name</a></th><th><a href="?C=M;O=A">Last modified</a></th></tr>
          <tr><td><a href="/DHAKA-FLIX-14/">Parent Directory</a></td><td></td><td>-</td></tr>
          <tr><td><a href="Heat.mkv">Heat.mkv</a></td><td>01-Jul-2026 15:17</td><td>2.0 GiB</td></tr>
        </table>
        """
      )
    assertEquals(listOf("Heat.mkv"), entries.map { it.name })
    assertEquals(2_147_483_648L, entries[0].size)
    assertEquals(millis(2026, 7, 1, 15, 17), entries[0].modifiedAt)
  }

  @Test
  fun listingKeepsFoldersAndVideosAndPicksArtwork() {
    val listing =
      DirectoryListingParser.listing(
        """<a href="Season%201/">Season 1</a><a href="Movie.mkv">Movie.mkv</a><a href="poster.jpg">poster.jpg</a><a href="notes.txt">notes.txt</a>""",
        root,
        boundary,
      )
    assertEquals(listOf("Season 1", "Movie.mkv"), listing.entries.map { it.name })
    assertEquals(root + "poster.jpg", listing.artworkUrl)
    assertThrows(DirectoryException.UnsupportedListing::class.java) {
      DirectoryListingParser.listing("<p>hello</p>", root, boundary)
    }
    assertTrue(DirectoryListingParser.listing("<h1>Parent Directory</h1>", root, boundary).entries.isEmpty())
  }

  @Test
  fun boundaryRejectsParentAndCrossOrigin() {
    assertTrue(boundary.contains(root + "2026/"))
    assertFalse(boundary.contains("http://172.16.50.14/DHAKA-FLIX-14/"))
    assertFalse(boundary.contains("http://example.com/DHAKA-FLIX-14/English%20Movies%20%281080p%29/"))
    assertFalse(boundary.contains(root + "%252e%252e/"))
    assertThrows(DirectoryException.InvalidUrl::class.java) { UrlBoundary.of("ftp://host/") }
  }

  @Test
  fun encodedTraversalIsRejectedByParser() {
    assertTrue(parse("""<a href="%2E%2E/secret/">secret</a>""").isEmpty())
  }

  @Test
  fun resolvesRelativeReferences() {
    val base = MediaUrl.parse("http://h/a/b/")!!
    assertEquals("http://h/a/c", base.resolve("../c").toString())
    assertEquals("http://h/x/", base.resolve("/x/").toString())
    assertEquals("http://other/y", base.resolve("//other/y").toString())
    assertEquals("http://h/a/b/?q=1", base.resolve("?q=1").toString())
    assertEquals("http://h/a/", base.deletingLastPathComponent().toString())
  }

  @Test
  fun sortingKeepsFoldersGroupedAndHandlesDates() {
    val entries =
      listOf(
        DirectoryEntry("Zulu.mkv", root + "Zulu.mkv", EntryKind.FILE, modifiedAt = 200_000),
        DirectoryEntry("Archive", root + "Archive/", EntryKind.FOLDER, modifiedAt = 100_000),
        DirectoryEntry("Alpha.mkv", root + "Alpha.mkv", EntryKind.FILE),
      )
    assertEquals(
      listOf("Archive", "Alpha.mkv", "Zulu.mkv"),
      DirectoryEntrySorter.sorted(entries, DirectorySortField.NAME, true).map { it.name },
    )
    assertEquals(
      listOf("Archive", "Zulu.mkv", "Alpha.mkv"),
      DirectoryEntrySorter.sorted(entries, DirectorySortField.DATE, false).map { it.name },
    )
  }

  @Test
  fun anAbsurdDateIsUnknownRatherThanFatal() {
    val entries =
      parse(
        """<table><tr><td><a href="a.mkv">a.mkv</a></td><td>+999999999-1-1 00:00</td></tr>
          <tr><td><a href="b.mkv">b.mkv</a></td><td>2026-07-01 15:17</td></tr></table>""")
    assertEquals(listOf(null, millis(2026, 7, 1, 15, 17)), entries.map { it.modifiedAt })
  }

  @Test
  fun sortsALargeFolder() {
    val count = 100_000
    val entries =
      (0 until count).map {
        val name = "Episode ${(it * 7_919) % count}.mkv"
        DirectoryEntry(name, root + it, EntryKind.FILE)
      }
    val start = System.nanoTime()
    val sorted = DirectoryEntrySorter.sorted(entries, DirectorySortField.NAME, true)
    println("Sorted $count names in ${(System.nanoTime() - start) / 1_000_000} ms")
    assertEquals(
      listOf("Episode 0.mkv", "Episode 1.mkv", "Episode 2.mkv"), sorted.take(3).map { it.name })
    assertEquals("Episode ${count - 1}.mkv", sorted.last().name)
  }
}
