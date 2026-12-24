package com.mehedee.myra.tv.library

import com.mehedee.myra.tv.core.EntertainmentPersonalData
import com.mehedee.myra.tv.core.HomeCategoryPreferences
import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.core.PlayerPersonalState
import com.mehedee.myra.tv.core.SkipMarkers
import com.mehedee.myra.tv.core.Title
import com.mehedee.myra.tv.core.franchise.FranchiseCatalogue
import com.mehedee.myra.tv.core.franchise.FranchiseSet
import com.mehedee.myra.tv.data.ContinueWatching
import com.mehedee.myra.tv.data.MatchCandidate
import com.mehedee.myra.tv.data.MyraRepository
import com.mehedee.myra.tv.data.Reaction
import com.mehedee.myra.tv.data.SavedReleaseTracks
import com.mehedee.myra.tv.data.SavedTrackChoice
import com.mehedee.myra.tv.data.Source
import com.mehedee.myra.tv.data.TitleDetail
import com.mehedee.myra.tv.data.TitleSummary
import com.mehedee.myra.tv.data.index.IndexProgress
import com.mehedee.myra.tv.data.setup.SetupState
import com.mehedee.myra.tv.data.tmdb.BulkStep
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf

/** The part of [MyraRepository] the screens need, so that tests can stand in for it. */
interface LibraryData {
  val progress: StateFlow<IndexProgress>
  val sources: Flow<List<Source>>
  val personal: Flow<EntertainmentPersonalData>
  fun catalogueChanges(): Flow<Unit>
  fun continueWatching(limit: Int): Flow<List<ContinueWatching>>
  fun watchlist(limit: Int): Flow<List<TitleSummary>>
  fun observeTitle(titleId: String): Flow<TitleDetail?>
  suspend fun title(titleId: String): TitleDetail?
  suspend fun summaries(ids: List<String>): Map<String, TitleSummary>
  suspend fun forEachTitleBatch(block: suspend (List<Title>) -> Unit)
  /** How many titles [forEachTitleBatch] hands out, for the progress of a build. */
  suspend fun titleCount(): Int = 0
  /**
   * Grows with every change to titles, files or metadata; -1 when unknown. A saved catalogue made
   * at one number is current while the number stays.
   */
  suspend fun catalogueGeneration(): Long = -1
  /**
   * When each title with playback history was last played. A catalogue saved earlier is patched for
   * every title whose own record says otherwise, since history edits do not move the generation.
   */
  suspend fun lastPlayedByTitle(): Map<String, Long> = emptyMap()

  /** One edit of collections and other personal data, in one transaction. */
  suspend fun editPersonal(edit: (EntertainmentPersonalData) -> EntertainmentPersonalData) {}
  suspend fun toggleWatchlist(titleId: String)
  suspend fun setWatched(titleId: String, watched: Boolean)
  suspend fun setRating(titleId: String, stars: Int?)
  suspend fun notTonight(titleId: String)
  suspend fun setThumb(titleId: String, thumb: com.mehedee.myra.tv.core.recommend.Thumb?) {}
  suspend fun updateHomeCategories(edit: (HomeCategoryPreferences) -> HomeCategoryPreferences)
  suspend fun saveProgress(fileUrl: String, seconds: Double, duration: Double)
  suspend fun playbackEnded(fileUrl: String)
  suspend fun playbackPosition(fileUrl: String): Pair<Double, Double>?
  /**
   * Saves the result of a playback that began at [session], as `MyraRepository.recordPlayback`. False when
   * nothing was saved.
   */
  suspend fun recordPlayback(
    titleId: String, fileUrl: String, session: Long, ended: Boolean, next: (Pair<Double, Double>?) -> Pair<Double, Double>?,
  ): Boolean
  suspend fun skipMarkers(): Map<String, SkipMarkers>
  suspend fun correctMatch(titleId: String, name: String, year: String?, kind: Kind, providerId: Int?): String?
  suspend fun searchMatches(name: String, year: String?, kind: Kind): List<MatchCandidate>

