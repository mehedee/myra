package com.mehedee.myra.tv.core.recommend

import com.mehedee.myra.tv.core.CastMember
import com.mehedee.myra.tv.core.DirectoryEntry
import com.mehedee.myra.tv.core.Director
import com.mehedee.myra.tv.core.EntertainmentPersonalData
import com.mehedee.myra.tv.core.EntryKind
import com.mehedee.myra.tv.core.Keyword
import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.core.MediaFile
import com.mehedee.myra.tv.core.Metadata
import com.mehedee.myra.tv.core.Title
import com.mehedee.myra.tv.core.Trailers
import com.mehedee.myra.tv.core.Version
import com.mehedee.myra.tv.core.home.RecordReader
import com.mehedee.myra.tv.core.home.RecordWriter
import com.mehedee.myra.tv.core.home.TitleRecord
import com.mehedee.myra.tv.core.home.TitleRecordFactory
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.time.Instant
import java.time.ZoneId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Test

/** Every case of `discovery-v2/cases.json`, which `docs/discovery-v2/reference.py` computes. */
class DiscoveryGoldenTest {
  private fun load(name: String): JsonObject =
    Json.parseToJsonElement(javaClass.getResource("/discovery-v2/$name.json")!!.readText()).jsonObject

  private fun JsonElement.field(key: String): JsonElement? = jsonObject[key]?.takeUnless { it is JsonNull }
  private fun JsonElement.text(key: String): String? = field(key)?.jsonPrimitive?.content
  private fun JsonElement.number(key: String): Int? = field(key)?.jsonPrimitive?.int
  private fun JsonElement.list(key: String): List<JsonElement> = field(key)?.jsonArray.orEmpty()
  private fun JsonElement.strings(key: String): List<String> = list(key).map { it.jsonPrimitive.content }

  private val library = load("library")
  private val state = load("personal")
  private val cases = load("cases")
  private val now = Instant.parse(state.text("now")).toEpochMilli()
  private val zone = ZoneId.of(state.text("timeZone")!!)

  private val personal: EntertainmentPersonalData = run {
    // The archive stores dates as seconds since 2001; the fixtures write ISO instants.
    val feedback = state.getValue("recommendationFeedback").jsonObject
    val dismissed = JsonObject(
      feedback.getValue("dismissed").jsonObject.mapValues {
        JsonPrimitive(Instant.parse(it.value.jsonPrimitive.content).epochSecond - 978_307_200)
      },
    )
    val members = state.filterKeys { it in setOf("watched", "thumbs", "ratings", "notes") } + mapOf(
      "recommendationFeedback" to JsonObject(feedback + ("dismissed" to dismissed)),
      "schemaVersion" to JsonPrimitive(1),
      "watchlist" to JsonArray(emptyList()),
      "collections" to JsonArray(emptyList()),
      "followed" to JsonArray(emptyList()),
      "knownEpisodeIDs" to JsonArray(emptyList()),
      "matchCorrections" to JsonObject(emptyMap()),
      "preferences" to Json.parseToJsonElement("""{"notifications":false}"""),
      "history" to JsonObject(emptyMap()),
    )
    Json.decodeFromJsonElement(JsonObject(members))
  }

  private fun metadata(value: JsonElement): Metadata {
    val key = value.text("trailerKey")
    return Metadata(
      providerId = value.number("tmdbId")!!,
      title = value.text("title")!!,
      overview = value.text("overview").orEmpty(),
      rating = value.field("rating")!!.jsonPrimitive.double,
      voteCount = value.number("voteCount")!!,
      releaseDate = value.text("releaseDate"),
      genres = value.strings("genres"),
      language = value.text("language").orEmpty(),
      runtimeMinutes = value.number("runtimeMinutes"),
      trailerUrl = key?.let(Trailers::webUrl),
      tagline = value.text("tagline"),
      certification = value.text("certification"),
      keywords = value.list("keywords").map { Keyword(it.number("id")!!, it.text("name")!!) },
      directors = value.list("directors").map { Director(it.number("id")!!, it.text("name")!!) },
      cast = value.list("cast").map { CastMember(it.number("id")!!, it.text("name")!!, it.text("character").orEmpty()) },
      trailerKey = key,
      tmdbRecommendationIds = value.list("tmdbRecommendationIds").map { it.jsonPrimitive.int },
      tmdbSimilarIds = value.list("tmdbSimilarIds").map { it.jsonPrimitive.int },
    )
  }

