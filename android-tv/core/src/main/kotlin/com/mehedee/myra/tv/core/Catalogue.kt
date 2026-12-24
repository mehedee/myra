package com.mehedee.myra.tv.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class Kind {
  @SerialName("movie") MOVIE,
  @SerialName("series") SERIES;

  /** The Swift raw value, used in title IDs. */
  val id: String get() = name.lowercase()
}

/** What TMDB knows about one episode. [still] is an image path such as "/abc.jpg". */
data class EpisodeInfo(
  val name: String? = null,
  val minutes: Int? = null,
  val still: String? = null,
  val airDate: String? = null,
) {
  val stillUrl: String? get() = still?.let { "https://image.tmdb.org/t/p/w300$it" }
}

data class Credit(val name: String, val role: String)

/** A TMDB keyword. */
@Serializable data class Keyword(val id: Int, val name: String = "")

/** A TMDB person who directed a film or created a series. */
@Serializable data class Director(val id: Int, val name: String = "")

/** One of the leading actors. */
@Serializable data class CastMember(val id: Int, val name: String = "", val character: String = "")

/** The trailer launch contract of Discovery v2: only a well formed YouTube key leaves the app. */
object Trailers {
  private val keyPattern = Regex("[A-Za-z0-9_-]{6,20}")
  private const val WEB = "https://www.youtube.com/watch?v="

  fun validKey(key: String?): String? = key?.takeIf(keyPattern::matches)

  fun webUrl(key: String): String? = validKey(key)?.let { WEB + it }

  /** The link the YouTube app for Android TV opens. */
  fun appUri(key: String): String? = validKey(key)?.let { "vnd.youtube:$it" }

  /** The stored key; a record from before Discovery v2 has it only inside its web link. */
  fun key(metadata: Metadata): String? =
    validKey(metadata.trailerKey) ?: validKey(metadata.trailerUrl?.takeIf { it.startsWith(WEB) }?.removePrefix(WEB))
}

data class Metadata(
  val providerId: Int,
  val title: String,
  val overview: String,
  val posterUrl: String? = null,
  val rating: Double = 0.0,
  val voteCount: Int = 0,
  val releaseDate: String? = null,
  val genres: List<String> = emptyList(),
  val language: String = "",
  val runtimeMinutes: Int? = null,
  val episodeReleaseDates: Map<String, String>? = null,
  val backdropUrl: String? = null,
  val credits: List<Credit>? = null,
  val trailerUrl: String? = null,
  /** Keyed by season number. */
  val seasonCounts: Map<String, Int>? = null,
  /** Keyed "season|episode". */
  val episodes: Map<String, EpisodeInfo>? = null,
  /** Collection, companies and keywords from TMDB, for franchises. Null before they were fetched. */
  val franchise: com.mehedee.myra.tv.core.franchise.FranchiseFacts? = null,
  val tagline: String? = null,
  /** US age rating, such as "PG-13" or "TV-MA". */
  val certification: String? = null,
  val keywords: List<Keyword> = emptyList(),
  val directors: List<Director> = emptyList(),
  val cast: List<CastMember> = emptyList(),
  val trailerKey: String? = null,
  val tmdbRecommendationIds: List<Int> = emptyList(),
  val tmdbSimilarIds: List<Int> = emptyList(),
) {
  val openableTrailerUrl: String?
    get() = trailerUrl?.takeIf { MediaUrl.parse(it)?.scheme?.lowercase() in listOf("http", "https") }
}

/** A video file found in a source (Swift `GlobalSearchResult`). */
data class MediaFile(
  val sourceId: String,
  val sourceName: String,
  val sourceRoot: String,
  val entry: DirectoryEntry,
  val relativePath: String,
  val artworkUrl: String? = null,
)

/** One release of a title. Times are epoch milliseconds. */
data class Version(
  val media: MediaFile,
  val firstDiscovered: Long = 0,
  val progressSeconds: Double = 0.0,
  val duration: Double = 0.0,
  val lastPlayed: Long? = null,
  val season: Int? = null,
  val episode: Int? = null,
) {
  /** The file URL string; playback history is keyed by it. */
  val id: String get() = media.entry.url
  val quality: String get() = qualityTokens(media.entry.name).joinToString(" · ")

  companion object {
    val qualityTokenList =
      listOf("2160p", "1080p", "720p", "480p", "4K", "BluRay", "WEB-DL", "WEBRip", "HDR", "x265", "x264")

    /** Release tokens present in a file name, in a fixed order. */
    fun qualityTokens(name: String): List<String> {
      val lowercased = name.lowercase()
      return qualityTokenList.filter { lowercased.contains(it.lowercase()) }
    }
  }
}

data class Title(
  /** The grouping key. Watchlist, watched, ratings and notes are keyed by it. */
  val id: String,
  val name: String,
  val year: String? = null,
  val kind: Kind,
  val versions: List<Version>,
  val metadata: Metadata? = null,
) {
  val firstDiscovered: Long get() = versions.minOfOrNull { it.firstDiscovered } ?: Long.MIN_VALUE
  val latestDiscovered: Long get() = versions.maxOfOrNull { it.firstDiscovered } ?: Long.MIN_VALUE
  /** TMDB's title; else the parsed name, with a number that is no year put back ("Blade Runner 2049"). */
  val displayName: String
    get() = metadata?.title ?: year?.takeIf { com.mehedee.myra.tv.core.home.TitleYears.valid(it) == null }?.let { "$name $it" } ?: name
  val posterUrl: String? get() = metadata?.posterUrl ?: versions.firstOrNull()?.media?.artworkUrl
  val latestReleaseDate: String?
    get() = if (kind == Kind.SERIES) metadata?.episodeReleaseDates?.values?.maxOrNull() else metadata?.releaseDate

  fun metadataCacheKey(providerId: Int? = null): String =
    metadataCacheKey(id, versions.map { it.season to it.episode }, providerId)

  /** Never jumps back to an older episode when the latest one has finished. */
  val resumeVersion: Version?
    get() {
      val latest = versions.filter { it.lastPlayed != null }.maxByOrNull { it.lastPlayed!! } ?: return null
      return latest.takeIf {
        it.progressSeconds >= 5 && (it.duration == 0.0 || it.duration > it.progressSeconds + 10)
      }
    }

  companion object {
    /** The key of a stored lookup: it changes when the title gets other episodes or another match. */
    fun metadataCacheKey(id: String, episodes: List<Pair<Int?, Int?>>, providerId: Int? = null): String {
      val list = episodes.mapNotNull { (season, episode) -> if (season == null || episode == null) null else "$season:$episode" }
      return "tmdb|$id|${providerId ?: 0}|${list.toSortedSet().joinToString(",")}"
    }
  }
}