  suspend fun hasToken(): Boolean
  suspend fun clearToken()
  /** TMDB refused the saved token. */
  val tokenRefused: StateFlow<Boolean> get() = MutableStateFlow(false)
  suspend fun loadMetadata(titleId: String)
  suspend fun enrichPending(limit: Int, priority: List<String>): Int
  /** Titles that TMDB was asked about and did not match. */
  suspend fun unmatchedTitles(): Set<String> = emptySet()
  /** The last recorded play of every file. */
  suspend fun playbackHistory(): List<PlaybackFact> = emptyList()
  /** Forgets where files of [titleId], or of every title, stopped. Returns the titles it changed. */
  suspend fun clearContinueWatching(titleId: String?): Set<String> = emptySet()
  /** When that was last done for [titleId]; 0 for never. */
  suspend fun continueClearedAt(titleId: String): Long = 0
  /** One step of the pass that matches the library with TMDB's lists. */
  suspend fun bulkMatch(): BulkStep = BulkStep.NONE
  /** True while a batch of TMDB lookups runs. */
  val enriching: StateFlow<Boolean> get() = MutableStateFlow(false)
  /** True while something plays; background work then waits. */
  val isPlaying: Boolean get() = false
  suspend fun awaitIdle() {}
  /** The franchises of [catalogue], derived again after changes and never while something plays. */
  fun franchises(catalogue: FranchiseCatalogue): Flow<FranchiseSet> = flowOf(FranchiseSet.EMPTY)
  /** One low-priority backfill step of franchise facts: the number of TMDB requests that stored something. */
  suspend fun backfillFranchises(catalogue: FranchiseCatalogue, limit: Int): Int = 0
  /** How long TMDB asked for no requests (HTTP 429), in milliseconds; 0 when it did not. Lookups and the backfill share it. */
  fun tmdbPausedForMillis(): Long = 0
  /** True when at least one of [ids] still waits for its TMDB details. */
  suspend fun anyNeedingMetadata(ids: List<String>): Boolean = false
  suspend fun setSourceLibrary(id: String, library: String?) {}

  suspend fun setFollowed(titleId: String, followed: Boolean) {}
  /** The viewer opened a followed series: its episodes are not new any more. */
  suspend fun episodesSeen(titleId: String) {}
  /** Blank text removes the note. */
  suspend fun setNote(titleId: String, text: String) {}
  /** The resolution to play this title in, such as "1080p"; null plays the best. */
  suspend fun setTitleQuality(titleId: String, quality: String?) {}
  /** Autoplay, speed, automatic skipping and skip times: what an export shares with the Mac. */
  suspend fun playerState(): PlayerPersonalState = PlayerPersonalState()
  suspend fun updatePlayerState(edit: (PlayerPersonalState) -> PlayerPersonalState) {}

  fun refresh(sourceId: String)
  suspend fun refreshAll()
  suspend fun removeSource(id: String)
  suspend fun exportArchive(): ByteArray
  suspend fun appSetting(name: String): String?
  suspend fun setAppSetting(name: String, value: String?)
  /** The audio and subtitle picks remembered for a title; for a series they hold for all its episodes. */
  suspend fun trackChoices(titleId: String): List<SavedTrackChoice> = emptyList()
  suspend fun saveTrackChoice(titleId: String, choice: SavedTrackChoice) {}
  /** The languages that players found in the releases that played, for the language badges. */
  suspend fun releaseTracks(): List<SavedReleaseTracks> = emptyList()
  suspend fun saveReleaseTracks(tracks: SavedReleaseTracks) {}
  /** Emits once, then after the languages of a release are saved. */
  fun releaseTrackChanges(): Flow<Unit> = emptyFlow()
  fun setupHost(): SetupHost
}

/** The phone setup server, running between [start] and [stop]. */
interface SetupHost {
  val state: StateFlow<SetupState?>
  fun start()
  fun stop()
}

class RepositoryData(private val repository: MyraRepository) : LibraryData {
  override val progress get() = repository.progress
  override val sources get() = repository.sources
  override val personal get() = repository.personalData
  override fun catalogueChanges() = repository.catalogueChanges()
  override fun continueWatching(limit: Int) = repository.continueWatching(limit)
  override fun watchlist(limit: Int) = repository.watchlist(limit)
  override fun observeTitle(titleId: String) = repository.observeTitle(titleId)
  override suspend fun title(titleId: String) = repository.title(titleId)
  override suspend fun summaries(ids: List<String>) = repository.titleSummaries(ids)
  override suspend fun forEachTitleBatch(block: suspend (List<Title>) -> Unit) =
    repository.forEachTitleBatch(block = block)
  override suspend fun titleCount() = repository.titleCount()
  override suspend fun catalogueGeneration() = repository.catalogueGeneration()
  override suspend fun lastPlayedByTitle() = repository.lastPlayedByTitle()

