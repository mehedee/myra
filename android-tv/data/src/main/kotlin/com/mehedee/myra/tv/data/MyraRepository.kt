package com.mehedee.myra.tv.data

import android.content.Context
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.map
import androidx.room.InvalidationTracker
import androidx.room.withTransaction
import com.mehedee.myra.tv.core.EntertainmentArchive
import com.mehedee.myra.tv.core.EntertainmentPersonalData
import com.mehedee.myra.tv.core.HomeCategoryPreferences
import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.core.MatchCorrection
import com.mehedee.myra.tv.core.Metadata
import com.mehedee.myra.tv.core.SeriesOutline
import com.mehedee.myra.tv.core.SkipMarkers
import com.mehedee.myra.tv.core.Title
import com.mehedee.myra.tv.core.UrlBoundary
import com.mehedee.myra.tv.core.home.SourceLibraries
import com.mehedee.myra.tv.core.recommend.RecommendationReaction
import com.mehedee.myra.tv.core.recommend.Thumb
import com.mehedee.myra.tv.core.recommend.effectiveThumb
import com.mehedee.myra.tv.core.recommend.reacting
import com.mehedee.myra.tv.core.recommend.settingThumb
import com.mehedee.myra.tv.data.archive.ArchiveService
import com.mehedee.myra.tv.data.archive.ImportMode
import com.mehedee.myra.tv.data.archive.ImportPreview
import com.mehedee.myra.tv.core.franchise.FranchiseCatalogue
import com.mehedee.myra.tv.core.franchise.FranchiseSet
import com.mehedee.myra.tv.data.franchise.FranchiseStore
import com.mehedee.myra.tv.data.db.DiscoveryDatabase
import com.mehedee.myra.tv.data.db.HistoryEntity
import com.mehedee.myra.tv.data.db.HistoryFileRow
import com.mehedee.myra.tv.data.db.MyraDatabase
import com.mehedee.myra.tv.data.db.ReleaseTracksEntity
import com.mehedee.myra.tv.data.db.SQL_CHUNK
import com.mehedee.myra.tv.data.db.SourceEntity
import com.mehedee.myra.tv.data.db.TitleRow
import com.mehedee.myra.tv.data.db.TrackChoiceEntity
import com.mehedee.myra.tv.data.index.DirectoryFetcher
import com.mehedee.myra.tv.data.index.Fetched
import com.mehedee.myra.tv.data.index.IndexProgress
import com.mehedee.myra.tv.data.index.LibraryIndexer
import com.mehedee.myra.tv.data.index.PlaybackGate
import com.mehedee.myra.tv.data.index.RefreshScheduler
import com.mehedee.myra.tv.data.index.RefreshWorker
import com.mehedee.myra.tv.data.setup.SetupActions
import com.mehedee.myra.tv.data.setup.SetupOverview
import com.mehedee.myra.tv.data.setup.SetupServer
import com.mehedee.myra.tv.data.setup.SetupSource
import com.mehedee.myra.tv.data.tmdb.AmbiguousMatchException
import com.mehedee.myra.tv.data.tmdb.BulkPass
import com.mehedee.myra.tv.data.tmdb.BulkStep
import com.mehedee.myra.tv.data.tmdb.EncryptedTokenStore
import com.mehedee.myra.tv.data.tmdb.MetadataService
import com.mehedee.myra.tv.data.tmdb.NotIdleException
import com.mehedee.myra.tv.data.tmdb.TmdbClient
import com.mehedee.myra.tv.data.tmdb.TmdbException
import com.mehedee.myra.tv.data.tmdb.waitsADay
import com.mehedee.myra.tv.data.tmdb.TokenStore
import com.mehedee.myra.tv.data.tmdb.toMetadata
import com.mehedee.myra.tv.core.PlayerPersonalState
import com.mehedee.myra.tv.core.home.HomeRows
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.ConcurrentHashMap
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer

/**
 * The app's one door to sources, the catalogue, personal data, TMDB and setup. Every function is
 * safe to call from the main thread, and no call returns the whole catalogue at once.
 */
