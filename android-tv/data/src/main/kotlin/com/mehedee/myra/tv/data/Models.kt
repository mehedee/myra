package com.mehedee.myra.tv.data

import com.mehedee.myra.tv.core.Kind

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
