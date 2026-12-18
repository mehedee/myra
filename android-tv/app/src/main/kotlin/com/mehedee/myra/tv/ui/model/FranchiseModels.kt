package com.mehedee.myra.tv.ui.model

import androidx.compose.runtime.Immutable

/** A curated universe, or a film series (normally one TMDB collection). */
enum class FranchiseKind { UNIVERSE, SERIES }

/** The state of one entry of a franchise. */
enum class FranchiseStatus {
  WATCHED,
  IN_PROGRESS,
  /** On the servers, not watched. */
  UNWATCHED,
  /** Released, but not on the servers: shown greyed. */
  NOT_ON_SERVERS,
  /** Not released yet, or without a date. Detail pages only. */
  UPCOMING,
}

/**
 * One franchise in a row or grid. [onServer] counts titles on the user's servers (shorts and specials
 * excluded); [watched] counts those that are watched; [total] counts every entry, missing and upcoming
 * ones too. [nextTitleId] is the title "Play next unwatched" opens (null when all are watched), and
 * [nextLabel] its name.
 */
@Immutable
data class FranchiseCard(
  /** The catalogue id, or "c" + the TMDB collection id for an automatic one. */
  val id: String,
  val name: String,
  val kind: FranchiseKind,
  val art: Art,
  /** The display name of the language of most members, for example "Hindi"; null when unknown. */
  val languageLabel: String?,
  val onServer: Int,
  val watched: Int,
  val nextTitleId: String?,
  val nextLabel: String?,
  /** Added after the first design, last so that positional use keeps working. */
  val total: Int = onServer,
  /** The release years of the first and the last dated entry, for the year sort; null when none has a date. */
  val firstYear: Int? = null,
  val lastYear: Int? = null,
)

/**
 * One entry. [position] is the place in release order over the whole franchise, so it stays the same when
 * the library changes; [storyPosition] is set only when the franchise has a story order. [titleId] and
 * [card] are null when the title is not on the servers. [progress] is 0..1 for a film in progress, and the
 * share of episodes seen for a series.
 */
@Immutable
data class FranchiseEntry(
  val position: Int,
  val storyPosition: Int?,
  val tmdbId: Int,
  val titleId: String?,
  val title: String,
  val year: Int?,
  val status: FranchiseStatus,
  val progress: Float?,
  val isSeries: Boolean,
  val card: TitleCard?,
  /** The user turned the title down: "Play next unwatched" skips it, as the card's "next" does. */
  val declined: Boolean = false,
)

/** A franchise page: the card fields, then the extras. [entries] are in release order. */
@Immutable
data class FranchiseDetail(
  val id: String,
  val name: String,
  val kind: FranchiseKind,
  val art: Art,
  val languageLabel: String?,
  val onServer: Int,
  val watched: Int,
  val nextTitleId: String?,
  val nextLabel: String?,
  val overview: String?,
  /** "2008 – 2025", or one year; null when no entry has a date. */
  val years: String?,
  /** True when the entries carry [FranchiseEntry.storyPosition]. */
  val hasStoryOrder: Boolean,
  val entries: List<FranchiseEntry>,
  val total: Int = entries.size,
  val firstYear: Int? = null,
  val lastYear: Int? = null,
) {
  val card: FranchiseCard
    get() = FranchiseCard(id, name, kind, art, languageLabel, onServer, watched, nextTitleId, nextLabel, total, firstYear, lastYear)
}

/** "Part of the [name] · #[position]" on a title page. [position] is null when the title has no number. */
@Immutable
data class FranchiseLink(val franchiseId: String, val name: String, val position: Int?, val total: Int)
