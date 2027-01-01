package com.mehedee.myra.tv.data

import android.content.Context
import androidx.room.Room
import androidx.room.withTransaction
import com.mehedee.myra.tv.core.EntertainmentPersonalData
import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.core.PlayerPersonalState
import com.mehedee.myra.tv.core.Title
import com.mehedee.myra.tv.data.check.CheckProgress
import com.mehedee.myra.tv.data.check.DirectoryFetcher
import com.mehedee.myra.tv.data.check.FolderCheck
import com.mehedee.myra.tv.data.check.ServerStatus
import com.mehedee.myra.tv.data.check.serverOf
import com.mehedee.myra.tv.data.db.HistoryEntity
import com.mehedee.myra.tv.data.db.MyraDatabase
import com.mehedee.myra.tv.data.db.SQL_CHUNK
import com.mehedee.myra.tv.data.db.TrackChoiceEntity
import com.mehedee.myra.tv.data.library.Channel
import com.mehedee.myra.tv.data.library.LibraryInfo
import com.mehedee.myra.tv.data.library.LibraryStore
import com.mehedee.myra.tv.data.library.TitleOrder
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

/** What the Mac sends once: where films stopped, the Watchlist and what was watched. */
@Serializable
data class PersonalPush(
  val watchlist: List<String> = emptyList(),
  val watched: List<String> = emptyList(),
  val history: List<Position> = emptyList(),
) {
  @Serializable
  data class Position(val url: String, val seconds: Double, val duration: Double = 0.0, val updated: Long)
}

