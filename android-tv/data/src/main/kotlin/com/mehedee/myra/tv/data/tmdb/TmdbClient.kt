package com.mehedee.myra.tv.data.tmdb

import com.mehedee.myra.tv.data.dataJson
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * A TMDB request failed. [status] is the HTTP status (200 for an answer that could not be read).
 * [retryAfterMillis] is how long TMDB asked to wait (HTTP 429), else 0.
 */
class TmdbException(message: String, val status: Int, val retryAfterMillis: Long = 0) : IOException(message)

@Serializable internal data class SearchResponse(val results: List<Item> = emptyList())

/** One entry of a TMDB list of films or series. */
@Serializable
internal data class ListItem(
  val id: Int,
  val title: String? = null,
  val name: String? = null,
  @SerialName("original_title") val originalTitle: String? = null,
  @SerialName("original_name") val originalName: String? = null,
  val overview: String? = null,
  @SerialName("poster_path") val posterPath: String? = null,
  @SerialName("backdrop_path") val backdropPath: String? = null,
  @SerialName("vote_average") val voteAverage: Double? = null,
  @SerialName("vote_count") val voteCount: Int? = null,
  @SerialName("release_date") val releaseDate: String? = null,
  @SerialName("first_air_date") val firstAirDate: String? = null,
  @SerialName("original_language") val originalLanguage: String? = null,
  @SerialName("genre_ids") val genreIds: List<Int>? = null,
)

@Serializable
internal data class ListResponse(
  val results: List<ListItem> = emptyList(),
  @SerialName("total_pages") val totalPages: Int = 0,
)

@Serializable internal data class GenreList(val genres: List<Named> = emptyList())

@Serializable internal data class Genre(val name: String)

@Serializable
internal data class Video(
  val key: String? = null,
  val site: String? = null,
  val type: String? = null,
  val official: Boolean? = null,
)

@Serializable internal data class Videos(val results: List<Video>? = null)

@Serializable
internal data class Person(
  val name: String? = null,
  val character: String? = null,
  val job: String? = null,
  val id: Int? = null,
  val order: Int? = null,
)

@Serializable internal data class Credits(val cast: List<Person>? = null, val crew: List<Person>? = null)

@Serializable
internal data class SeasonSummary(
  @SerialName("season_number") val seasonNumber: Int? = null,
  @SerialName("episode_count") val episodeCount: Int? = null,
)

@Serializable internal data class Named(val id: Int, val name: String? = null)

@Serializable internal data class Ids(val results: List<Named>? = null)

@Serializable internal data class ReleaseDate(val certification: String? = null, val type: Int? = null)

@Serializable
internal data class CountryReleases(
  @SerialName("iso_3166_1") val country: String? = null,
  @SerialName("release_dates") val releases: List<ReleaseDate>? = null,
)

@Serializable internal data class ReleaseDates(val results: List<CountryReleases>? = null)

@Serializable
internal data class ContentRating(@SerialName("iso_3166_1") val country: String? = null, val rating: String? = null)

@Serializable internal data class ContentRatings(val results: List<ContentRating>? = null)

@Serializable
internal data class CollectionSummary(
  val id: Int,
  val name: String? = null,
  @SerialName("poster_path") val posterPath: String? = null,
  @SerialName("backdrop_path") val backdropPath: String? = null,
)

/** A movie answers with "keywords", a series with "results". */
@Serializable internal data class Keywords(val keywords: List<Named>? = null, val results: List<Named>? = null)

@Serializable
internal data class CollectionPartItem(
  val id: Int,
  val title: String? = null,
  val name: String? = null,
  @SerialName("release_date") val releaseDate: String? = null,
  @SerialName("original_language") val originalLanguage: String? = null,
  @SerialName("poster_path") val posterPath: String? = null,
)

@Serializable
internal data class CollectionResponse(
  val id: Int,
  val name: String? = null,
  val overview: String? = null,
  @SerialName("poster_path") val posterPath: String? = null,
  @SerialName("backdrop_path") val backdropPath: String? = null,
  val parts: List<CollectionPartItem> = emptyList(),
)

@Serializable
internal data class Item(
  val id: Int,
  val title: String? = null,
  val name: String? = null,
  val overview: String? = null,
  @SerialName("poster_path") val posterPath: String? = null,
  @SerialName("backdrop_path") val backdropPath: String? = null,
  @SerialName("vote_average") val voteAverage: Double? = null,
  @SerialName("vote_count") val voteCount: Int? = null,
  @SerialName("release_date") val releaseDate: String? = null,
  @SerialName("first_air_date") val firstAirDate: String? = null,
  @SerialName("original_language") val originalLanguage: String? = null,
  val genres: List<Genre>? = null,
  val runtime: Int? = null,
  @SerialName("episode_run_time") val episodeRunTime: List<Int>? = null,
  val videos: Videos? = null,
  val credits: Credits? = null,
  val seasons: List<SeasonSummary>? = null,
  @SerialName("belongs_to_collection") val collection: CollectionSummary? = null,
  @SerialName("production_companies") val companies: List<Named>? = null,
  val keywords: Keywords? = null,
  val tagline: String? = null,
  @SerialName("created_by") val createdBy: List<Named>? = null,
  @SerialName("release_dates") val releaseDates: ReleaseDates? = null,
  @SerialName("content_ratings") val contentRatings: ContentRatings? = null,
  val recommendations: Ids? = null,
  val similar: Ids? = null,
)

@Serializable
internal data class Episode(
  @SerialName("episode_number") val episodeNumber: Int,
  @SerialName("air_date") val airDate: String? = null,
  val name: String? = null,
  val runtime: Int? = null,
  @SerialName("still_path") val stillPath: String? = null,
)

