package com.mehedee.myra.tv.ui.model

import androidx.paging.PagingData
import com.mehedee.myra.tv.core.home.WorldLanguage
import com.mehedee.myra.tv.core.recommend.Thumb
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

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

  /** What the Movies or Series page suggests: its picks, one at a time, and its rows. */
  fun discover(kind: TitleKind): Flow<KindFeed> = flowOf(KindFeed(emptyList(), emptyList()))

  /** Title or series summary. Emits null when the title no longer exists. */
  fun title(titleId: String): Flow<TitleDetail?>

  /** The Discovery facts of one title; null when there are none. */
  fun insight(titleId: String): Flow<TitleInsight?> = flowOf(null)

  /** Thumbs down, up or love; null clears it. */
  suspend fun setThumb(titleId: String, thumb: Thumb?) {}

  /**
   * What to ask after the player finished [url] of a title: a film, or the last episode of a series,
   * without a thumb yet. Null otherwise.
   */
  suspend fun thumbPrompt(titleId: String, url: String): ThumbPrompt? = null

  /** How many titles [browse] lists, or null when the source cannot count. */
  fun browseCount(kind: TitleKind, filter: BrowseFilter): Flow<Int?> = flowOf(null)

  /** The size and the filter values, with counts, of what [browse] lists; null when the source cannot count. */
  fun browseOptions(kind: TitleKind, filter: BrowseFilter): Flow<BrowseOptions?> = flowOf(null)

  /** Seasons of a series in order. Empty for a film. */
  fun seasons(titleId: String): Flow<List<SeasonInfo>>

  /** Episodes of one season in order, with missing-episode placeholders. */
  fun episodes(titleId: String, season: Int): Flow<List<EpisodeItem>>

  /** Watchlisted titles, newest first. */
  fun watchlist(): Flow<List<TitleCard>>

  /** Bounded, ranked matches. Search keeps the literal input separate from the matched words. */
  fun search(query: String): Flow<List<TitleCard>>

  /** Emit null when the mood has no unseen suggestions left. */
  fun pick(moodId: String?, excluded: Set<String>): Flow<Pick?>
  suspend fun deferPick(titleId: String)

  /** The options of a browse page. With [world], those of its films and series together; [kind] is ignored. */
  fun facets(kind: TitleKind, world: WorldLanguage? = null): Flow<Map<Facet, List<String>>>

  /** The categories of the Movies or Series page, with how many titles each has. */
  fun categories(kind: TitleKind): Flow<List<CategoryChip>> = flowOf(emptyList())

  /** The World languages that have a title, in tab order. Empty when the servers have none. */
  fun worlds(): Flow<List<WorldLanguage>> = flowOf(emptyList())
  fun browse(kind: TitleKind, filter: BrowseFilter): Flow<PagingData<TitleCard>>

  /** The saved order of one browse page. */
  suspend fun browseSort(kind: TitleKind): BrowseSort = BrowseSort.RECENT
  suspend fun browseReverse(kind: TitleKind): Boolean = false
  suspend fun saveBrowseSort(kind: TitleKind, sort: BrowseSort, reverse: Boolean = false) {}

  /** Short indexing status ("Indexing 1,240 files"), or null when idle. */
  fun indexingStatus(): Flow<String?>

  /** How far the library's first build has got, or null when none runs. Home draws it while empty. */
  fun libraryBuild(): Flow<LibraryBuild?> = flowOf(null)

  /** Releases of a film, or of the next episode of a series. Best first. */
  suspend fun versions(titleId: String): List<VersionInfo>

  /** Adds the title to the watchlist, or removes it. */
  suspend fun toggleWatchlist(titleId: String)

  /** Marks a title watched or unwatched. With [episodeId], marks only that episode. */
  suspend fun setWatched(titleId: String, watched: Boolean, episodeId: String? = null)

  /** The titles that fit into this evening. It moves on with the clock. Null: nothing to plan with. */
  fun tonight(): Flow<TonightFeed?> = flowOf(null)
  suspend fun changeTonight(change: (TonightChoice) -> TonightChoice) {}

  /**
   * The franchises with two or more titles on the servers that the user has not hidden: the one watched
   * last first, then by titles on the servers. A film series that a listed universe holds whole is left out
   * (it is still reachable by [franchise] and in [titleFranchises]). Empty without a TMDB token or catalogue.
   */
  fun franchises(): Flow<List<FranchiseCard>> = flowOf(emptyList())

  /**
   * The franchises for the Home row. Home shows no World title (Hindi, South Indian, Bangla, Korean) outside
   * Continue Watching and the Watchlist, so a source that knows them leaves out the franchises that are mostly
   * World titles and plays and counts the others by their non-World titles. Defaults to [franchises].
   */
  fun homeFranchises(): Flow<List<FranchiseCard>> = franchises()

  /** The franchises the user hid, so that the Franchises page can bring one back. Same order as [franchises]. */
  fun hiddenFranchises(): Flow<List<FranchiseCard>> = flowOf(emptyList())

  /** One franchise with all its entries, also a hidden one. Emits null when it does not exist. */
  fun franchise(id: String): Flow<FranchiseDetail?> = flowOf(null)

  /** The franchises a title belongs to, a universe first, then the largest series. Empty: no pill. */
  fun titleFranchises(titleId: String): Flow<List<FranchiseLink>> = flowOf(emptyList())

  /** Hides a franchise from [franchises], or shows it again. Stored as a personal setting on this device. */
  suspend fun hideFranchise(id: String, hidden: Boolean) {}
}