  override suspend fun editPersonal(edit: (EntertainmentPersonalData) -> EntertainmentPersonalData) = repository.editPersonal(edit)
  override suspend fun toggleWatchlist(titleId: String) = repository.toggleWatchlist(titleId)
  override suspend fun setWatched(titleId: String, watched: Boolean) = repository.setWatched(titleId, watched)
  override suspend fun setRating(titleId: String, stars: Int?) = repository.setRating(titleId, stars)
  override suspend fun notTonight(titleId: String) = repository.react(titleId, Reaction.NOT_TONIGHT)
  override suspend fun setThumb(titleId: String, thumb: com.mehedee.myra.tv.core.recommend.Thumb?) = repository.setThumb(titleId, thumb)
  override suspend fun updateHomeCategories(edit: (HomeCategoryPreferences) -> HomeCategoryPreferences) {
    repository.updateHomeCategories(edit)
  }
  override suspend fun saveProgress(fileUrl: String, seconds: Double, duration: Double) =
    repository.saveProgress(fileUrl, seconds, duration)
  override suspend fun recordPlayback(
    titleId: String, fileUrl: String, session: Long, ended: Boolean, next: (Pair<Double, Double>?) -> Pair<Double, Double>?,
  ) = repository.recordPlayback(titleId, fileUrl, session, ended, next)
  override suspend fun playbackEnded(fileUrl: String) {
    repository.playbackEnded(fileUrl)
  }
  override suspend fun playbackPosition(fileUrl: String) = repository.playbackPosition(fileUrl)
  override suspend fun skipMarkers() = repository.skipMarkers()
  override suspend fun correctMatch(titleId: String, name: String, year: String?, kind: Kind, providerId: Int?) =
    repository.correctMatch(titleId, name, year, kind, providerId)
  override suspend fun searchMatches(name: String, year: String?, kind: Kind) =
    repository.searchMatches(name, year, kind)

  override suspend fun hasToken() = repository.hasToken()
  override suspend fun clearToken() = repository.clearToken()
  override val tokenRefused get() = repository.tokenRefused
  override suspend fun loadMetadata(titleId: String) {
    repository.loadMetadata(titleId)
  }
  override suspend fun enrichPending(limit: Int, priority: List<String>) = repository.enrichPending(limit, priority)
  override suspend fun unmatchedTitles() = repository.unmatchedTitles()
  override suspend fun playbackHistory() =
    repository.playbackHistory().map { PlaybackFact(it.titleId, it.seconds, it.duration, it.updated) }
  override suspend fun clearContinueWatching(titleId: String?) = repository.clearContinueWatching(titleId)
  override suspend fun continueClearedAt(titleId: String) = repository.continueClearedAt(titleId)
  override suspend fun bulkMatch() = repository.bulkMatch()
  override val enriching get() = repository.enrichingBatch
  override val isPlaying get() = repository.playback.isPlaying
  override suspend fun awaitIdle() = repository.playback.awaitIdle()
  override suspend fun setSourceLibrary(id: String, library: String?) = repository.setSourceLibrary(id, library)
  override fun franchises(catalogue: FranchiseCatalogue) = repository.franchises(catalogue)
  override suspend fun backfillFranchises(catalogue: FranchiseCatalogue, limit: Int) =
    repository.backfillFranchises(catalogue, limit)
  override fun tmdbPausedForMillis() = repository.tmdbPausedForMillis()
  override suspend fun anyNeedingMetadata(ids: List<String>) = repository.anyNeedingMetadata(ids)

  override suspend fun setFollowed(titleId: String, followed: Boolean) = repository.setFollowed(titleId, followed)
  override suspend fun episodesSeen(titleId: String) = repository.episodesSeen(titleId)
  override suspend fun setNote(titleId: String, text: String) = repository.setNote(titleId, text)
  override suspend fun setTitleQuality(titleId: String, quality: String?) = repository.setTitleQuality(titleId, quality)
  override suspend fun playerState() = repository.playerState()
  override suspend fun updatePlayerState(edit: (PlayerPersonalState) -> PlayerPersonalState) = repository.updatePlayerState(edit)
  override fun refresh(sourceId: String) = repository.refresh(sourceId)
  override suspend fun refreshAll() = repository.refreshAll()
  override suspend fun removeSource(id: String) = repository.removeSource(id)
  override suspend fun exportArchive() = repository.exportArchive()
  override suspend fun appSetting(name: String) = repository.appSetting(name)
  override suspend fun setAppSetting(name: String, value: String?) = repository.setAppSetting(name, value)
  override suspend fun trackChoices(titleId: String) = repository.trackChoices(titleId)
  override suspend fun saveTrackChoice(titleId: String, choice: SavedTrackChoice) =
    repository.saveTrackChoice(titleId, choice)
  override suspend fun releaseTracks() = repository.releaseTracks()
  override suspend fun saveReleaseTracks(tracks: SavedReleaseTracks) = repository.saveReleaseTracks(tracks)
  override fun releaseTrackChanges() = repository.releaseTrackChanges()

  override fun setupHost(): SetupHost = repository.setupServer().let { server ->
    object : SetupHost {
      override val state = server.state
      override fun start() {
        server.start()
      }
      override fun stop() = server.stop()
    }
  }
}
