package com.mehedee.myra.tv.ui.model

import androidx.compose.runtime.Immutable

/** A universe is a curated list over many films; a series is one TMDB collection. */
enum class FranchiseKind { UNIVERSE, SERIES }

/** Where one entry of a franchise stands for this viewer. */
enum class EntryStatus { WATCHED, IN_PROGRESS, UNWATCHED, NOT_ON_SERVERS, UPCOMING }

/**
 * A franchise as a card shows it. Counts are titles on the servers: [onServer] of the franchise's
 * titles are present and [watched] of those were watched.
 */
@Immutable
data class FranchiseCard(
  val id: String,
  val name: String,
  val kind: FranchiseKind,
  val art: Art,
  /** "English", "Hindi", ... or null when the languages are mixed or unknown. */
  val languageLabel: String?,
  val onServer: Int,
  val watched: Int,
  /** The title "Play next unwatched" starts, or null when nothing on the servers is left to watch. */
  val nextTitleId: String?,
  /** Display text of the next title, for example "Iron Dawn 3". */
  val nextLabel: String?,
)

/** One entry of a franchise. [position] counts every entry, including those that are not on the servers. */
@Immutable
data class FranchiseEntry(
  val position: Int,
  /** Place in the official story order, or null when the franchise has none or this entry is outside it. */
  val storyPosition: Int?,
  val tmdbId: Int,
  /** The catalogue title, or null when the entry is not on the servers. */
  val titleId: String?,
  val title: String,
  val year: Int?,
  val status: EntryStatus,
  /** 0..1 for [EntryStatus.IN_PROGRESS] films and for series, null otherwise. */
  val progress: Float?,
  val isSeries: Boolean,
  val card: TitleCard?,
)

@Immutable
data class FranchiseDetail(
  val card: FranchiseCard,
  val overview: String?,
  /** "2008 – 2025". */
  val years: String?,
  /** True when the catalogue has an official story order, so the Story order toggle shows. */
  val hasStoryOrder: Boolean,
  /** In release order. */
  val entries: List<FranchiseEntry>,
)

/** The franchise a title belongs to, as the title page links it. [position] is the title's place in release order. */
@Immutable
data class FranchiseLink(val franchiseId: String, val name: String, val position: Int?, val total: Int)
