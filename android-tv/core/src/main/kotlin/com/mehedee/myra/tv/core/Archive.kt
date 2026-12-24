package com.mehedee.myra.tv.core

import com.mehedee.myra.tv.core.home.HomeShelves
import java.time.ZoneId
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Required
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/*
 * Myra for macOS export, schema 1. Fields marked @Required are required by the Swift decoder and
 * are always written; nullable fields are Swift optionals and are omitted when null. Swift sets
 * are JSON arrays.
 */

/** Foundation's default `Date` encoding: seconds since 2001-01-01T00:00:00Z. */
@JvmInline
@Serializable
value class AppleDate(val secondsSinceReference: Double) {
  val epochMillis: Long get() = Math.round((secondsSinceReference + REFERENCE) * 1000)

  companion object {
    private const val REFERENCE = 978_307_200.0
    fun ofEpochMillis(millis: Long) = AppleDate(millis / 1000.0 - REFERENCE)
  }
}

@Serializable
data class EntertainmentArchive(
  @Required val schemaVersion: Int = 1,
  val personal: EntertainmentPersonalData,
  val sources: List<EntertainmentSource>,
  val appPreferences: AppPreferences? = null,
  val playerState: PlayerPersonalState? = null,
)

@Serializable data class EntertainmentSource(val id: String, val name: String, val url: String)

@Serializable
data class AppPreferences(
  val theme: String,
  val concurrentDownloads: Int,
  val connectionsPerFile: Int,
  val splitCount: Int,
  val retryCount: Int,
  val speedLimit: String,
  val previousDownloadDirectory: String? = null,
)

@Serializable data class SkipRange(val start: Double, val end: Double)

@Serializable data class SkipMarkers(val intro: SkipRange? = null, val outro: SkipRange? = null)

@Serializable
data class PlayerPersonalState(
  @Required val speed: Float = 1f,
  @Required val audioLanguage: String = "en",
  @Required val subtitleLanguage: String = "en",
  @Required val autoplay: Boolean = true,
  @Required val automaticSkipping: Boolean = false,
  /** Keyed as [MarkerKeys] says. */
  @Required val markers: Map<String, SkipMarkers> = emptyMap(),
  /** Milliseconds, keyed by title. */
  val subtitleSync: Map<String, Int>? = null,
)

@Serializable
data class EntertainmentPersonalData(
  @Required val schemaVersion: Int = 1,
  @Required val watchlist: Set<String> = emptySet(),
  @Required val watched: Set<String> = emptySet(),
  @Required val collections: List<EntertainmentCollection> = emptyList(),
  @Required val followed: Set<String> = emptySet(),
  @Required val knownEpisodeIDs: Set<String> = emptySet(),
  /** Keyed by file URL. */
  @Required val matchCorrections: Map<String, MatchCorrection> = emptyMap(),
  @Required val preferences: EntertainmentPreferences = EntertainmentPreferences(),
  /** Keyed by file URL. */
  @Required val history: Map<String, PlaybackRecord> = emptyMap(),
  val recommendationFeedback: RecommendationFeedback? = null,
  val homeCategories: HomeCategoryPreferences? = null,
  val ratings: Map<String, Int>? = null,
  val notes: Map<String, String>? = null,
  val smartCollections: List<SmartCollection>? = null,
  val titleQualities: Map<String, String>? = null,
  val identityVersion: Int? = null,
  /**
   * Discovery v2 thumbs, keyed by title ID: "down", "up" or "love". Older apps ignore the member.
   * See `effectiveThumbs` for how it relates to [recommendationFeedback] and [ratings].
   */
  val thumbs: Map<String, String>? = null,
)

@Serializable
data class EntertainmentCollection(
  val id: String,
  val name: String,
  @Required val titleIDs: Set<String> = emptySet(),
)

@Serializable
data class EntertainmentPreferences(
  @Required val notifications: Boolean = false,
  val preferredQuality: String? = null,
)

@Serializable
data class MatchCorrection(
  val title: String,
  val year: String? = null,
  val kind: Kind,
  val providerID: Int? = null,
)

@Serializable data class PlaybackRecord(val seconds: Double, val duration: Double, val updated: AppleDate)

