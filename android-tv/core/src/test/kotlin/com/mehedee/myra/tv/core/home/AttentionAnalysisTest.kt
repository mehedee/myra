package com.mehedee.myra.tv.core.home

import com.mehedee.myra.tv.core.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The cases of the Mac's Needs Attention tests. */
class AttentionAnalysisTest {
  private fun file(name: String, season: Int? = null, episode: Int? = null) =
    Version(MediaFile("s", "Movies", "http://x/", DirectoryEntry(name, "http://x/$name", EntryKind.FILE), name), season = season, episode = episode)

  private fun title(name: String, year: String?, metadata: Metadata?, vararg versions: Version, kind: Kind = Kind.MOVIE) =
    Title("${kind.id}|$name|${year.orEmpty()}", name, year, kind, versions.toList().ifEmpty { listOf(file("$name.mkv")) }, metadata)

  private fun metadata(title: String, date: String?, poster: String? = "https://image.tmdb.org/t/p/w342/p.jpg") =
    Metadata(1, title, "", posterUrl = poster, releaseDate = date)

  private fun kinds(title: Title) = AttentionKind.entries.filter { AttentionAnalysis.has(AttentionAnalysis.mask(title), it) }

  @Test fun aTitleWithoutMetadataIsUnmatched() {
    val dated = title("Heat", "1995", null)
    assertEquals(listOf(AttentionKind.UNMATCHED), kinds(dated))
    assertEquals("No year in the file name, so the title could not be matched.", AttentionAnalysis.item(title("Heat", null, null), AttentionKind.UNMATCHED)!!.note)
    assertEquals(listOf("Heat.mkv"), AttentionAnalysis.item(dated, AttentionKind.UNMATCHED)!!.files)
  }

  @Test fun anotherReleaseYearIsAWrongMatch() {
    val wrong = title("Dune", "2021", metadata("Dune", "1984-12-14"))
    assertEquals(listOf(AttentionKind.WRONG_MATCH), kinds(wrong))
    assertEquals("Matched to Dune (1984), but the file says 2021.", AttentionAnalysis.item(wrong, AttentionKind.WRONG_MATCH)!!.note)
    assertTrue(kinds(title("Dune", "2021", metadata("Dune", "2021-09-15"))).isEmpty())
    assertTrue(kinds(title("Dune", null, metadata("Dune", "1984-12-14"))).isEmpty())
    assertTrue(kinds(title("Dune", "2021", metadata("Dune", null))).isEmpty())
    assertTrue(kinds(title("Dune", "2021", metadata("Dune", "soon"))).isEmpty())
  }

  @Test fun aMatchWithoutAnyPosterIsMissingOne() {
    assertEquals(listOf(AttentionKind.MISSING_POSTER), kinds(title("Dune", "2021", metadata("Dune", "2021-09-15", null))))
    val art = file("Dune.mkv").let { it.copy(media = it.media.copy(artworkUrl = "http://x/poster.jpg")) }
    assertTrue(kinds(title("Dune", "2021", metadata("Dune", "2021-09-15", null), art)).isEmpty())
  }

  @Test fun twoFilesOfOneFilmOrEpisodeAreDuplicates() {
    val film = title("Dune", "2021", metadata("Dune", "2021-09-15"), file("Dune.2160p.mkv"), file("Dune.1080p.mkv"), file("Dune.mkv"))
    assertEquals(listOf(AttentionKind.DUPLICATE), kinds(film))
    assertEquals(
      "Saved 3 times: 2160p and 1080p and untagged. Choose the one to play first. No file is deleted.",
      AttentionAnalysis.item(film, AttentionKind.DUPLICATE)!!.note,
    )
    val episodes = arrayOf(file("a.mkv", 1, 1), file("b.mkv", 1, 2))
    assertTrue(kinds(title("Show", null, metadata("Show", null), *episodes, kind = Kind.SERIES)).isEmpty())
    val twice = title("Show", null, metadata("Show", null), *episodes, file("c.mkv", 1, 2), kind = Kind.SERIES)
    assertEquals("1 episode is saved more than once. No file is deleted.", AttentionAnalysis.item(twice, AttentionKind.DUPLICATE)!!.note)
  }

  @Test fun oneTitleCanNeedSeveralDecisions() {
    val title = title("Dune", "2021", metadata("Dune", "1984-12-14", null), file("a.mkv"), file("b.mkv"))
    assertEquals(listOf(AttentionKind.WRONG_MATCH, AttentionKind.MISSING_POSTER, AttentionKind.DUPLICATE), kinds(title))
    assertNull(AttentionAnalysis.item(title, AttentionKind.UNMATCHED))
    assertEquals(AttentionAnalysis.mask(title), TitleRecordFactory().record(title).attention)
  }
}
