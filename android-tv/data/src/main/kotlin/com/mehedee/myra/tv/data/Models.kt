package com.mehedee.myra.tv.data

import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.core.Title

data class Source(
  val id: String,
  val name: String,
  val url: String,
  val lastScan: Long?,
  val lastProblem: Long?,
  val lastError: String?,
  val failedFolders: Int,
  val consecutiveFailures: Int,
  /** The Home library of its titles. */
  val library: String = name,
)

enum class TitleSort { NAME, RECENTLY_ADDED, YEAR, RATING }

/** A title in a list. Image URLs are null when unknown. */
data class TitleSummary(
  val id: String,
  val name: String,
  val year: String?,
  val kind: Kind,
  val posterUrl: String?,
  val rating: Double?,
  val latestAdded: Long,
  val backdropUrl: String? = null,
  val overview: String = "",
  val genres: List<String> = emptyList(),
  /** TMDB language code; empty when unknown. */
  val language: String = "",
  val runtimeMinutes: Int? = null,
)

/** The personal facts about one title. */
data class TitleState(
  val inWatchlist: Boolean,
  val watched: Boolean,
  val followed: Boolean,
  val rating: Int?,
  val note: String?,
  val liked: Boolean,
  val disliked: Boolean,
  val preferredQuality: String?,
)

/** [title] carries its versions with playback positions, and its metadata. */
data class TitleDetail(val title: Title, val state: TitleState, val posterUrl: String?)

data class ContinueWatching(
  val title: TitleSummary,
  val fileUrl: String,
  val fileName: String,
  val season: Int?,
  val episode: Int?,
  val seconds: Double,
  val duration: Double,
  val updated: Long,
)

enum class Reaction { LIKE, DISLIKE, NOT_TONIGHT }

/** A TMDB title that a correction can point at. */
data class MatchCandidate(
  val providerId: Int,
  val title: String,
  val year: String?,
  val kind: Kind,
  val posterUrl: String?,
)

/**
 * A remembered audio or subtitle pick for one title. [subtitle] false is audio. A track is described
 * by language, title, codec, channel count and forced flag, not by number.
 */
data class SavedTrackChoice(
  val subtitle: Boolean,
  /** Subtitles only: the user chose "off". */
  val off: Boolean = false,
  val language: String? = null,
  val label: String? = null,
  val codec: String? = null,
  val channels: Int? = null,
  val forced: Boolean = false,
)

/**
 * The languages that a player found in one release (a file URL) after it played: two letter codes, no
 * duplicates. Kept on this device; it replaces the guess from the file name on cards and title pages.
 */
data class SavedReleaseTracks(
  val url: String,
  val titleId: String,
  val audio: List<String>,
  val subtitles: List<String> = emptyList(),
)