@Serializable
data class RecommendationFeedback(
  @Required val liked: Set<String> = emptySet(),
  @Required val disliked: Set<String> = emptySet(),
  /**
   * "Not tonight" dismissals; each lasts [DISMISSAL_SECONDS], and at least until the next 5 in the
   * morning.
   */
  @Required val dismissed: Map<String, AppleDate> = emptyMap(),
) {
  fun activeDismissals(atEpochMillis: Long, zone: ZoneId = ZoneId.systemDefault()): Set<String> =
    dismissed.filterValues {
      atEpochMillis - it.epochMillis < DISMISSAL_SECONDS * 1000 ||
        atEpochMillis < HomeShelves.nextRollover(it.epochMillis, zone)
    }.keys

  companion object {
    const val DISMISSAL_SECONDS = 18 * 3600L
  }
}

@Serializable(with = HomeCategoryPreferencesSerializer::class)
data class HomeCategoryPreferences(
  val version: Int = 1,
  val order: List<String> = emptyList(),
  val hidden: Set<String> = emptySet(),
  val pinned: Set<String> = emptySet(),
  val hiddenSections: Set<String>? = null,
  val sectionOrder: List<String>? = null,
)

/** Like the Swift decoder, a missing or mistyped field falls back to its default. */
internal object HomeCategoryPreferencesSerializer : KSerializer<HomeCategoryPreferences> {
  @Serializable
  private data class Wire(
    val version: Int,
    val order: List<String>,
    val hidden: Set<String>,
    val pinned: Set<String>,
    val hiddenSections: Set<String>? = null,
    val sectionOrder: List<String>? = null,
  )

  override val descriptor: SerialDescriptor = Wire.serializer().descriptor

  override fun serialize(encoder: Encoder, value: HomeCategoryPreferences) =
    encoder.encodeSerializableValue(
      Wire.serializer(),
      Wire(value.version, value.order, value.hidden, value.pinned, value.hiddenSections, value.sectionOrder),
    )

  override fun deserialize(decoder: Decoder): HomeCategoryPreferences {
    val json = (decoder as JsonDecoder).decodeJsonElement() as JsonObject
    return HomeCategoryPreferences(
      version = (json["version"] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull ?: 1,
      order = strings(json["order"]) ?: emptyList(),
      hidden = strings(json["hidden"])?.toSet() ?: emptySet(),
      pinned = strings(json["pinned"])?.toSet() ?: emptySet(),
      hiddenSections = strings(json["hiddenSections"])?.toSet(),
      sectionOrder = strings(json["sectionOrder"]),
    )
  }

  private fun strings(element: JsonElement?): List<String>? {
    val array = element as? JsonArray ?: return null
    return array.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return null }
  }
}

@Serializable
enum class SmartField(val numeric: Boolean = false) {
  @SerialName("kind") KIND,
  @SerialName("quality") QUALITY,
  @SerialName("watched") WATCHED,
  @SerialName("language") LANGUAGE,
  @SerialName("genre") GENRE,
  @SerialName("runtime") RUNTIME(true),
  @SerialName("rating") RATING(true),
  @SerialName("added") ADDED(true);

  val operators: List<SmartOperator>
    get() = when (this) {
      KIND, QUALITY, LANGUAGE, GENRE -> listOf(SmartOperator.IS, SmartOperator.IS_NOT)
      WATCHED -> listOf(SmartOperator.IS)
      RUNTIME -> listOf(SmartOperator.UNDER, SmartOperator.AT_LEAST)
      RATING -> listOf(SmartOperator.AT_LEAST)
      ADDED -> listOf(SmartOperator.WITHIN)
    }
}

@Serializable
enum class SmartOperator {
  @SerialName("is") IS,
  @SerialName("isNot") IS_NOT,
  @SerialName("under") UNDER,
  @SerialName("atLeast") AT_LEAST,
  @SerialName("within") WITHIN,
}

@Serializable
data class SmartRule(val field: SmartField, val op: SmartOperator, val value: String) {
  val isValid: Boolean
    get() {
      val trimmed = value.trimSpaces()
      if (op !in this@SmartRule.field.operators || trimmed.isEmpty() || trimmed.codePointCount(0, trimmed.length) > 80) return false
      return !this@SmartRule.field.numeric || trimmed.toDoubleOrNull() != null
    }
}

@Serializable
data class SmartCollection(
  val id: String,
  val name: String,
  val rules: List<SmartRule>,
  val pinnedToHome: Boolean,
) {
  val isValid: Boolean
    get() {
      val trimmed = name.trimSpaces()
      return trimmed.isNotEmpty() && trimmed.codePointCount(0, trimmed.length) <= 200 &&
        rules.size in 1..10 && rules.all { it.isValid }
    }
}