/** The library on disk together with the personal data of this TV. */
class MyraLibrary(
  private val db: MyraDatabase,
  val store: LibraryStore,
  val playback: PlaybackGate = PlaybackGate(),
  private val fetcher: DirectoryFetcher = DirectoryFetcher(),
  private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
  private val clock: () -> Long = System::currentTimeMillis,
) {
  private val personal = PersonalStore(db)
  private val clears = ContinueClears(personal)

  /** Emits once the library is open, then after every change to it or to the personal data. */
  val changes: Flow<Unit> =
    combine(store.state, db.history().changes(), db.personal().observe()) { _, _, _ -> }.onStart { store.load() }

  // Library

  suspend fun channels(): List<Channel> = store.read { it.channels() }.orEmpty()

  suspend fun channelPage(channel: Long, order: TitleOrder, kind: Kind?, offset: Int, limit: Int): List<TitleSummary> =
    store.read { it.channelPage(channel, order, kind, offset, limit) }.orEmpty()

  suspend fun newest(limit: Int): List<TitleSummary> = store.read { it.newest(limit) }.orEmpty()

  suspend fun search(text: String, limit: Int = 60): List<TitleSummary> = store.read { it.search(text, limit) }.orEmpty()

  suspend fun summaries(keys: List<String>): List<TitleSummary> = store.read { it.summaries(keys) }.orEmpty()

  /** A title with its files and where each of them stopped. */
  suspend fun title(key: String): Title? {
    val title = store.read { it.title(key) } ?: return null
    val played = title.versions.map { it.id }.chunked(SQL_CHUNK).flatMap { db.history().get(it) }.associateBy { it.fileUrl }
    if (played.isEmpty()) return title
    return title.copy(versions = title.versions.map { version ->
      played[version.id]?.let { version.copy(progressSeconds = it.seconds, duration = it.duration, lastPlayed = it.updated) } ?: version
    })
  }

  /** Titles whose last played file stopped part way, latest first. */
  suspend fun continueWatching(limit: Int): List<ContinueWatching> {
    val watched = personal.load().watched
    val rows = db.history().recent(HISTORY_WINDOW, 0)
    val latest = store.read { library ->
      // The last file of a title decides: a finished one does not bring an older one back.
      val seen = HashSet<String>()
      rows.asSequence().mapNotNull { row -> library.locate(row.fileUrl)?.let { row to it } }
        .filter { (row, file) -> seen.add(file.titleKey) && file.titleKey !in watched && isUnfinished(row) }
        .take(limit).toList()
    }.orEmpty()
    val titles = summaries(latest.map { it.second.titleKey }).associateBy { it.id }
    return latest.mapNotNull { (row, file) ->
      val title = titles[file.titleKey] ?: return@mapNotNull null
      ContinueWatching(title, row.fileUrl, file.name, file.season, file.episode, row.seconds, row.duration, row.updated)
    }
  }

  private fun isUnfinished(row: HistoryEntity) = row.seconds >= 5 && (row.duration == 0.0 || row.duration > row.seconds + 10)

  // Receiving

  /** Takes a library from the Mac into use. A running check would write into the old one, so it ends first. */
  suspend fun install(file: File, build: String? = null): LibraryInfo = checking.withLock {
    endCheck()
    store.install(file, build)
  }

  suspend fun personalImported(): Boolean = personal.extra(IMPORTED) != null

  /** Adds what the Mac knows, once. What this TV played later stays. False when it was done before. */
  suspend fun importPersonal(push: PersonalPush): Boolean = db.withTransaction {
    if (personalImported()) return@withTransaction false
    personal.update { it.copy(watchlist = it.watchlist + push.watchlist, watched = it.watched + push.watched) }
    for (part in push.history.filter { it.seconds.isFinite() && it.duration.isFinite() && it.seconds >= 0 && it.duration >= 0 }.chunked(SQL_CHUNK)) {
      val own = db.history().get(part.map { it.url }).associateBy { it.fileUrl }
      db.history().put(part.filter { (own[it.url]?.updated ?: Long.MIN_VALUE) < it.updated }.map { HistoryEntity(it.url, it.seconds, it.duration, it.updated) })
    }
    personal.setExtra(IMPORTED, clock().toString())
    true
  }

  // Checking for new

  private val checking = Mutex()
  private var check: Job? = null
  private val progress = MutableStateFlow<CheckProgress?>(null)
  /** The running check, or how the last one ended. */
  val checkProgress: StateFlow<CheckProgress?> = progress

  fun checkChannel(channel: Long) = check("channel:$channel") { it.channel(channel) }

  fun checkTitle(key: String) = check("title:$key") { it.title(key) }

  private fun check(target: String, run: suspend (FolderCheck) -> Unit) {
    scope.launch {
      checking.withLock {
        endCheck()
        check = scope.launch {
          progress.value = CheckProgress(target)
          val folders = FolderCheck(store, fetcher, playback, clock) { progress.value = it.copy(target = target) }
          try {
            run(folders)
          } catch (error: CancellationException) {
            throw error
          } catch (_: Exception) {
            // A full disk, for example. What was saved before stays.
            progress.value = progress.value?.let { it.copy(failed = it.failed + 1) }
          } finally {
            progress.value = progress.value?.copy(running = false)
          }
        }
      }
    }
  }

  /** What was saved before the stop stays; the next check takes up the rest. */
  suspend fun stopCheck() = checking.withLock { endCheck() }

  private suspend fun endCheck() {
    check?.cancelAndJoin()
    check = null
  }

  /** Forgets how the last check ended. */
  fun checkSeen() {
    if (progress.value?.running == false) progress.value = null
  }

  // Servers

  val servers: Flow<List<ServerStatus>> =
    db.personal().observe().map { rows -> rows.firstOrNull { it.key == PersonalStore.EXTRA + SERVERS }?.value?.let(::decodeServers).orEmpty() }
      .distinctUntilChanged()

  private fun decodeServers(text: String) =
    runCatching { dataJson.decodeFromString(ListSerializer(ServerStatus.serializer()), text) }.getOrDefault(emptyList())

  /** One small request to each server. Never while something plays, and it never changes the library. */
  suspend fun checkServers(olderThan: Long = 0) {
    if (playback.isPlaying) return
    val roots = channels().groupBy { serverOf(it.root) }.mapValues { it.value.first().root }
    val last = personal.extra(SERVERS)?.let(::decodeServers).orEmpty()
    if (roots.isEmpty() || (roots.keys == last.mapTo(HashSet()) { it.server } && last.all { clock() - it.checked in 0 until olderThan })) return
    val now = roots.map { (server, root) ->
      if (playback.isPlaying) return
      ServerStatus(server, fetcher.answers(root), clock())
    }
    personal.setExtra(SERVERS, dataJson.encodeToString(ListSerializer(ServerStatus.serializer()), now))
  }

  // Personal data

  val personalData: Flow<EntertainmentPersonalData> = personal.observe().distinctUntilChanged()

  suspend fun toggleWatchlist(key: String) {
    personal.update { it.copy(watchlist = if (key in it.watchlist) it.watchlist - key else it.watchlist + key) }
  }

  suspend fun setWatched(key: String, watched: Boolean) {
    personal.update { it.copy(watched = if (watched) it.watched + key else it.watched - key) }
  }

  suspend fun setting(name: String): String? = personal.extra("tv.$name")

  suspend fun setSetting(name: String, value: String?) = personal.setExtra("tv.$name", value)

  suspend fun playerState(): PlayerPersonalState =
    personal.extra(PLAYER)?.let { dataJson.decodeFromString(PlayerPersonalState.serializer(), it) } ?: PlayerPersonalState()

  suspend fun updatePlayerState(edit: (PlayerPersonalState) -> PlayerPersonalState) = db.withTransaction {
    personal.setExtra(PLAYER, dataJson.encodeToString(PlayerPersonalState.serializer(), edit(playerState())))
  }

  suspend fun trackChoices(key: String): List<SavedTrackChoice> = db.trackChoices().forTitle(key).map {
    SavedTrackChoice(it.kind == 1, it.off, it.language, it.label, it.codec, it.channels, it.forced)
  }

  suspend fun saveTrackChoice(key: String, choice: SavedTrackChoice) = db.trackChoices().put(
    TrackChoiceEntity(
      key, if (choice.subtitle) 1 else 0, choice.off, choice.language, choice.label, choice.codec, choice.channels, choice.forced, clock(),
    ),
  )

  // Playback

  suspend fun playbackPosition(url: String): Pair<Double, Double>? = db.history().get(url)?.let { it.seconds to it.duration }

  suspend fun saveProgress(url: String, seconds: Double, duration: Double) {
    if (seconds.isFinite() && duration.isFinite() && seconds >= 0 && duration >= 0) {
      db.history().put(listOf(HistoryEntity(url, seconds, duration, clock())))
    }
  }

  /**
   * Saves the result of a playback that began at [session] (0: unknown), and marks the file finished when it
   * [ended]; a film then counts as watched. [next] gets the saved position and length in seconds and returns
   * the new ones, or null to save nothing. Returns whether the result was saved.
   */
  suspend fun recordPlayback(
    key: String, url: String, session: Long, ended: Boolean, next: (Pair<Double, Double>?) -> Pair<Double, Double>?,
  ): Boolean {
    val film = ended && store.read { it.summaries(listOf(key)).firstOrNull() }?.kind == Kind.MOVIE
    return db.withTransaction {
      if (session > 0 && session <= clears.at(key)) return@withTransaction false
      val (seconds, duration) = next(playbackPosition(url)) ?: return@withTransaction false
      saveProgress(url, if (ended) duration else seconds, duration)
      if (film) setWatched(key, true)
      true
    }
  }

  /** Marks one file finished or untouched, for an episode's "Mark watched". */
  suspend fun setFileWatched(url: String, watched: Boolean) {
    if (!watched) return db.history().delete(listOf(url))
    val length = playbackPosition(url)?.second?.takeIf { it > 0 } ?: 1.0
    saveProgress(url, length, length)
  }

  /** Forgets where the unfinished files of a title stopped. */
  suspend fun clearContinueWatching(key: String) {
    val files = store.read { it.title(key) }?.versions.orEmpty().map { it.id }
    db.withTransaction {
      val unfinished = files.chunked(SQL_CHUNK).flatMap { db.history().get(it) }.filter(::isUnfinished).map { it.fileUrl }
      unfinished.chunked(SQL_CHUNK).forEach { db.history().delete(it) }
      clears.record(key, clock())
    }
  }

  suspend fun continueClearedAt(key: String): Long = clears.at(key)

  companion object {
    private const val HISTORY_WINDOW = 400
    private const val IMPORTED = "tv.imported"
    private const val SERVERS = "tv.servers"
    private const val PLAYER = "playerState"

    @Volatile private var shared: MyraLibrary? = null

    /** The one library of the app process, shared with the background worker. */
    fun get(context: Context): MyraLibrary = shared ?: synchronized(this) {
      shared ?: MyraLibrary(
        Room.databaseBuilder(context.applicationContext, MyraDatabase::class.java, "myra.db").build(),
        LibraryStore(File(context.filesDir, "library")),
        PlaybackGate.shared,
      ).also { shared = it }
    }
  }
}
