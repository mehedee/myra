package com.mehedee.myra.tv.core.franchise

/** The collection a movie belongs to, as TMDB's movie response names it. */
data class CollectionRef(val id: Int, val name: String, val posterPath: String? = null, val backdropPath: String? = null)

/** What TMDB says about a title that decides which franchises it joins. */
data class FranchiseFacts(
  val collection: CollectionRef? = null,
  val companyIds: List<Int> = emptyList(),
  val keywordIds: List<Int> = emptyList(),
)

/** A title on the servers, with the facts membership needs. */
data class FranchiseTitle(
  val id: String,
  val series: Boolean,
  /** The TMDB id of the match; movies and series have separate id spaces. */
  val providerId: Int,
  val collectionId: Int? = null,
  val collectionName: String? = null,
  val companyIds: Set<Int> = emptySet(),
  val keywordIds: Set<Int> = emptySet(),
  val releaseDate: String? = null,
  val runtimeMinutes: Int? = null,
  val language: String? = null,
  val title: String = id,
  val year: Int? = null,
  val posterPath: String? = null,
  val backdropPath: String? = null,
)

/** The personal side of one title. */
data class TitleState(
  val watched: Boolean = false,
  /** 0 to 1 for a film; the share of episodes seen for a series; null when nothing was played. */
  val progress: Float? = null,
  /** The user turned the title down: it is never "next". */
  val declined: Boolean = false,
  val lastPlayed: Long? = null,
)

data class CollectionPart(
  val tmdbId: Int,
  val title: String,
  val releaseDate: String? = null,
  val language: String? = null,
  val posterPath: String? = null,
  /** Known only when a source gives it; TMDB's collection answer does not. A known runtime under 40 minutes marks a short. */
  val runtimeMinutes: Int? = null,
)

/** A fetched TMDB collection. [parts] is null until its part list was fetched. */
data class CollectionInfo(
  val id: Int,
  val name: String,
  val overview: String? = null,
  val posterPath: String? = null,
  val backdropPath: String? = null,
  val parts: List<CollectionPart>? = null,
)

enum class EntryStatus { WATCHED, IN_PROGRESS, UNWATCHED, NOT_ON_SERVERS, UPCOMING }

data class FranchiseEntry(
  /** Place in release order over the whole franchise, missing and upcoming entries included. */
  val position: Int,
  /** Place in the story order; null when the franchise has none. */
  val storyPosition: Int?,
  val tmdbId: Int,
  val series: Boolean,
  val titleId: String?,
  val title: String,
  val year: Int?,
  val releaseDate: String?,
  val status: EntryStatus,
  val progress: Float?,
  val declined: Boolean = false,
  /** Other local copies of the same TMDB id, merged into this entry; [titleId] is the first. */
  val otherTitleIds: List<String> = emptyList(),
)

data class Franchise(
  val id: String,
  val name: String,
  val universe: Boolean,
  /** TMDB language code of most of its members. */
  val language: String?,
  val overview: String?,
  val years: String?,
  val hasStoryOrder: Boolean,
  /** Release order. */
  val entries: List<FranchiseEntry>,
  val onServer: Int,
  val watched: Int,
  val nextTitleId: String?,
  val nextTitle: String?,
  val lastPlayed: Long?,
  val posterPath: String?,
  val backdropPath: String?,
  /** Shown in lists: two or more titles on the servers, and not a series that a shown universe already holds whole. */
  val listed: Boolean,
) {
  val total: Int get() = entries.size
  val hasTwoOnServer: Boolean get() = onServer >= FranchiseEngine.MIN_ON_SERVER
}

/** Where one title sits in one franchise. */
data class FranchiseLinkOut(val franchiseId: String, val name: String, val position: Int?, val total: Int, val universe: Boolean)

data class FranchiseSet(val franchises: List<Franchise>, val links: Map<String, List<FranchiseLinkOut>>) {
  private val byId = franchises.associateBy { it.id }
  fun get(id: String): Franchise? = byId[id]
  val listed: List<Franchise> get() = franchises.filter { it.listed }

  companion object {
    val EMPTY = FranchiseSet(emptyList(), emptyMap())
  }
}

/** One playback row of a title's file, for [FranchiseProgress]. */
data class PlayRow(val season: Int?, val episode: Int?, val seconds: Double?, val duration: Double?, val updated: Long?)

/** TMDB image URLs from the stored path. */
object TmdbArt {
  private val path = Regex("/[A-Za-z0-9._-]+")
  fun url(size: String, path: String?): String? =
    path?.takeIf(this.path::matches)?.let { "https://image.tmdb.org/t/p/$size$it" }
}