  /** Titles as the database hands them out, with the playback record on the first release. */
  private val titles: List<Title> = library.list("titles").map { title ->
    val id = title.text("id")!!
    val history = state.list("history").firstOrNull { it.text("titleId") == id }
    val added = Instant.parse(title.text("addedAt")).toEpochMilli()
    val versions = title.list("versions").mapIndexed { index, version ->
      val quality = version.text("quality")!!
      val name = "$id.$index.$quality.mkv"
      Version(
        MediaFile(
          "source", version.text("source")!!, "http://library.test/",
          DirectoryEntry(name, "http://library.test/$name", EntryKind.FILE), name,
        ),
        firstDiscovered = added,
        // Unlike the Mac, the TV does not learn from a film that was only tried. The one such film of the
        // fixtures counts as a quarter seen here, so that every number is still compared.
        progressSeconds = history?.takeIf { index == 0 }?.let {
          maxOf(it.field("seconds")!!.jsonPrimitive.double, it.field("duration")!!.jsonPrimitive.double / 4)
        } ?: 0.0,
        duration = history?.takeIf { index == 0 }?.field("duration")?.jsonPrimitive?.double ?: 0.0,
        lastPlayed = history?.takeIf { index == 0 }?.let { Instant.parse(it.text("updated")).toEpochMilli() },
      )
    }
    Title(
      id, title.text("name")!!, null, if (title.text("kind") == "series") Kind.SERIES else Kind.MOVIE,
      versions, title.field("metadata")?.let(::metadata),
    )
  }

  private val records: List<TitleRecord> = TitleRecordFactory().let { factory -> titles.map { factory.record(it) } }
  private val discovery = Discovery(records, personal, now, zone = zone)
  private fun record(id: String) = records.first { it.id == id }

  private fun close(label: String, expected: Double, actual: Double) = assertEquals(label, expected, actual, TOLERANCE)

  @Test fun thumbsDismissalsAndExclusions() {
    val expected = cases.getValue("effectiveThumbs").jsonObject.mapValues { it.value.jsonPrimitive.content }
    assertEquals(expected, records.mapNotNull { r -> discovery.thumb(r.id)?.let { r.id to it.value } }.toMap())
    assertEquals(expected, personal.effectiveThumbs().mapValues { it.value.value })
    assertEquals(cases.strings("activeDismissals"), discovery.dismissed.sorted())
    assertEquals(cases.strings("effectiveWatched"), discovery.watched.sorted())
    assertEquals(cases.strings("excluded"), records.filter(discovery::isExcluded).map { it.id }.sorted())
  }

  @Test fun tasteProfileAndAffinity() {
    val expected = cases.getValue("tasteProfile").jsonObject
    val actual = discovery.affinities()
    assertEquals(expected.keys.sorted(), actual.keys.sorted())
    for ((key, value) in expected) close(key, value.jsonPrimitive.double, actual.getValue(key))
    for (case in cases.list("tasteAffinity")) {
      val id = case.text("id")!!
      close(id, case.field("value")!!.jsonPrimitive.double, discovery.taste(record(id)))
    }
  }

  @Test fun similarity() {
    for (case in cases.list("similarity")) {
      val a = case.text("a")!!
      val b = case.text("b")!!
      close("$a $b", case.field("value")!!.jsonPrimitive.double, Discovery.similarity(record(a), record(b)))
    }
  }

  @Test fun personalScoreAndMatch() {
    val expected = cases.list("personalScore")
    assertEquals(records.size, expected.size)
    for (case in expected) {
      val id = case.text("id")!!
      close(id, case.field("score")!!.jsonPrimitive.double, discovery.personalScore(record(id)))
      assertEquals(id, case.number("match"), discovery.match(record(id)))
    }
  }

  @Test fun seedsAndRows() {
    assertEquals(cases.strings("seeds"), discovery.seeds())
    for (case in cases.list("rows")) {
      val expected = case.list("rows").map { row ->
        DiscoveryRow(
          row.text("id")!!, row.text("title")!!,
          row.list("items").map { DiscoveryItem(it.text("id")!!, it.number("match")!!, it.text("reason")!!) },
        )
      }
      assertEquals(expected, discovery.rows(case.number("rowLength")!!, case.number("minRowItems")!!))
    }
  }