@Serializable internal data class SeasonResponse(val episodes: List<Episode> = emptyList())

/**
 * The TMDB v3 API, a few requests per second, HTTPS only. [baseUrl] changes only in tests.
 * The token is sent in a header and never logged.
 */
class TmdbClient internal constructor(
  private val baseUrl: HttpUrl,
  base: OkHttpClient,
  private val intervalMillis: Long,
  private val clock: () -> Long = System::currentTimeMillis,
) {
  constructor() : this("https://api.themoviedb.org/3/".toHttpUrl(), OkHttpClient(), 300)

  private val client =
    base.newBuilder()
      .followRedirects(false)
      .followSslRedirects(false)
      .cache(null)
      .callTimeout(20, TimeUnit.SECONDS)
      .build()
  private val gate = Mutex()
  private var last = 0L

  /** Wall-clock time until which TMDB asked for no requests (HTTP 429); 0 when it did not. */
  @Volatile private var pausedUntil = 0L

  /** TMDB refused the token of the last request that it answered. */
  private val refused = MutableStateFlow(false)
  val tokenRefused: StateFlow<Boolean> = refused.asStateFlow()

  /** A new token has not been tried yet. */
  fun forgetRefusal() {
    refused.value = false
  }

  /** False when TMDB refuses [token]; null when TMDB could not be asked. */
  suspend fun accepts(token: String): Boolean? = try {
    // This token is not saved yet, so the answer says nothing about the saved one.
    get("configuration", token, JsonObject.serializer(), trial = true)
    true
  } catch (error: TmdbException) {
    if (error.status == 401) false else null
  } catch (_: IOException) {
    null
  }

  /** How long every request waits, in milliseconds: the time left of a 429 pause, else 0. */
  fun pausedForMillis(): Long = (pausedUntil - clock()).coerceAtLeast(0)

  /**
   * One request. [idle] is asked again inside the pacing gate, after the wait and just before the
   * request is sent, so playback that starts during the wait stops it: this throws [NotIdleException]
   * and nothing is sent. While TMDB asked for a pause (HTTP 429) every request fails at once with
   * status 429, and nothing is sent. So does an [automatic] request with a token that TMDB refused, with
   * status 401; what the viewer starts may still try.
   */
  internal suspend fun <T> get(
    path: String,
    token: String,
    type: DeserializationStrategy<T>,
    query: Map<String, String> = emptyMap(),
    idle: () -> Boolean = { true },
    automatic: Boolean = false,
    trial: Boolean = false,
  ): T {
    if (token.isEmpty()) throw TmdbException("Add a TMDB API Read Access Token first.", 401)
    val url = baseUrl.newBuilder().addPathSegments(path)
    for ((key, value) in query) url.addQueryParameter(key, value)
    // Only a header-safe token is sent; anything else is reported without echoing it.
    if (token.any { it.code !in 33..126 }) throw TmdbException("The TMDB token is not valid.", 401)
    // TMDB's page shows two secrets. The short "API key" goes into the address, the long token into a header.
    val isKey = API_KEY.matches(token)
    if (isKey) url.addQueryParameter("api_key", token)
    val request =
      Request.Builder().url(url.build())
        .apply { if (!isKey) header("Authorization", "Bearer $token") }
        .header("Accept", "application/json")
        .build()
    return gate.withLock {
      pausedError()?.let { throw it }
      val wait = intervalMillis - (System.nanoTime() / 1_000_000 - last)
      if (wait in 1..intervalMillis) delay(wait)
      pausedError()?.let { throw it }
      if (!idle()) throw NotIdleException()
      if (automatic && refused.value) throw TmdbException(REFUSED, 401)
      try {
        runInterruptible(Dispatchers.IO) {
          client.newCall(request).execute().use { response ->
            if (response.code == 429) {
              val pause = retryAfter(response.header("Retry-After"), response.headers.getDate("Retry-After"))
              pausedUntil = clock() + pause
              throw TmdbException("TMDB asked to slow down (HTTP 429).", 429, pause)
            }
            if (!trial) refused.value = response.code == 401
            if (response.code == 401) throw TmdbException(REFUSED, 401)
            if (!response.isSuccessful) throw unavailable(response.code)
            val source = response.body?.source() ?: throw unavailable(response.code)
            if (source.request(MAXIMUM_BYTES + 1L)) throw unavailable(response.code)
            try {
              dataJson.decodeFromString(type, source.buffer.readUtf8())
            } catch (_: IllegalArgumentException) {
              throw unavailable(response.code)
            }
          }
        }
      } finally {
        last = System.nanoTime() / 1_000_000
      }
    }
  }

  private fun pausedError(): TmdbException? {
    val left = pausedForMillis()
    return if (left > 0) TmdbException("TMDB asked to slow down (HTTP 429).", 429, left) else null
  }

  /** Seconds or an HTTP date; 30 seconds without a usable value, and never more than an hour. */
  private fun retryAfter(text: String?, date: java.util.Date?): Long {
    val millis = text?.trim()?.toLongOrNull()?.times(1000) ?: date?.let { it.time - clock() } ?: DEFAULT_PAUSE
    return millis.coerceIn(1_000, MAXIMUM_PAUSE)
  }

  private fun unavailable(status: Int) =
    TmdbException("TMDB is unavailable or returned an invalid response (HTTP $status).", status)

  private companion object {
    val API_KEY = Regex("[0-9a-fA-F]{32}")
    const val REFUSED = "TMDB refused the saved token (HTTP 401). Save a new one in Settings, Metadata."
    const val MAXIMUM_BYTES = 3_000_000
    const val DEFAULT_PAUSE = 30_000L
    const val MAXIMUM_PAUSE = 3_600_000L
  }
}
