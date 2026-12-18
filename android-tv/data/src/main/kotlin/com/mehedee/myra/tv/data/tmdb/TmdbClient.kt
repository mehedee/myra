package com.mehedee.myra.tv.data.tmdb

import com.mehedee.myra.tv.data.dataJson
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

class TmdbException(message: String, val status: Int) : IOException(message)

@Serializable internal data class SearchResponse(val results: List<Item> = emptyList())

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
internal data class Person(val name: String? = null, val character: String? = null, val job: String? = null)

@Serializable internal data class Credits(val cast: List<Person>? = null, val crew: List<Person>? = null)

@Serializable
internal data class SeasonSummary(
  @SerialName("season_number") val seasonNumber: Int? = null,
  @SerialName("episode_count") val episodeCount: Int? = null,
)

@Serializable internal data class Named(val id: Int)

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

  internal suspend fun <T> get(
    path: String,
    token: String,
    type: DeserializationStrategy<T>,
    query: Map<String, String> = emptyMap(),
  ): T {
    if (token.isEmpty()) throw TmdbException("Add a TMDB API Read Access Token first.", 401)
    val url = baseUrl.newBuilder().addPathSegments(path)
    for ((key, value) in query) url.addQueryParameter(key, value)
    // Only a header-safe token is sent; anything else is reported without echoing it.
    if (token.any { it.code !in 33..126 }) throw TmdbException("The TMDB token is not valid.", 401)
    val request =
      Request.Builder().url(url.build())
        .header("Authorization", "Bearer $token")
        .header("Accept", "application/json")
        .build()
    return gate.withLock {
      val wait = intervalMillis - (System.nanoTime() / 1_000_000 - last)
      if (wait in 1..intervalMillis) delay(wait)
      try {
        runInterruptible(Dispatchers.IO) {
          client.newCall(request).execute().use { response ->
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

  private fun unavailable(status: Int) =
    TmdbException("TMDB is unavailable or returned an invalid response (HTTP $status).", status)

  private companion object {
    const val MAXIMUM_BYTES = 3_000_000
  }
}