/** Optional capability for sources that can save personal ratings. Zero clears the rating. */
interface RatingWriter {
  suspend fun setRating(titleId: String, stars: Int)
}

/** Optional capability for sources that keep the viewer's choices for one title. */
interface TitleChoices {
  suspend fun isFollowed(titleId: String): Boolean
  suspend fun setFollowed(titleId: String, followed: Boolean)
  /** The viewer opened a series, so its episodes are not new any more. */
  suspend fun episodesSeen(titleId: String) {}
  /** Blank text removes the note. */
  suspend fun setNote(titleId: String, text: String)
  /** The resolution to play the title in, one of [TitleDetail.qualities]; null plays the best. */
  suspend fun setQuality(titleId: String, quality: String?)
}

/** A TMDB title offered for a correction. */
data class MatchOption(val providerId: Int, val title: String, val year: String?, val kind: TitleKind, val posterUrl: String?)

sealed interface FixResult {
  /** The title is now filed under [titleId], which may be the same as before. */
  data class Updated(val titleId: String, val kind: TitleKind) : FixResult
  /** Nothing changed; [message] says why. */
  data class Rejected(val message: String) : FixResult
}

/** Optional capability for sources that can refile a wrongly matched title. */
interface MatchFixer {
  /** True when a TMDB token is saved. */
  suspend fun canSearchMatches(): Boolean
  /** Throws when the search fails. */
  suspend fun searchMatches(name: String, year: String?, kind: TitleKind): List<MatchOption>
  suspend fun fixMatch(titleId: String, name: String, year: String?, kind: TitleKind, providerId: Int?): FixResult
}

/** One section or category of Home, as Customise Home lists it. */
data class HomeChoice(
  val id: String,
  val title: String,
  val category: Boolean,
  val shown: Boolean,
  val pinned: Boolean = false,
  val canMoveUp: Boolean = false,
  val canMoveDown: Boolean = false,
  /** False for a switch that has no place of its own. */
  val pinnable: Boolean = true,
  /** How many titles a category has; null for any other row. */
  val count: Int? = null,
)

data class HomeChoices(val sections: List<HomeChoice>, val categories: List<HomeChoice>)

/** Optional capability for sources that keep Home choices. */
interface HomeCustomiser {
  fun homeChoices(): Flow<HomeChoices>
  suspend fun setHomeShown(choice: HomeChoice, shown: Boolean)
  /** [offset] is -1 for up and 1 for down. */
  suspend fun moveHomeChoice(choice: HomeChoice, offset: Int)
  /** Categories only. */
  suspend fun setHomePinned(id: String, pinned: Boolean)
  suspend fun resetHome()
}
