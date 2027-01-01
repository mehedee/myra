package com.mehedee.myra.tv.ui.model

import androidx.compose.runtime.Immutable
import androidx.compose.ui.semantics.getOrNull
import com.mehedee.myra.tv.ui.theme.PlaneColour
import kotlinx.coroutines.flow.firstOrNull

/** Plain UI models. They carry display-ready values only. */

/**
 * Artwork reference. [url] is loaded by Coil. When it is null (no metadata match) the UI draws a
 * generated cover in the two colours (ARGB) of the title.
 */
@Immutable
data class Art(val url: String? = null, val startColor: Long, val endColor: Long)

/** The artwork of the title [name]. The generated cover and the plane take their colour from the name. */
fun artOf(name: String, url: String? = null) = Art(url, PlaneColour.fallback(name), PlaneColour.diagonal(name))

enum class TitleKind { Movie, Series }

/** One title in a row or grid. */
@Immutable
data class TitleCard(
  /** Stable title ID (the grouping key, for example `movie|dune|2021`). */
  val id: String,
  val kind: TitleKind,
  val title: String,
  val poster: Art,
  val backdrop: Art,
  val year: Int? = null,
  /** Already formatted: "2h 14m" for a film, "3 seasons" for a series. */
  val lengthLabel: String? = null,
  /** The running time of a film, or of one episode. */
  val minutes: Int? = null,
  /** Best quality token, for example "4K" or "1080p". Known on a title's own page only. */
  val quality: String? = null,
  val watchlisted: Boolean = false,
  val watched: Boolean = false,
  /** Set when playback of this title is in progress. */
  val resume: ResumeInfo? = null,
  val language: String? = null,
  val genre: String? = null,
  val score: String? = null,
)

/** In-progress state of a film or of the next episode of a series. */
@Immutable
data class ResumeInfo(
  /** Version (file) to play. */
  val versionId: String,
  /** 0..1. */
  val progress: Float,
  val remainingMinutes: Int,
  /** "S2 · E5" for a series. */
  val episodeLabel: String? = null,
  val episodeTitle: String? = null,
)

/** One of the folders that the Mac indexes. [down] when its server did not answer last time. */
@Immutable
data class ChannelItem(val id: Long, val name: String, val titles: Int, val down: Boolean = false)

@Immutable
data class HomeFeed(
  val watching: List<TitleCard>, val channels: List<ChannelItem>, val watchlist: List<TitleCard>, val newest: List<TitleCard>,
) {
  /** The best next action: what was left half way, else the newest title. */
  val hero: TitleCard? get() = watching.firstOrNull() ?: newest.firstOrNull()
}

/** One release (file) of a title or episode. */
@Immutable
data class VersionInfo(
  /** File URL string; the playback history key. */
  val id: String,
  /** "4K · HDR · WEB-DL". */
  val label: String,
  /** "14.2 GB · English Movies". */
  val detail: String,
)

@Immutable
data class TitleDetail(
  val card: TitleCard,
  val description: String,
  val genres: List<String>,
  val cast: List<String>,
  val channel: String?,
  /** Best release first. For a series this is empty; releases belong to episodes. */
  val versions: List<VersionInfo>,
  /** Films only: the newest titles of its channel. */
  val more: List<TitleCard> = emptyList(),
  val seasons: List<SeasonInfo> = emptyList(),
  /** By season number. */
  val episodes: Map<Int, List<EpisodeItem>> = emptyMap(),
  /** Series only: files that did not map to an episode. */
  val otherFiles: List<VersionInfo> = emptyList(),
  /** Series only: the in-progress or next unwatched episode. */
  val nextEpisode: EpisodeItem? = null,
)

/** [episodeCount] includes known gaps. */
@Immutable
data class SeasonInfo(val number: Int, val episodeCount: Int, val watchedCount: Int)

@Immutable
data class EpisodeItem(
  val id: String,
  val season: Int,
  val number: Int,
  val title: String,
  val runtimeMinutes: Int? = null,
  val still: Art? = null,
  /** 0..1; 0 when not started. */
  val progress: Float = 0f,
  val watched: Boolean = false,
  /** A gap in the numbering: shown dim, cannot be played. [versionId] is null. */
  val missing: Boolean = false,
  val versionId: String? = null,
)

/**
 * The episode that may start by itself after [currentId]: only the immediate successor. A missing
 * placeholder, a numbering gap, or the end of the season stops playback until the viewer makes a choice.
 */
fun List<EpisodeItem>.nextForAutoplay(currentId: String): EpisodeItem? {
  val index = indexOfFirst { it.id == currentId }
  val current = getOrNull(index) ?: return null
  if (current.missing) return null
  return getOrNull(index + 1)?.takeIf {
    !it.missing && it.versionId != null && it.season == current.season && it.number == current.number + 1
  }
}