  @Test fun moreLikeThis() {
    for (case in cases.list("moreLikeThis")) {
      val id = case.text("id")!!
      assertEquals(id, case.strings("items"), discovery.moreLikeThis(record(id)))
    }
  }

  @Test fun moodPicks() {
    for (case in cases.list("moodPicks")) {
      val context = MyraViewingContext.of(
        personal, now, zone, MyraMood.fromId(case.text("mood")!!), case.field("seed")!!.jsonPrimitive.long,
      ).copy(availableMinutes = case.number("availableMinutes"), jitter = false)
      val actual = MyraRecommender.recommend(records, personal, context)
      val expected = case.list("items")
      assertEquals(expected.map { it.text("id") }, actual.map { it.id })
      expected.forEachIndexed { i, item -> close(actual[i].id, item.field("score")!!.jsonPrimitive.double, actual[i].score) }
    }
  }

  private fun ids(records: List<TitleRecord>, key: String, reverse: Boolean) = records
    .sortedWith(discovery.comparator(DiscoverySort.fromId(key)!!, reverse, personal.ratings.orEmpty()))
    .map { it.id }

  @Test fun sorts() {
    for (case in cases.list("sorts")) {
      val key = case.text("key")!!
      val reverse = case.field("reverse")!!.jsonPrimitive.boolean
      assertEquals("$key $reverse", case.strings("ids"), ids(records, key, reverse))
    }
  }

  @Test fun filters() {
    for (case in cases.list("filters")) {
      val f = case.field("filter")!!
      val filter = DiscoveryFilter(
        kinds = f.strings("kind").map { if (it == "series") Kind.SERIES else Kind.MOVIE }.toSet(),
        genres = f.strings("genre").toSet(),
        languages = f.strings("language").toSet(),
        yearFrom = f.number("yearFrom"),
        yearTo = f.number("yearTo"),
        qualities = f.strings("quality").toSet(),
        sources = f.strings("source").toSet(),
        runtimeMin = f.number("runtimeMin"),
        runtimeMax = f.number("runtimeMax"),
        minRating = f.field("minRating")?.jsonPrimitive?.double,
        unwatchedOnly = f.field("unwatchedOnly")?.jsonPrimitive?.boolean == true,
      )
      assertEquals(case.text("name"), case.strings("ids"), ids(discovery.filtered(filter), case.text("sort")!!, false))
    }
  }

  @Test fun jitterVectors() {
    for (case in cases.list("jitterVectors")) {
      assertEquals(
        case.field("value")!!.jsonPrimitive.long,
        Discovery.jitter(case.text("id")!!, case.field("seed")!!.jsonPrimitive.long),
      )
    }
  }

  @Test fun trailerUrls() {
    for (case in cases.list("trailerUrls")) {
      val metadata = titles.first { it.id == case.text("id") }.metadata!!
      val key = Trailers.key(metadata)!!
      assertEquals(case.text("web"), Trailers.webUrl(key))
      assertEquals(case.text("android"), Trailers.appUri(key))
      // A record from before Discovery v2 has the key only in its link.
      assertEquals(key, Trailers.key(metadata.copy(trailerKey = null)))
    }
  }

  /** The saved catalogue keeps every field Discovery reads. */
  @Test fun savedRecordsGiveTheSameRows() {
    val bytes = ByteArrayOutputStream()
    DataOutputStream(bytes).use { out -> RecordWriter(out).let { writer -> records.forEach(writer::record) } }
    val reader = RecordReader(DataInputStream(ByteArrayInputStream(bytes.toByteArray())))
    val saved = records.map { reader.record() }
    assertEquals(records, saved)
    assertEquals(discovery.rows(), Discovery(saved, personal, now, zone = zone).rows())
  }

  /** Every top level member of the cases has a test above; a new one must get one too. */
  @Test fun everyCaseIsCovered() {
    assertEquals(
      setOf(
        "fixtureVersion", "now", "timeZone", "jitter", "tolerance", "effectiveThumbs", "activeDismissals",
        "effectiveWatched", "excluded", "tasteProfile", "tasteAffinity", "similarity", "personalScore", "seeds",
        "rows", "moreLikeThis", "moodPicks", "sorts", "filters", "jitterVectors", "trailerUrls",
      ),
      cases.keys,
    )
  }

  private companion object {
    const val TOLERANCE = 0.00005
  }
}
