package com.mehedee.myra.tv.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ArchiveTest {
  /** The shape Swift writes with `[.prettyPrinted, .sortedKeys]`. */
  private val export =
    """
    {
      "appPreferences" : {
        "concurrentDownloads" : 4, "connectionsPerFile" : 8, "retryCount" : 5,
        "speedLimit" : "0", "splitCount" : 8, "theme" : "system"
      },
      "personal" : {
        "collections" : [ { "id" : "5A1B0000-0000-4000-8000-000000000009", "name" : "Weekend", "titleIDs" : [ "movie|dune|2021" ] } ],
        "followed" : [ ],
        "history" : { "http:\/\/media.local\/Movie.mkv" : { "duration" : 100, "seconds" : 10.5, "updated" : 804600000.25 } },
        "homeCategories" : { "hidden" : [ "anime" ], "order" : [ ], "pinned" : [ ], "version" : 1 },
        "knownEpisodeIDs" : [ ],
        "matchCorrections" : { "http:\/\/media.local\/a.mkv" : { "kind" : "movie", "title" : "A", "year" : "2001" } },
        "preferences" : { "notifications" : false },
        "ratings" : { "movie|dune|2021" : 5 },
        "recommendationFeedback" : { "disliked" : [ ], "dismissed" : { "movie|dune|2021" : 800000000 }, "liked" : [ "series|dark|" ] },
        "schemaVersion" : 1,
        "smartCollections" : [ { "id" : "5A1B0000-0000-4000-8000-000000000001", "name" : "4K", "pinnedToHome" : true, "rules" : [ { "field" : "quality", "op" : "is", "value" : "2160p" } ] } ],
        "watched" : [ "series|dark|" ],
        "watchlist" : [ "movie|dune|2021" ],
        "futureField" : 3
      },
      "playerState" : {
        "audioLanguage" : "en", "autoplay" : true, "automaticSkipping" : false,
        "markers" : { "http:\/\/media.local\/Movie.mkv" : { "intro" : { "end" : 90, "start" : 5 } } },
        "speed" : 1.25, "subtitleLanguage" : "en"
      },
      "schemaVersion" : 1,
      "sources" : [ { "id" : "9E107D9D-372B-4D6E-9B0A-1C2D3E4F5A6B", "name" : "Movies", "url" : "http:\/\/media.local\/" } ]
    }
    """

  private fun read(text: String) = ArchiveReader.read(text.toByteArray())

  @Test
  fun readsAMacExport() {
    val archive = read(export)
    val personal = archive.personal
    assertEquals(setOf("movie|dune|2021"), personal.watchlist)
    val record = personal.history.getValue("http://media.local/Movie.mkv")
    assertEquals(10.5, record.seconds, 0.0)
    // 804600000.25 seconds after 2001-01-01.
    assertEquals(1_782_907_200_250L, record.updated.epochMillis)
    assertEquals(SmartOperator.IS, personal.smartCollections!!.single().rules.single().op)
    assertEquals(setOf("anime"), personal.homeCategories!!.hidden)
    assertNull(personal.notes)
    assertNull(personal.titleQualities)
    assertNull(personal.preferences.preferredQuality)
    assertEquals(1.25f, archive.playerState!!.speed)
    assertEquals(Kind.MOVIE, personal.matchCorrections.values.single().kind)
  }

  @Test
  fun roundTripsAndOmitsAbsentOptionals() {
    val archive = read(export)
    val written = ArchiveReader.write(archive).decodeToString()
    assertEquals(archive, read(written))
    assertTrue("\"notes\"" !in written && "preferredQuality" !in written)
    val minimal = EntertainmentArchive(personal = EntertainmentPersonalData(), sources = emptyList())
    val text = ArchiveReader.write(minimal).decodeToString()
    assertTrue("\"watchlist\":[]" in text && "\"schemaVersion\":1" in text)
  }

  @Test
  fun rejectsWhatTheMacRejects() {
    val bad =
      listOf(
        export.replace("\"watchlist\" : [ \"movie|dune|2021\" ],", ""),
        export.replace("\"schemaVersion\" : 1,\n      \"sources\"", "\"schemaVersion\" : 999,\n      \"sources\""),
        export.replace("http:\\/\\/media.local\\/\" } ]", "https:\\/\\/user:password@media.local\\/\" } ]"),
        export.replace("\"movie|dune|2021\" : 5", "\"movie|dune|2021\" : 9"),
        export.replace("\"speed\" : 1.25", "\"speed\" : 9"),
        "not json",
      )
    for (text in bad) assertThrows(ArchiveException::class.java) { read(text) }
  }

  @Test
  fun portableIdsDropCredentialsQueryAndFragment() {
    val url = "https://username:password@media.example/Movie.mkv?token=secret#part"
    assertEquals("https://media.example/Movie.mkv", PortableIds.portableId(url))
    assertEquals("file|https://media.example/Movie.mkv", PortableIds.portableId("file|$url"))
    assertEquals(
      "folder|http://media.example:8080/a%20b/|movie",
      PortableIds.portableId("folder|http://u@media.example:8080/a%20b/|movie"),
    )
    assertEquals("movie|dune|2021", PortableIds.portableId("movie|dune|2021"))
    assertThrows(ArchiveException::class.java) {
      PortableIds.portableIds(setOf("http://h/a?t=1", "http://h/a?t=2"))
    }
    assertThrows(ArchiveException::class.java) {
      PortableIds.portableMap(mapOf("http://h/a?t=1" to 1, "http://h/a" to 2))
    }
  }

  @Test
  fun lengthLimitsCountGraphemeClustersAsSwiftDoes() {
    // One Swift character, but four code points and seven UTF-16 units.
    val technologist = "\uD83D\uDC69\uD83C\uDFFD\u200D\uD83D\uDCBB"
    val archive = read(export)
    fun withNote(note: String) =
      ArchiveReader.write(
        archive.copy(personal = archive.personal.copy(notes = mapOf("movie|dune|2021" to note))))
    ArchiveReader.read(withNote(technologist.repeat(1_300)))
    ArchiveReader.read(withNote(technologist.repeat(5_000)))
    assertThrows(ArchiveException::class.java) { ArchiveReader.read(withNote(technologist.repeat(5_001))) }
  }

  @Test
  fun sourceUrlsFoundationRejectsAreRejected() {
    val bad = export.replace("http:\\/\\/media.local\\/\" } ]", "http:\\/\\/[bad\\/path\" } ]")
    assertTrue(bad != export)
    assertThrows(ArchiveException::class.java) { read(bad) }
    assertThrows(ArchiveException::class.java) { PortableIds.portableId("file|http://[bad/path") }
    assertEquals(
      "file|http://xn--mnich-kva.example/a.mkv",
      PortableIds.portableId("file|http://münich.example/a.mkv?t=1"),
    )
  }

  @Test fun nonUuidCollectionIdsAreReplacedTheSameWayEachTime() {
    val secret = "http://user:hunter2@nas.invalid/list?token=abc"
    val real = "0e7c2f52-9c2b-4b8e-9c2a-6a1f0b1c2d3e"
    val data = EntertainmentPersonalData(
      collections = listOf(
        EntertainmentCollection(secret, "One"), EntertainmentCollection(real, "Two"), EntertainmentCollection("1-1-1-1-1", "Three"),
      ),
    )
    val ids = CollectionIds.repair(data).collections.map { it.id }
    assertEquals(real, ids[1])
    ids.forEach { assertEquals(36, it.length) }
    assertEquals(3, ids.map { it.lowercase() }.toSet().size)
    assertEquals(ids, CollectionIds.repair(data).collections.map { it.id })
  }

  @Test fun textKeepsPlainLinksAndLosesSecrets() {
    assertEquals("see https://example.invalid/a b", PortableIds.portableText("see https://example.invalid/a b"))
    assertEquals("see http://h/a?t=1 now", PortableIds.portableText("see http://u:p@h/a?t=1 now"))
    assertEquals("https://youtube.com/watch?v=abc#t=1", PortableIds.portableText("https://youtube.com/watch?v=abc#t=1"))
    assertEquals("http://[bad/path", PortableIds.portableText("http://[bad/path"))
    assertEquals("[link removed]", PortableIds.portableText("http://u:p@[bad/path"))
  }

  @Test
  fun smartCollectionsWithOneIdInTwoSpellingsAreRefused() {
    val rule = """"pinnedToHome":true,"rules":[{"field":"quality","op":"is","value":"2160p"}]"""
    fun archive(second: String) = """{"schemaVersion":1,"sources":[],"personal":{"schemaVersion":1,"watchlist":[],"watched":[],"collections":[],
      "followed":[],"knownEpisodeIDs":[],"matchCorrections":{},"history":{},"preferences":{"notifications":false},"smartCollections":[
      {"id":"5A1B0000-0000-4000-8000-00000000000A","name":"A",$rule},{"id":"$second","name":"B",$rule}]}}"""
    assertEquals(2, ArchiveReader.read(archive("5a1b0000-0000-4000-8000-00000000000b").toByteArray()).personal.smartCollections!!.size)
    org.junit.Assert.assertThrows(ArchiveException::class.java) { ArchiveReader.read(archive("5a1b0000-0000-4000-8000-00000000000a").toByteArray()) }
  }
}
