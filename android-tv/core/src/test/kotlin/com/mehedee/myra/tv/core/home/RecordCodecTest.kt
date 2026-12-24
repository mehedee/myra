package com.mehedee.myra.tv.core.home

import com.mehedee.myra.tv.core.DirectoryEntry
import com.mehedee.myra.tv.core.EntryKind
import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.core.MediaFile
import com.mehedee.myra.tv.core.Metadata
import com.mehedee.myra.tv.core.Title
import com.mehedee.myra.tv.core.Version
import com.mehedee.myra.tv.core.search.FuzzySearchIndex
import com.mehedee.myra.tv.core.search.SearchDocument
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.lang.reflect.Modifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordCodecTest {
  private fun roundTrip(records: List<TitleRecord>): List<TitleRecord> {
    val bytes = ByteArrayOutputStream()
    val writer = RecordWriter(DataOutputStream(bytes))
    records.forEach(writer::record)
    val reader = RecordReader(DataInputStream(ByteArrayInputStream(bytes.toByteArray())))
    return records.map { reader.record() }
  }

  private fun media(source: String, path: String) = MediaFile(
    "id-$source", source, "http://nas.invalid/$source/",
    DirectoryEntry(path.substringAfterLast('/'), "http://nas.invalid/$source/$path", EntryKind.FILE), path,
  )

  private val everything = TitleRecord(
    id = "series|the night desk|2019", kind = Kind.SERIES, displayName = "The Night Desk – Дом",
    traits = TitleTraits(
      genres = listOf("Drama", "Crime"), language = "en", years = listOf("2019", "2020"),
      qualities = listOf("1080p"), sources = listOf("Sam"), rating = 7.25, searchText = "the night desk",
      folder = FolderFacts(listOf("Crime"), FolderFacts.FOREIGN, "2019", true),
    ),
    categories = HomeCategoryAssignment(
      HomeCategoryKind.ANIME, HomeCategorySource.FOLDER,
      linkedSetOf(HomeCategoryKind.DOCUMENTARIES, HomeCategoryKind.KIDS_AND_FAMILY),
    ),
    genres = listOf("drama", "crime"), metadataLanguage = "ja", metadataRating = 8.5, voteCount = 1234,
    moodKeywords = 0b1011, hasPoster = true, latestReleaseDate = "2021-05-06", latestDiscovered = 1_700_000_000_123,
    runtimeMinutes = 42, minutesNeeded = 17, lastPlayed = 1_700_000_100_000, resumePlayed = 1_700_000_200_000,
    libraries = listOf("Hindi", "Korean"), height = 2160, hasBackdrop = true, firstDiscovered = 1_600_000_000_000,
    providerId = 99_999, isOnly3D = true,
    languages = AudioLanguages(listOf("en", "hi"), listOf("en"), multiUnnamed = false),
    genreNames = listOf("Drama", "Crime"), releaseDate = "2019-03-04", metadataRuntime = 44,
    facts = DiscoveryFacts(
      keywords = IdSet.of(listOf(9, 3, 100_000)), cast = IdSet.of(listOf(5)), directors = IdSet.of(listOf(7, 8)),
      related = IdSet.of(listOf(1234567)),
    ),
    playedAt = 1_700_000_300_000, completed = true, resolutions = listOf("2160p", "1080p"), attention = 10,
  )

  @Test
  fun everyFieldSurvives() {
    assertEquals(listOf(everything), roundTrip(listOf(everything)))
  }

  @Test
  fun emptyAndNullFieldsSurvive() {
    val bare = everything.copy(
      id = "movie|x|", kind = Kind.MOVIE,
      traits = TitleTraits(), categories = HomeCategoryAssignment(null, null, emptySet()), genres = emptyList(),
      metadataLanguage = null, metadataRating = null, latestReleaseDate = null, runtimeMinutes = null,
      minutesNeeded = null, lastPlayed = null, resumePlayed = null, libraries = emptyList(), providerId = 0,
      genreNames = emptyList(), releaseDate = null, metadataRuntime = null, facts = DiscoveryFacts.NONE,
      playedAt = null, completed = false,
    )
    assertEquals(listOf(bare), roundTrip(listOf(bare)))
  }

  @Test
  fun recordsOfRealTitlesSurviveAndShareTheirLists() {
    val factory = TitleRecordFactory()
    val titles = (1..50).map { i ->
      Title(
        "movie|film $i|2020", "Film $i", "2020", Kind.MOVIE,
        listOf(Version(media("Sam English Movies", "Hollywood/2020/Film.$i.2020.1080p.mkv"), firstDiscovered = i.toLong())),
        Metadata(i, "Film $i", "A quiet story about a harbour.", rating = 7.0 + i % 3, voteCount = i, genres = listOf("Drama")),
      )
    }
    val records = titles.map(factory::record)
    val read = roundTrip(records)
    assertEquals(records, read)
    // One list for all fifty, as the factory shares them.
    assertSame(read[0].genres, read[49].genres)
    assertSame(read[0].traits.years, read[49].traits.years)
    assertSame(read[0].libraries, read[49].libraries)
  }

  @Test
  fun aBrokenStreamIsRejected() {
    val bytes = ByteArrayOutputStream().also { RecordWriter(DataOutputStream(it)).record(everything) }.toByteArray()
    for (cut in listOf(0, 1, bytes.size / 2, bytes.size - 1)) {
      val reader = RecordReader(DataInputStream(ByteArrayInputStream(bytes.copyOf(cut))))
      var failed = false
      try {
        reader.record()
      } catch (_: java.io.IOException) {
        failed = true
      }
      assertTrue("cut at $cut", failed)
    }
  }

  /** The codec lists every field by hand: a new field must be added there,. */
  @Test
  fun theCodecCarriesEveryFieldOfTheRecord() {
    val fields = TitleRecord::class.java.declaredFields.count { !Modifier.isStatic(it.modifiers) }
    assertEquals("Add the new field to RecordWriter and RecordReader, then raise RecordCodec.FIELDS.", RecordCodec.FIELDS, fields)
  }

  @Test
  fun theSearchIndexSurvivesAndAnswersTheSame() {
    val documents = listOf(
      SearchDocument("movie|dune|2021", listOf("Dune", "Dune 2021", "Dune.2021.1080p.mkv")),
      SearchDocument("movie|heat|1995", listOf("Heat", "Heat 1995")),
      SearchDocument("series|the night desk|", listOf("The Night Desk", "The.Night.Desk.S01E01.mkv")),
      SearchDocument("movie|amélie|2001", listOf("Amélie")),
    )
    val index = FuzzySearchIndex(documents)
    val bytes = ByteArrayOutputStream().also { index.write(DataOutputStream(it)) }.toByteArray()
    val read = FuzzySearchIndex.read(DataInputStream(ByteArrayInputStream(bytes)))
    assertEquals(index.size, read.size)
    for (query in listOf("dune", "nigth desk", "amelie", "heat", "xyz1")) {
      assertEquals(query, index.search(query), read.search(query))
    }
    assertNotNull(read.search("dune").ids.firstOrNull())
  }
}
