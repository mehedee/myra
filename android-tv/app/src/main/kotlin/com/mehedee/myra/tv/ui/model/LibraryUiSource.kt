package com.mehedee.myra.tv.ui.model

import androidx.paging.PagingData
import kotlinx.coroutines.flow.Flow

/**
 * Everything the screens read and write. The UI knows nothing about the storage behind it.
 *
 * Contract for implementers:
 * - Flows are cold or state flows. Each emits the current value soon after collection and again
 *   after any change (including the writes below). An exception from a flow shows the error state;
 *   Retry collects it again.
 * - Lists are limited queries (a Home row holds a few dozen items at most), never the catalogue.
 * - Writes are main-safe suspend functions.
 * - IDs are the title IDs and version IDs (file URL strings) from the catalogue.
 */
interface LibraryUiSource {
  /** Hero and rows. Empty rows should be left out. */
  fun home(): Flow<HomeFeed>

  /** Title or series summary. Emits null when the title no longer exists. */
  fun title(titleId: String): Flow<TitleDetail?>

  /** Seasons of a series in order. Empty for a film. */
  fun seasons(titleId: String): Flow<List<SeasonInfo>>

  /** Episodes of one season in order, with missing-episode placeholders. */
  fun episodes(titleId: String, season: Int): Flow<List<EpisodeItem>>

  /** Watchlisted titles, newest first. */
  fun watchlist(): Flow<List<TitleCard>>

  /** Bounded, ranked matches. Search keeps the literal input separate from the matched words. */
  fun search(query: String): Flow<List<TitleCard>>

  /** Emit null when the current mood has no unseen suggestions left. */
  fun pick(moodId: String?, excluded: Set<String>): Flow<Pick?>
  suspend fun deferPick(titleId: String)

  fun facets(kind: TitleKind): Flow<Map<Facet, List<String>>>
  fun browse(kind: TitleKind, filter: BrowseFilter): Flow<PagingData<TitleCard>>

  /** Short indexing status ("Indexing 1,240 files"), or null when idle. */
  fun indexingStatus(): Flow<String?>

  /** Releases of a film, or of the next episode of a series. Best first. */
  suspend fun versions(titleId: String): List<VersionInfo>

  /** Adds the title to the watchlist, or removes it. */
  suspend fun toggleWatchlist(titleId: String)

  /** Marks a title watched or unwatched. With [episodeId], marks only that episode. */
  suspend fun setWatched(titleId: String, watched: Boolean, episodeId: String? = null)

  /** Selects a Tonight's pick mood, or clears it with null. */
  suspend fun selectMood(moodId: String?)
}

/** Optional capability for sources that can save personal ratings. Zero clears the rating. */
interface RatingWriter {
  suspend fun setRating(titleId: String, stars: Int)
}
