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

  fun metadataCacheKey(providerId: Int? = null): String {
    val episodes = versions.mapNotNull { v ->
      if (v.season == null || v.episode == null) null else "${v.season}:${v.episode}"
    }.toSortedSet().joinToString(",")
    return "tmdb|$id|${providerId ?: 0}|$episodes"
  }

  /** Never jumps back to an older episode when the latest one has finished. */
  val resumeVersion: Version?
    get() {
      val latest = versions.filter { it.lastPlayed != null }.maxByOrNull { it.lastPlayed!! } ?: return null
      return latest.takeIf {
        it.progressSeconds >= 5 && (it.duration == 0.0 || it.duration > it.progressSeconds + 10)
      }
    }
}