class MyraRepository internal constructor(
  private val context: Context,
  private val db: MyraDatabase,
  private val discovery: DiscoveryDatabase,
  private val tokens: TokenStore,
  private val scheduler: RefreshScheduler,
  private val backups: File,
  private val fetcher: DirectoryFetcher = DirectoryFetcher(),
  private val tmdb: TmdbClient = TmdbClient(),
  private val clock: () -> Long = System::currentTimeMillis,
  /** Closed while something plays. */
  val playback: PlaybackGate = PlaybackGate(),
) {
  private val personal = PersonalStore(db)
  private val clears = ContinueClears(personal)
  private val writer = LibraryWriter(db, personal)
  private val indexer = LibraryIndexer(db, writer, fetcher, clock, gate = playback)
  private val archives = ArchiveService(db, personal, writer, clears, backups, clock)
  private val metadata =
    MetadataService(tmdb, db.metadata(), discovery.discovery(), { db.catalogueState().advance() }, ::whileCurrent, clock)
  private val bulk = BulkPass(
    tmdb, db, personal, File(context.noBackupFilesDir, "bulk-pass.jsonl"), clock,
    { block -> CatalogueReader(db, discovery.discovery()).forEach(400, block) },
  )
  /** No bulk step before this: the last one could not reach TMDB. */
  @Volatile private var bulkAfter = 0L
  private val enriching = Mutex()
  /** No background lookups before this: TMDB failed too often in a row. */
  @Volatile private var outageUntil = 0L
  private val franchiseStore = FranchiseStore(db, metadata, clock)
  private val backfilling = Mutex()
  /** How long a burst of changes settles before franchises are derived again; tests set 0. */
  @Volatile internal var franchiseSettle = 800L
  private val lookingUp = MutableStateFlow(false)
  /** True while a batch of TMDB lookups runs. */
  val enrichingBatch: StateFlow<Boolean> = lookingUp.asStateFlow()

  // Sources and refresh

  val sources: Flow<List<Source>> = db.sources().observe().map { list -> list.map { it.source() } }
  val progress: StateFlow<IndexProgress> = indexer.progress

  /** Reads the top folder of an address and returns how many folders and videos it lists. */
  suspend fun testSource(url: String): Int = withContext(Dispatchers.IO) {
    val address = SourceAddress.normalize(url)
    val result = fetcher.fetch(address, UrlBoundary.of(address), null)
    (result as Fetched.Changed).listing.entries.size
  }

  suspend fun addSource(name: String, url: String): Source = withContext(Dispatchers.IO) {
    val address = SourceAddress.normalize(url)
    val label = name.trim()
    require(label.isNotEmpty() && label.length <= 300) { "Give the source a name." }
    db.withTransaction {
      require(db.sources().all().none { it.url == address }) { "This source was already added." }
      SourceEntity(UUID.randomUUID().toString().uppercase(), label, address, db.sources().nextPosition())
        .also { db.sources().insert(it) }
    }.source()
  }

  /**
   * A new address drops the indexed files outside it and starts a fresh scan; personal data stays.
   */
  suspend fun updateSource(id: String, name: String, url: String) = withContext(Dispatchers.IO) {
    val address = SourceAddress.normalize(url)
    require(name.trim().isNotEmpty() && name.trim().length <= 300) { "Give the source a name." }
    val rescan = db.withTransaction {
      val old = db.sources().get(id) ?: return@withTransaction emptyList()
      require(db.sources().all().none { it.url == address && it.id != id }) { "This source was already added." }
      if (old.url != address) {
        val overlapping = dropIndex(old, address)
        db.sources().update(SourceEntity(id, name.trim(), address, old.position, library = old.library))
        overlapping + id
      } else {
        db.sources().update(old.copy(name = name.trim()))
        emptyList()
      }
    }
    rescan.forEach(::restart)
  }

  /** Puts a source in another Home library; null goes back to the one its name says. */
  suspend fun setSourceLibrary(id: String, library: String?) = withContext(Dispatchers.IO) {
    val label = library?.trim()?.takeIf { it.isNotEmpty() && it.length <= 300 }
    db.withTransaction { db.sources().get(id)?.let { db.sources().update(it.copy(library = label)) } }
    Unit
  }

  /** Removes a source and its indexed files. Watchlist, history and ratings stay. */
  suspend fun removeSource(id: String) = withContext(Dispatchers.IO) {
    scheduler.cancel(id)
    val overlapping = db.withTransaction {
      val old = db.sources().get(id) ?: return@withTransaction emptyList()
      val others = dropIndex(old, null)
      db.sources().delete(id)
      others
    }
    owed.remove(id)
    indexer.forget(id)
    overlapping.forEach(::restart)
  }

  /**
   * Removes a source's rows from the index. Files that another source also covers move to it, and
   * files under [newUrl] stay, so both keep their discovery date. Returns the overlapping sources,
   * which must be scanned again.
   */
  private suspend fun dropIndex(old: SourceEntity, newUrl: String?): List<String> {
    fun prefix(url: String) = url.trimEnd('/') + "/"
    val titles = db.files().titleIds(old.id)
    val removed = prefix(old.url)
    val overlapping = db.sources().all().filter {
      it.id != old.id && (prefix(it.url).startsWith(removed) || removed.startsWith(prefix(it.url)))
    }
    for (other in overlapping) db.files().reassign(old.id, other.id, prefix(other.url))
    if (newUrl == null) {
      db.files().deleteSource(old.id)
    } else {
      db.files().deleteOutside(old.id, prefix(newUrl))
      db.files().reassign(old.id, old.id, prefix(newUrl))
    }
    writer.tidy(titles)
    // Their folders are read again, and until then their index is not complete.
    db.folders().deleteSource(old.id)
    for (other in overlapping) {
      db.folders().deleteSource(other.id)
      db.sources().update(other.copy(scanGeneration = null, scanStarted = null, lastCompleteScan = null))
    }
    return overlapping.map { it.id }
  }

  /** Cancels running work for a source and queues a fresh scan. */
  private fun restart(sourceId: String) {
    owed.remove(sourceId)
    indexer.forget(sourceId)
    indexer.queued(sourceId)
    scheduler.enqueue(sourceId, replace = true)
  }

  fun refresh(sourceId: String) {
    // Work that waits out a retry delay is replaced, so that a refresh asked for starts now.
    val waiting = isDeferred(sourceId)
    owed.remove(sourceId)
    indexer.queued(sourceId)
    scheduler.enqueue(sourceId, replace = waiting)
  }

  suspend fun refreshAll() = withContext(Dispatchers.IO) { db.sources().all().forEach { refresh(it.id) } }

  /** Stops a refresh the user no longer wants. The next one starts from the beginning. */
  suspend fun cancelRefresh(sourceId: String) = withContext(Dispatchers.IO) {
    scheduler.cancel(sourceId)
    db.withTransaction {
      db.sources().get(sourceId)?.let {
        db.sources().update(it.copy(scanGeneration = null, scanStarted = null))
      }
    }
    owed.remove(sourceId)
    indexer.forget(sourceId)
  }

  /** Sources that are scanned but whose follow-ups wait for playback to end. */
  private val owed: MutableSet<String> = ConcurrentHashMap.newKeySet()

  /** True when the last [scanNow] of [sourceId] left work behind because something plays. */
  internal fun isDeferred(sourceId: String) = indexer.isPaused(sourceId) || sourceId in owed

  /**
   * The work of one refresh: scan, then follow-ups that need a fresh catalogue. It never waits for
   * playback to end; [isDeferred] says that it has to run again.
   */
  internal suspend fun scanNow(sourceId: String): Boolean {
    val ok = owed.remove(sourceId) || indexer.scan(sourceId)
    if (indexer.isPaused(sourceId)) return false
    if (playback.isPlaying) {
      owed.add(sourceId)
      return ok
    }
    quietly { archives.migrateIdentities() }
    // Once for a whole Refresh All: after its last source.
    if (!progress.value.isRunning) quietly { archives.autoBackup() }
    quietly { enrichPending() }
    return ok
  }

  /** A follow-up that fails leaves the scan result standing and runs again after the next scan. */
  private suspend fun quietly(block: suspend () -> Unit) {
    try {
      block()
    } catch (error: CancellationException) {
      throw error
    } catch (_: Exception) {
    }
  }

  // Catalogue

  fun titles(kind: Kind? = null, sort: TitleSort = TitleSort.NAME, pageSize: Int = 40): Flow<PagingData<TitleSummary>> =
    Pager(PagingConfig(pageSize = pageSize, enablePlaceholders = false, maxSize = pageSize * 6)) {
      val dao = db.titles()
      when (sort) {
        TitleSort.NAME -> dao.byName(kind?.id)
        TitleSort.RECENTLY_ADDED -> dao.byAdded(kind?.id)
        TitleSort.YEAR -> dao.byYear(kind?.id)
        TitleSort.RATING -> dao.byRating(kind?.id)
      }
    }.flow.map { page -> page.map { it.summary() } }

  fun recentlyAdded(kind: Kind? = null, limit: Int = 30): Flow<List<TitleSummary>> =
    db.titles().recentlyAdded(kind?.id, limit).map { rows -> rows.map { it.summary() } }

  fun watchlist(limit: Int = 100): Flow<List<TitleSummary>> =
    changes("personal", "titles", "metadata").map {
      summaries(personal.load().watchlist.sorted()).values.sortedByDescending { it.latestAdded }.take(limit)
    }.distinctUntilChanged()

  /** Unfinished titles, the most recently played first, one entry per title. */
  fun continueWatching(limit: Int = 20): Flow<List<ContinueWatching>> =
    changes("history", "files", "titles", "metadata", "personal").map {
      val watched = personal.load().watched
      val latest = db.history().recent(HISTORY_WINDOW)
        .distinctBy { it.titleId }
        .filter {
          it.titleId !in watched && it.seconds >= 5 && (it.duration == 0.0 || it.duration > it.seconds + 10)
        }
        .take(limit)
      val titles = summaries(latest.map { it.titleId })
      latest.mapNotNull { row ->
        val title = titles[row.titleId] ?: return@mapNotNull null
        ContinueWatching(
          title, row.fileUrl, row.name, row.season, row.episode, row.seconds, row.duration, row.updated,
        )
      }
    }.distinctUntilChanged()

  suspend fun title(titleId: String): TitleDetail? = withContext(Dispatchers.IO) {
    val (files, row, state) = db.withTransaction {
      val entity = db.titles().get(titleId) ?: return@withTransaction null
      val sources = db.sources().all().associateBy { it.id }
      Triple(writer.title(entity, sources), db.metadata().get(titleId), state(personal.load(), titleId))
    } ?: return@withContext null
    // The Discovery details are in another database, so they are read outside the transaction.
    val title = files.copy(metadata = metadata.read(row))
    TitleDetail(title, state, title.posterUrl)
  }

  /** [title] again after every change to its files, metadata, history or personal state. */
  fun observeTitle(titleId: String): Flow<TitleDetail?> =
    changes("titles", "files", "metadata", "history", "personal").map { title(titleId) }.distinctUntilChanged()

  suspend fun seriesOutline(titleId: String): SeriesOutline? =
    title(titleId)?.title?.takeIf { it.kind == Kind.SERIES }?.let { SeriesOutline(it) }

  /**
   * Hands the catalogue to search, filters or picks one batch at a time, on a background thread.
   * The caller keeps only what it needs. Titles carry their TMDB summary but not cast, episodes,
   * season counts or the trailer; [title] has those.
   */
  suspend fun forEachTitleBatch(batchSize: Int = 400, block: suspend (List<Title>) -> Unit) =
    withContext(Dispatchers.IO) { CatalogueReader(db, discovery.discovery()).forEach(batchSize.coerceIn(1, SQL_CHUNK), block) }

  /** How many titles [forEachTitleBatch] will hand out, for progress. */
  suspend fun titleCount(): Int = withContext(Dispatchers.IO) { db.titles().count() }

  /**
   * A number that grows with every change to titles, files or metadata, or -1 when unknown. A
   * catalogue saved with it is current while it stays the same.
   */
  suspend fun catalogueGeneration(): Long =
    withContext(Dispatchers.IO) { runCatching { db.catalogueState().generation() }.getOrNull() ?: -1L }

  /**
   * When each title with playback history was last played. History edits do not move the catalogue
   * generation, so a launch compares this with its saved records.
   */
  suspend fun lastPlayedByTitle(): Map<String, Long> =
    withContext(Dispatchers.IO) { db.history().lastPlayedByTitle().associate { it.titleId to it.updated } }

  /** Emits once, then after any change to the indexed files, titles or metadata. */
  fun catalogueChanges(): Flow<Unit> = changes("titles", "files", "metadata")

  /** List rows for known ids, for example a saved Home. Ids that no longer exist are left out. */
  suspend fun titleSummaries(ids: List<String>): Map<String, TitleSummary> =
    withContext(Dispatchers.IO) { summaries(ids) }

  // Franchises

  /**
   * The franchises of [catalogue]: derived again, a moment after any change to titles, files, metadata,
   * collections, history or personal data, and never while something plays.
   */
  @OptIn(FlowPreview::class)
  fun franchises(catalogue: FranchiseCatalogue): Flow<FranchiseSet> = flow {
    emitAll(
      changes("titles", "files", "metadata", "history", "personal", "collections", "collection_parts")
        .debounce(franchiseSettle)
        .mapLatest {
          playback.awaitIdle()
          franchiseStore.derive(catalogue, personal.load())
        },
    )
  }.distinctUntilChanged()

  /**
   * One low-priority step of the franchise backfill: up to [limit] TMDB requests (collections, then matched
   * movies without franchise facts). Does nothing without a token, and stops before any request when
   * something plays or indexing runs. The database is its state, so it resumes after a restart.
   */
  suspend fun backfillFranchises(catalogue: FranchiseCatalogue, limit: Int = 20): Int = withContext(Dispatchers.IO) {
    backfilling.withLock {
      val token = tokens.read()
      if (token.isEmpty() || tmdb.tokenRefused.value || !isIdle() || tmdb.pausedForMillis() > 0) return@withLock 0
      franchiseStore.backfill(catalogue, token, limit, ::isIdle)
    }
  }

  /**
   * How long TMDB asked for no requests (HTTP 429), in milliseconds; 0 when it did not. The pause covers
   * every TMDB request of this repository, lookups and the franchise backfill alike.
   */
  fun tmdbPausedForMillis(): Long = tmdb.pausedForMillis()

  /** Matched movies that still wait for their franchise facts. */
  suspend fun franchiseBackfillRemaining(): Int = withContext(Dispatchers.IO) { franchiseStore.remaining() }

  // Remembered audio and subtitle picks of this device. They are not part of an export: the Mac's archive
  // has no place for them (its player state holds one audio and one subtitle language only).

  suspend fun trackChoices(titleId: String): List<SavedTrackChoice> = withContext(Dispatchers.IO) {
    db.trackChoices().forTitle(titleId).map {
      SavedTrackChoice(it.kind == SUBTITLE_KIND, it.off, it.language, it.label, it.codec, it.channels, it.forced)
    }
  }

  suspend fun saveTrackChoice(titleId: String, choice: SavedTrackChoice) = withContext(Dispatchers.IO) {
    db.trackChoices().put(
      TrackChoiceEntity(
        titleId, if (choice.subtitle) SUBTITLE_KIND else AUDIO_KIND, choice.off, choice.language, choice.label,
        choice.codec, choice.channels, choice.forced, clock(),
      ),
    )
  }

  /** What players found in the releases that played, for the language badges. */
  suspend fun releaseTracks(): List<SavedReleaseTracks> = withContext(Dispatchers.IO) {
    db.releaseTracks().all().map { SavedReleaseTracks(it.url, it.titleId, it.audio.codes(), it.subtitles.codes()) }
  }

  suspend fun saveReleaseTracks(tracks: SavedReleaseTracks) = withContext(Dispatchers.IO) {
    db.releaseTracks().put(
      ReleaseTracksEntity(
        tracks.url, tracks.titleId, tracks.audio.distinct().joinToString(","), tracks.subtitles.distinct().joinToString(","),
        clock(),
      ),
    )
  }

  /** Emits once, then after a release's languages are saved. The catalogue generation does not move. */
  fun releaseTrackChanges(): Flow<Unit> = changes("release_tracks")

  private fun String.codes() = split(',').filter { it.isNotBlank() }

  suspend fun clearTrackChoices(titleId: String) = withContext(Dispatchers.IO) { db.trackChoices().clear(titleId) }

  // App settings of this device. They are not part of an export.

  suspend fun appSetting(name: String): String? = withContext(Dispatchers.IO) { personal.extra("tv.$name") }

  suspend fun setAppSetting(name: String, value: String?) =
    withContext(Dispatchers.IO) { personal.setExtra("tv.$name", value) }

  // Personal data

  /** Watchlist, ratings and the rest, without playback history. */
  val personalData: Flow<EntertainmentPersonalData> = personal.observe().distinctUntilChanged()

  private suspend fun change(edit: (EntertainmentPersonalData) -> EntertainmentPersonalData) {
    withContext(Dispatchers.IO) { personal.update(edit) }
  }

  /** One edit of collections and other personal data, in one transaction. Playback history is not part of it. */
  suspend fun editPersonal(edit: (EntertainmentPersonalData) -> EntertainmentPersonalData) = change(edit)

  private fun Set<String>.toggled(value: String) = if (value in this) this - value else this + value

  suspend fun toggleWatchlist(titleId: String) = change { it.copy(watchlist = it.watchlist.toggled(titleId)) }

  suspend fun toggleWatched(titleId: String) = change { it.copy(watched = it.watched.toggled(titleId)) }

  /** An explicit set, so a repeated or concurrent request cannot flip the mark back. */
  suspend fun setWatched(titleId: String, watched: Boolean) =
    change { it.copy(watched = if (watched) it.watched + titleId else it.watched - titleId) }

  /**
   * Follows a series, or stops. The episodes it has now count as known, as on the Mac: only later ones
   * are new.
   */
  suspend fun setFollowed(titleId: String, followed: Boolean) {
    val known = if (followed) episodeIds(titleId) else emptySet()
    change {
      it.copy(
        followed = if (followed) it.followed + titleId else it.followed - titleId,
        knownEpisodeIDs = it.knownEpisodeIDs + known,
      )
    }
  }

  /** The viewer saw the episodes of a followed series, so none of them is new any more. */
  suspend fun episodesSeen(titleId: String) {
    val data = withContext(Dispatchers.IO) { personal.load() }
    if (titleId !in data.followed) return
    val unseen = episodeIds(titleId) - data.knownEpisodeIDs
    if (unseen.isNotEmpty()) change { it.copy(knownEpisodeIDs = it.knownEpisodeIDs + unseen) }
  }

  private suspend fun episodeIds(titleId: String): Set<String> =
    title(titleId)?.title?.versions.orEmpty().mapTo(HashSet()) { HomeRows.episodeId(it.media.entry.name) }

  suspend fun playerState(): PlayerPersonalState =
    withContext(Dispatchers.IO) { archives.playerState() ?: PlayerPersonalState() }

  suspend fun updatePlayerState(edit: (PlayerPersonalState) -> PlayerPersonalState) =
    withContext(Dispatchers.IO) { archives.updatePlayerState(edit) }

  /** 1 to 5 stars; null removes the rating. */
  suspend fun setRating(titleId: String, stars: Int?) = change {
    val ratings = it.ratings.orEmpty()
    val next = if (stars == null) ratings - titleId else ratings + (titleId to stars.coerceIn(1, 5))
    it.copy(ratings = next.ifEmpty { null })
  }

  /** Blank text removes the note. */
  suspend fun setNote(titleId: String, text: String) = change {
    var cleaned = text.trim()
    if (cleaned.length > MAXIMUM_NOTE) {
      // Do not cut a surrogate pair in half.
      val end = if (cleaned[MAXIMUM_NOTE - 1].isHighSurrogate()) MAXIMUM_NOTE - 1 else MAXIMUM_NOTE
      cleaned = cleaned.substring(0, end)
    }
    val notes = it.notes.orEmpty()
    val next = if (cleaned.isEmpty()) notes - titleId else notes + (titleId to cleaned)
    it.copy(notes = next.ifEmpty { null })
  }

  /** Like and dislike are exclusive toggles; "Not tonight" hides a title for one evening. */
  suspend fun react(titleId: String, reaction: Reaction) {
    val kind = when (reaction) {
      Reaction.LIKE -> RecommendationReaction.LIKE
      Reaction.DISLIKE -> RecommendationReaction.DISLIKE
      Reaction.NOT_TONIGHT -> RecommendationReaction.NOT_TONIGHT
    }
    change { it.reacting(kind, titleId, clock()) }
  }

  /** Thumbs down, up or love; null clears it, and the stars apply again. */
  suspend fun setThumb(titleId: String, thumb: Thumb?) = change { it.settingThumb(titleId, thumb) }

  suspend fun setTitleQuality(titleId: String, quality: String?) = change {
    val map = it.titleQualities.orEmpty()
    val next = if (quality == null) map - titleId else map + (titleId to quality)
    it.copy(titleQualities = next.ifEmpty { null })
  }

  /** Edits the Home choices the Mac also keeps; [edit] runs inside the write's transaction. */
  suspend fun updateHomeCategories(edit: (HomeCategoryPreferences) -> HomeCategoryPreferences) =
    change { it.copy(homeCategories = edit(it.homeCategories ?: HomeCategoryPreferences())) }

  // Playback

  suspend fun saveProgress(fileUrl: String, seconds: Double, duration: Double) = withContext(Dispatchers.IO) {
    if (seconds.isFinite() && duration.isFinite() && seconds >= 0 && duration >= 0) {
      db.withTransaction {
        db.history().put(listOf(HistoryEntity(fileUrl, seconds, duration, clock())))
      }
    }
  }

  /** Marks the file finished, and a movie watched. */
  suspend fun playbackEnded(fileUrl: String) = withContext(Dispatchers.IO) {
    db.withTransaction {
      val file = db.files().get(listOf(fileUrl)).firstOrNull()
      if (file != null && db.titles().get(file.titleId)?.kind == Kind.MOVIE.id) {
        personal.update { it.copy(watched = it.watched + file.titleId) }
      }
      db.history().get(fileUrl)?.let {
        db.history().put(listOf(it.copy(seconds = it.duration, updated = clock())))
      }
    }
  }

  /**
   * Forgets where unfinished files stopped: those of [titleId], or all of them. Files, finished
   * records, watched marks and the other personal data stay. Returns the titles it changed.
   */
  suspend fun clearContinueWatching(titleId: String? = null): Set<String> = withContext(Dispatchers.IO) {
    db.withTransaction {
      val watched = personal.load().watched
      val rows = db.history().unfinished().filter { it.titleId !in watched && (titleId == null || it.titleId == titleId) }
      rows.map { it.fileUrl }.chunked(SQL_CHUNK).forEach { db.history().delete(it) }
      clears.record(titleId, clock())
      rows.mapNotNullTo(HashSet()) { it.titleId }
    }
  }

  /** When Continue Watching was last cleared for [titleId]; 0 for never. */
  suspend fun continueClearedAt(titleId: String): Long = withContext(Dispatchers.IO) { clears.at(titleId) }

  /**
   * Saves the result of a playback that began at [session] (0: unknown), and marks the file finished when
   * it [ended]. [next] gets the saved position and length in seconds and returns the new ones, or null to
   * save nothing. The check against a clear of Continue Watching and the write are one transaction.
   * Returns whether the result was saved.
   */
  suspend fun recordPlayback(
    titleId: String, fileUrl: String, session: Long, ended: Boolean, next: (Pair<Double, Double>?) -> Pair<Double, Double>?,
  ): Boolean = withContext(Dispatchers.IO) {
    db.withTransaction {
      if (session > 0 && session <= clears.at(titleId)) return@withTransaction false
      val (seconds, duration) = next(playbackPosition(fileUrl)) ?: return@withTransaction false
      saveProgress(fileUrl, seconds, duration)
      if (ended) playbackEnded(fileUrl)
      true
    }
  }

  /** The saved position and length in seconds. */
  suspend fun playbackPosition(fileUrl: String): Pair<Double, Double>? = withContext(Dispatchers.IO) {
    db.history().get(fileUrl)?.let { it.seconds to it.duration }
  }

  /** Intro and credits times by file URL, as imported from a Mac export. */
  suspend fun skipMarkers(): Map<String, SkipMarkers> = withContext(Dispatchers.IO) { archives.skipMarkers() }

  // Metadata

  suspend fun hasToken(): Boolean = withContext(Dispatchers.IO) { tokens.read().isNotEmpty() }
  suspend fun setToken(token: String) = withContext(Dispatchers.IO) {
    tokens.save(token)
    tmdb.forgetRefusal()
  }

  /** Saves what a person typed: a token or an API key, unless TMDB refuses it. */
  suspend fun enterToken(token: String) {
    val cleaned = token.trim()
    require(cleaned.isEmpty() || tmdb.accepts(cleaned) != false) {
      "TMDB refused this token. Copy the API Read Access Token or the API Key from themoviedb.org, Settings, API."
    }
    setToken(cleaned)
  }

  /** TMDB refused the saved token, so no title gets its details. */
  val tokenRefused: StateFlow<Boolean> get() = tmdb.tokenRefused
  suspend fun clearToken() = setToken("")

  /**
   * Looks one title up when needed, for example as its page opens. Without a token, or with one
   * that TMDB refused, it returns what is stored. Throws [AmbiguousMatchException], [TmdbException] or [IOException] when the lookup fails.
   */
  suspend fun loadMetadata(titleId: String, refresh: Boolean = false): Metadata? = withContext(Dispatchers.IO) {
    val detail = title(titleId) ?: return@withContext null
    val token = tokens.read()
    if (token.isEmpty() || tmdb.tokenRefused.value) return@withContext detail.title.metadata
    metadata.lookup(detail.title, correction(detail.title), token, refresh)
  }

  /**
   * Looks up a bounded number of new titles, those of [priority] first. Stops at the first token,
   * quota or network problem, and as soon as playback or indexing starts: that is checked before
   * every TMDB request, not only between titles.
   */
  suspend fun enrichPending(limit: Int = 50, priority: List<String> = emptyList()): Int = withContext(Dispatchers.IO) {
    enriching.withLock {
      val token = tokens.read()
      if (token.isEmpty() || tmdb.tokenRefused.value || playback.isPlaying || tmdb.pausedForMillis() > 0 || clock() < outageUntil) return@withLock 0
      lookingUp.value = true
      try {
        var found = 0
        var failures = 0
        val fresh = pendingLookups(limit, priority)
        val stale = staleLookups(minOf(limit - fresh.size, STALE_PER_BATCH), priority).toSet()
        for (id in fresh + stale) {
          if (!isIdle()) break
          val title = title(id)?.title ?: continue
          try {
            if (metadata.lookup(title, correction(title), token, refresh = id in stale, idle = ::isIdle) != null) found++
            failures = 0
          } catch (_: NotIdleException) {
            break
          } catch (_: AmbiguousMatchException) {
            // Recorded with a retry time; Correct Match settles it. TMDB answered, so it is up.
            failures = 0
          } catch (error: TmdbException) {
            // A title that now waits a day does not stop the others; a token or quota problem stops all.
            if (!error.waitsADay) break
            if (error.status in 500..599) failures++ else failures = 0
          } catch (_: InterruptedIOException) {
            // A timeout: recorded the same way.
            failures++
          } catch (_: IOException) {
            break
          }
          // This many in a row means TMDB is down: the other titles are left as they were, for later.
          if (failures >= OUTAGE_FAILURES) {
            outageUntil = clock() + OUTAGE_PAUSE
            break
          }
        }
        found
      } finally {
        lookingUp.value = false
      }
    }
  }

  /**
   * One step of the bulk pass, at most [pages] of TMDB's lists, matched on this device ([BulkPass]). It
   * keeps the rules of every lookup: a token, no request while something plays or a source is read, one
   * request at a time, and no request during a pause that TMDB asked for.
   */
  suspend fun bulkMatch(pages: Int = 50): BulkStep = withContext(Dispatchers.IO) {
    enriching.withLock {
      val token = tokens.read()
      if (token.isEmpty() || tmdb.tokenRefused.value || !isIdle() || tmdb.pausedForMillis() > 0 || clock() < bulkAfter) return@withLock BulkStep.NONE
      if (!bulk.isDue()) return@withLock BulkStep.NONE
      lookingUp.value = true
      try {
        bulk.step(token, pages, ::isIdle)
      } catch (_: NotIdleException) {
        BulkStep.NONE
      } catch (error: IOException) {
        // A pause has its own clock, and a refused token stops everything until a new one is saved.
        if ((error as? TmdbException)?.status !in listOf(401, 429)) bulkAfter = clock() + OUTAGE_PAUSE
        BulkStep.NONE
      } finally {
        lookingUp.value = false
      }
    }
  }

  /** Titles that TMDB was asked about and did not match. */
  suspend fun unmatchedTitles(): Set<String> = withContext(Dispatchers.IO) { db.metadata().unmatched().toHashSet() }

  /** The last recorded play of every file that is still on a server, newest first. */
  suspend fun playbackHistory(): List<HistoryFileRow> = withContext(Dispatchers.IO) { db.history().recent(Int.MAX_VALUE) }

  /** True when at least one of [ids] still waits for its TMDB details (not looked up, or its retry time passed). */
  suspend fun anyNeedingMetadata(ids: List<String>): Boolean = withContext(Dispatchers.IO) {
    val now = clock()
    ids.chunked(SQL_CHUNK).any { db.titles().stillNeedingMetadata(it, now).isNotEmpty() }
  }

  /** Nothing plays and no source is queued or scanning. */
  private fun isIdle(): Boolean = !playback.isPlaying && !progress.value.isRunning

  private suspend fun pendingLookups(limit: Int, priority: List<String>): List<String> {
    val now = clock()
    val first = LinkedHashSet<String>()
    for (chunk in priority.chunked(SQL_CHUNK)) {
      if (first.size >= limit) break
      val due = db.titles().stillNeedingMetadata(chunk, now).toHashSet()
      chunk.filterTo(first) { it in due }
    }
    // Then the newest and the most voted by turns.
    val voted = db.titles().votedSummaries(now, limit)
    db.titles().needingMetadata(now, limit).forEachIndexed { at, id ->
      first.add(id)
      voted.getOrNull(at)?.let(first::add)
    }
    return first.take(limit)
  }

  /**
   * Stale details to ask for again, at most a few per batch so that an upgrade never refetches the
   * library at once. Titles of [priority] and titles the viewer watched or judged go first, since
   * recommendations learn from them.
   */
  private suspend fun staleLookups(limit: Int, priority: List<String>): List<String> {
    if (limit <= 0) return emptyList()
    val cutoff = clock() - MetadataService.FRESHNESS
    val stamps = discovery.discovery().stamps().associateBy { it.titleId }
    // No details, or those of another match, are the oldest of all.
    val due = db.titles().matched()
      .map { title -> title.titleId to (stamps[title.titleId]?.takeIf { it.providerId == title.providerId }?.fetchedAt) }
      .filter { (_, fetched) -> fetched == null || fetched <= cutoff }
      .sortedBy { (_, fetched) -> fetched ?: Long.MIN_VALUE }
      .mapTo(LinkedHashSet()) { it.first }
    if (due.isEmpty()) return emptyList()
    val data = personal.load()
    val known = LinkedHashSet(priority)
    known += data.watched
    known += data.ratings.orEmpty().keys
    known += data.recommendationFeedback?.liked.orEmpty()
    known += db.history().lastPlayedByTitle().map { it.titleId }
    return (known.filter { it in due } + due).distinct().take(limit)
  }

  /**
   * TMDB titles for a name, best first. Empty without a token. Throws [TmdbException] or
   * [IOException] when the search fails.
   */
  suspend fun searchMatches(name: String, year: String?, kind: Kind, limit: Int = 6): List<MatchCandidate> =
    withContext(Dispatchers.IO) {
      val cleaned = name.trim()
      val token = tokens.read()
      if (token.isEmpty() || cleaned.isEmpty() || cleaned.length > 300) return@withContext emptyList()
      metadata.candidates(cleaned, year?.takeIf(yearPattern::matches), kind, limit.coerceIn(1, 20), token)
    }

  /** See [MetadataService]: [write] runs only if the title still has files and this correction. */
  private suspend fun whileCurrent(titleId: String, correction: MatchCorrection?, write: suspend () -> Unit): Boolean =
    db.withTransaction {
      val urls = db.files().forTitle(titleId).map { it.url }
      val corrections = personal.load().matchCorrections
      if (urls.isEmpty() || urls.firstNotNullOfOrNull(corrections::get) != correction) return@withTransaction false
      write()
      true
    }

  private suspend fun correction(title: Title): MatchCorrection? {
    val corrections = personal.load().matchCorrections
    return title.versions.firstNotNullOfOrNull { corrections[it.id] }
  }

  /**
   * Files a title under another name, year or kind, and moves its personal data with it. Throws
   * [IllegalArgumentException], changing nothing, when the files would not all land in one title.
   * Returns the title's id afterwards, or null when it has no files.
   */
  suspend fun correctMatch(titleId: String, name: String, year: String?, kind: Kind, providerId: Int? = null): String? =
    withContext(Dispatchers.IO) {
      val cleaned = name.trim()
      require(
        cleaned.isNotEmpty() && cleaned.length <= 300 && (providerId == null || providerId > 0) &&
          (year == null || yearPattern.matches(year))
      ) { "Enter a title, an optional four-digit year, and a positive TMDB ID." }
      db.withTransaction {
        val urls = db.files().forTitle(titleId).map { it.url }
        if (urls.isEmpty()) return@withTransaction null
        val correction = MatchCorrection(cleaned, year, kind, providerId)
        archives.backupBeforeCorrection()
        personal.update {
          it.copy(matchCorrections = it.matchCorrections + urls.associateWith { correction })
        }
        writer.regroup(urls)
        // The grouping decides the new id (it may take a year from the file name).
        val next = urls.chunked(SQL_CHUNK).flatMapTo(HashSet()) { chunk -> db.files().get(chunk).map { it.titleId } }
        require(next.size == 1) {
          "These files would split into ${next.size} titles. Enter a year, or correct them one title at a time."
        }
        personal.update { it.moveTitle(titleId, next.single()) }
        clears.move(titleId, next.single())
        next.single()
      }
    }

  // Import, export and setup

  fun readArchive(bytes: ByteArray): EntertainmentArchive = archives.read(bytes)
  fun previewImport(archive: EntertainmentArchive): ImportPreview = archives.preview(archive)

  /** Applies an archive and queues a refresh of the sources it adds. */
  suspend fun importArchive(archive: EntertainmentArchive, mode: ImportMode) = withContext(Dispatchers.IO) {
    archives.apply(archive, mode).forEach(::refresh)
  }

  suspend fun exportArchive(): ByteArray = withContext(Dispatchers.IO) { archives.export() }

  /** Backup files written before imports and corrections and after scans, newest first. */
  fun backupFiles(): List<File> = archives.backupFiles()

  /** A new, stopped server. The Setup screen calls `start()` and `stop()`. */
  fun setupServer(): SetupServer =
    SetupServer(setupActions, { context.assets.open("setup/index.html").use { it.readBytes() } })

  internal val setupActions = object : SetupActions {
    override suspend fun overview(): SetupOverview {
      val progress = progress.value.sources
      return SetupOverview(
        hasToken(),
        db.sources().all().map {
          val running = progress[it.id]
          SetupSource(
            it.id, it.name, it.url, db.files().count(it.id), running?.state?.name, running?.folders ?: 0,
            running?.failedFolders ?: it.failedFolders, running?.error ?: it.lastError,
          )
        },
      )
    }

    override suspend fun setToken(token: String) = this@MyraRepository.enterToken(token)

    override suspend fun addSource(name: String, url: String) {
      testSource(url)
      refresh(this@MyraRepository.addSource(name, url).id)
    }

    override suspend fun removeSource(id: String) = this@MyraRepository.removeSource(id)
    override suspend fun refreshAll() = this@MyraRepository.refreshAll()

    override suspend fun importArchive(archive: EntertainmentArchive, mode: ImportMode) =
      this@MyraRepository.importArchive(archive, mode)

    override fun preview(archive: EntertainmentArchive) = previewImport(archive)
    override suspend fun exportArchive() = this@MyraRepository.exportArchive()
  }

  // Helpers

  private suspend fun summaries(ids: List<String>): Map<String, TitleSummary> =
    ids.chunked(SQL_CHUNK).flatMap { db.titles().rows(it) }.associate { it.id to it.summary() }

  /** Emits once now, then after any change to [tables]. */
  private fun changes(vararg tables: String): Flow<Unit> = callbackFlow {
    val observer = object : InvalidationTracker.Observer(tables) {
      override fun onInvalidated(tables: Set<String>) {
        trySend(Unit)
      }
    }
    withContext(Dispatchers.IO) { db.invalidationTracker.addObserver(observer) }
    trySend(Unit)
    awaitClose { db.invalidationTracker.removeObserver(observer) }
  }.conflate()

  private fun state(data: EntertainmentPersonalData, id: String) = TitleState(
    inWatchlist = id in data.watchlist,
    watched = id in data.watched,
    followed = id in data.followed,
    rating = data.ratings?.get(id),
    note = data.notes?.get(id),
    liked = data.effectiveThumb(id)?.isPositive == true,
    disliked = data.effectiveThumb(id) == Thumb.DOWN,
    preferredQuality = data.titleQualities?.get(id),
  )

  private fun SourceEntity.source() = Source(
    id, name, url, lastScan, lastProblem, lastError, failedFolders, consecutiveFailures,
    library ?: SourceLibraries.defaultFor(name, url),
  )

  private fun TitleRow.summary() = TitleSummary(
    id, name, year, if (kind == Kind.SERIES.id) Kind.SERIES else Kind.MOVIE,
    MetadataService.image("w342", posterPath) ?: artworkUrl, rating, latestAdded,
    MetadataService.image("w1280", backdropPath), overview.orEmpty(),
    genres?.let { dataJson.decodeFromString(ListSerializer(String.serializer()), it) }.orEmpty(),
    language.orEmpty(), runtimeMinutes,
  )

  companion object {
    private const val MAXIMUM_NOTE = 5_000
    private const val HISTORY_WINDOW = 500
    /** Server errors and timeouts in a row that end a batch, and how long lookups then rest. */
    const val OUTAGE_FAILURES = 3
    const val OUTAGE_PAUSE = 10 * 60_000L
    private const val STALE_PER_BATCH = 5
    private const val AUDIO_KIND = 0
    private const val SUBTITLE_KIND = 1
    private val yearPattern = Regex("(19|20)[0-9]{2}")

    @Volatile private var instance: MyraRepository? = null

    /** The real repository over a caller's database, for tests and benchmarks of other modules. */
    fun over(
      context: Context, db: MyraDatabase, backups: File,
      discovery: DiscoveryDatabase = DiscoveryDatabase.open(context),
    ): MyraRepository =
      MyraRepository(
        context, db, discovery,
        object : TokenStore {
          override fun read() = ""
          override fun save(token: String) {}
        },
        object : RefreshScheduler {
          override fun enqueue(sourceId: String, replace: Boolean) {}
          override fun cancel(sourceId: String) {}
        },
        backups,
      )

    fun get(context: Context): MyraRepository =
      instance ?: synchronized(this) {
        instance ?: context.applicationContext.let { app ->
          MyraRepository(
            app, MyraDatabase.open(app), DiscoveryDatabase.open(app), EncryptedTokenStore(app), RefreshWorker.Scheduler(app),
            File(app.filesDir, "backups"), playback = PlaybackGate.shared,
          ).also { instance = it }
        }
      }
  }
}
