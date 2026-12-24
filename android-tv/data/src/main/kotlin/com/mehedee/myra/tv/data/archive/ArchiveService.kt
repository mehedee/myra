package com.mehedee.myra.tv.data.archive

import android.util.Log
import kotlinx.coroutines.CancellationException
import androidx.room.withTransaction
import com.mehedee.myra.tv.core.AppleDate
import com.mehedee.myra.tv.core.ArchiveException
import com.mehedee.myra.tv.core.ArchiveReader
import com.mehedee.myra.tv.core.CollectionIds
import com.mehedee.myra.tv.core.AppPreferences
import com.mehedee.myra.tv.core.EntertainmentArchive
import com.mehedee.myra.tv.core.EntertainmentGrouping
import com.mehedee.myra.tv.core.EntertainmentPersonalData
import com.mehedee.myra.tv.core.EntertainmentSource
import com.mehedee.myra.tv.core.PlaybackRecord
import com.mehedee.myra.tv.core.PlayerPersonalState
import com.mehedee.myra.tv.core.PortableIds
import com.mehedee.myra.tv.core.RecommendationFeedback
import com.mehedee.myra.tv.core.SkipMarkers
import com.mehedee.myra.tv.core.Title
import com.mehedee.myra.tv.data.ContinueClears
import com.mehedee.myra.tv.data.LibraryWriter
import com.mehedee.myra.tv.data.PersonalStore
import com.mehedee.myra.tv.data.SourceAddress
import com.mehedee.myra.tv.data.dataJson
import com.mehedee.myra.tv.data.db.MyraDatabase
import com.mehedee.myra.tv.data.db.SQL_CHUNK
import com.mehedee.myra.tv.data.db.SourceEntity
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

enum class ImportMode { MERGE, REPLACE }

/** What an export holds, shown before anything is changed. */
data class ImportPreview(
  val watchlist: Int,
  val watched: Int,
  val history: Int,
  val ratings: Int,
  val notes: Int,
  val collections: Int,
  val sources: Int,
)

/** Import, export and backups of the Mac's archive format. */
internal class ArchiveService(
  private val db: MyraDatabase,
  private val personal: PersonalStore,
  private val writer: LibraryWriter,
  private val clears: ContinueClears,
  private val backups: File,
  private val clock: () -> Long = System::currentTimeMillis,
) {
  private val migrating = Mutex()
  private val backingUp = Mutex()

  init {
    personal.beforeVersionTwoWrite = ::backupBeforeDiscovery
  }

  fun read(bytes: ByteArray): EntertainmentArchive = ArchiveReader.read(bytes)

  fun preview(archive: EntertainmentArchive): ImportPreview {
    val data = archive.personal
    return ImportPreview(
      data.watchlist.size, data.watched.size, data.history.size, data.ratings.orEmpty().size,
      data.notes.orEmpty().size, data.collections.size, archive.sources.size,
    )
  }

  /**
   * Applies an archive in one transaction. The current data is written to a backup file first;
   * if that fails, nothing changes. Sources are only added, never removed. Returns the IDs of
   * the sources that were added.
   */
  suspend fun apply(archive: EntertainmentArchive, mode: ImportMode): List<String> {
    val added = db.withTransaction {
      val local = CollectionIds.repair(personal.loadWithHistory())
      writeBackup("personal-before-${mode.name.lowercase()}-", IMPORT_BACKUP, KEPT_BACKUPS)
      val incoming = archive.personal
      // A device with no title references has nothing waiting for the pre-5.0 migration.
      val mine =
        if (PersonalIdentityMigration.referencedIds(local).isEmpty()) {
          local.copy(identityVersion = incoming.identityVersion)
        } else local
      val result = if (mode == ImportMode.REPLACE) incoming else merge(mine, withoutCleared(incoming))
      // A replace restores the archive on purpose, with the progress it holds.
      if (mode == ImportMode.REPLACE) clears.reset()
      ArchiveReader.read(ArchiveReader.write(archive.copy(personal = result, sources = emptyList())))
      personal.save(result)
      personal.replaceHistory(result.history)
      storeExtras(archive, mode)
      val added = addSources(archive.sources)
      writer.regroup(local.matchCorrections.keys + result.matchCorrections.keys)
      added
    }
    migrateIdentities()
    return added
  }

  /** [data] without progress from before Continue Watching was cleared here. Finished records stay. */
  private suspend fun withoutCleared(data: EntertainmentPersonalData): EntertainmentPersonalData {
    val clearedAt = clears.lookup()
    val unfinished = data.history.filterValues(ContinueClears::isUnfinished)
    val titles = unfinished.keys.chunked(SQL_CHUNK).flatMap { db.files().get(it) }.associate { it.url to it.titleId }
    val gone = unfinished.filter { (url, record) -> record.updated.epochMillis <= clearedAt(titles[url]) }.keys
    return if (gone.isEmpty()) data else data.copy(history = data.history - gone)
  }

  suspend fun skipMarkers(): Map<String, SkipMarkers> = playerState()?.markers.orEmpty()

  suspend fun export(): ByteArray {
    val archive = db.withTransaction { current(personal.loadWithHistory()) }
    // Ids stored by an earlier build may not be UUIDs yet.
    val data = CollectionIds.repair(archive.personal)
    val cleaned = data.copy(
      watchlist = PortableIds.portableIds(data.watchlist),
      watched = PortableIds.portableIds(data.watched),
      followed = PortableIds.portableIds(data.followed),
      knownEpisodeIDs = PortableIds.portableIds(data.knownEpisodeIDs),
      collections = data.collections.map { it.copy(titleIDs = PortableIds.portableIds(it.titleIDs)) },
      history = PortableIds.portableMap(data.history),
      matchCorrections = PortableIds.portableMap(data.matchCorrections),
      ratings = data.ratings?.let { PortableIds.portableMap(it) },
      notes = data.notes?.let { PortableIds.portableMap(it) },
      // The Mac leaves these as they are, but they are keyed by the same ids, which can hold a URL.
      titleQualities = data.titleQualities?.let { PortableIds.portableMap(it) },
      thumbs = data.thumbs?.let { PortableIds.portableMap(it) },
      recommendationFeedback = data.recommendationFeedback?.let {
        RecommendationFeedback(
          PortableIds.portableIds(it.liked), PortableIds.portableIds(it.disliked), PortableIds.portableMap(it.dismissed),
        )
      },
    )
    val typed = ArchiveReader.write(
      archive.copy(
        personal = cleaned,
        sources = archive.sources.map { it.copy(url = PortableIds.portableId(it.url)) },
        playerState = archive.playerState?.let { state ->
          state.copy(
            markers = PortableIds.portableMap(state.markers),
            subtitleSync = state.subtitleSync?.let { PortableIds.portableMap(it) },
          )
        },
      )
    )
    val bytes = PortableIds.clean(typed)
    ArchiveReader.read(bytes)
    return bytes
  }

  /** A dated copy of the personal data, at most one an hour. Nothing is written for an empty library. */
  suspend fun autoBackup() = backingUp.withLock {
    val newest = backupsNamed(AUTO_BACKUP).firstOrNull()?.let { stamp(it) }
    if (newest != null && clock() - newest in 0 until AUTO_INTERVAL_MILLIS) return@withLock
    db.withTransaction {
      if (db.history().count() == 0 && PersonalIdentityMigration.referencedIds(personal.load()).isEmpty()) {
        return@withTransaction
      }
      writeBackup("auto-", AUTO_BACKUP, KEPT_BACKUPS)
    }
  }

  /**
   * A copy of the personal data as it was before the first write of a Discovery v2 field. Taken once and
   * never rotated away; older builds can import it. A device with no personal data needs none.
   */
  private suspend fun backupBeforeDiscovery() = db.withTransaction {
    // Caught inside the transaction, so that the write that asked for the copy still commits.
    try {
      if (personal.extra(DISCOVERY_BACKUP_DONE) != null) return@withTransaction
      val hasData = db.history().count() > 0 || db.personal().all().any { !it.key.startsWith("extra:") }
      if (hasData && backupsNamed(PRE_DISCOVERY_BACKUP).isEmpty()) writeBackup("personal-pre-discovery-v2-")
      personal.setExtra(DISCOVERY_BACKUP_DONE, "true")
    } catch (error: CancellationException) {
      throw error
    } catch (error: Exception) {
      // Tried once only: later writes must not repeat slow, failing file work. The viewer's input is kept.
      personal.setExtra(DISCOVERY_BACKUP_DONE, "skipped:${clock()}")
      Log.w("Myra", "The backup before the first thumb could not be written and is skipped.", error)
    }
  }

  /** A copy of the personal data before a change that moves it to other title ids. */
  suspend fun backupBeforeCorrection() = db.withTransaction {
    writeBackup("personal-before-correction-", CORRECTION_BACKUP, KEPT_BACKUPS)
  }

  fun backupFiles(): List<File> =
    backups.listFiles { file -> file.name.endsWith(".json") }?.sortedByDescending { it.lastModified() }.orEmpty()

  /**
   * Moves pre-5.0 title IDs to the folder-based series IDs. Waits until the latest scan of every
   * source read all of its folders, so a half-read library cannot strand references.
   */
  suspend fun migrateIdentities() = migrating.withLock {
    db.withTransaction {
      val state = personal.load()
      if (state.identityVersion == PersonalIdentityMigration.VERSION) return@withTransaction
      val sources = db.sources().all()
      val incomplete = sources.any {
        it.lastCompleteScan == null || it.consecutiveFailures > 0 || it.scanGeneration != null
      }
      if (sources.isEmpty() || incomplete || db.files().count() == 0) return@withTransaction
      writeBackup("personal-pre-5.0-")
      val data = state.copy(history = personal.history())
      val referenced = PersonalIdentityMigration.referencedIds(data)
      val current = HashSet<String>()
      for (chunk in referenced.chunked(SQL_CHUNK)) db.titles().rows(chunk).forEach { current.add(it.id) }
      val orphans = referenced - current
      // Only the series that hold an orphaned file are kept in memory.
      val relevant = ArrayList<Title>()
      var after = ""
      val byId = sources.associateBy { it.id }
      while (orphans.isNotEmpty()) {
        val page = db.titles().seriesAfter(after, 100)
        if (page.isEmpty()) break
        after = page.last().id
        for (entity in page) {
          val title = writer.title(entity, byId)
          val holds = title.versions.any {
            EntertainmentGrouping.filePlacement(it.media.entry.name, it.id, data.matchCorrections[it.id]).key in orphans
          }
          if (holds) relevant.add(title)
        }
      }
      val moved = PersonalIdentityMigration.migrate(data, relevant.asSequence(), current, clock())
      if (moved.changed) {
        personal.putHistory(moved.data.history.filter { data.history[it.key] != it.value })
      }
      if (moved.unmatched > 0) {
        Log.w(TAG, "${moved.unmatched} old title ids have no matching title; their data was kept.")
      }
      personal.save(moved.data)
    }
  }

  private suspend fun current(data: EntertainmentPersonalData) = EntertainmentArchive(
    personal = data,
    sources = db.sources().all().map { EntertainmentSource(it.id, it.name, it.url) },
    appPreferences = personal.extra(APP_PREFERENCES)?.let {
      dataJson.decodeFromString(AppPreferences.serializer(), it)
    },
    playerState = playerState(),
  )

  internal suspend fun playerState(): PlayerPersonalState? =
    personal.extra(PLAYER_STATE)?.let { dataJson.decodeFromString(PlayerPersonalState.serializer(), it) }

  /** Changes the player choices that an export shares with the Mac. */
  internal suspend fun updatePlayerState(edit: (PlayerPersonalState) -> PlayerPersonalState) = db.withTransaction {
    val next = edit(playerState() ?: PlayerPersonalState())
    personal.setExtra(PLAYER_STATE, dataJson.encodeToString(PlayerPersonalState.serializer(), next))
  }

  private suspend fun storeExtras(archive: EntertainmentArchive, mode: ImportMode) {
    archive.appPreferences?.let {
      if (mode == ImportMode.REPLACE || personal.extra(APP_PREFERENCES) == null) {
        personal.setExtra(APP_PREFERENCES, dataJson.encodeToString(AppPreferences.serializer(), it))
      }
    }
    var state = archive.playerState ?: return
    val old = playerState()
    // A merge adds the other device's times and keeps this one's player choices.
    if (mode == ImportMode.MERGE && old != null) state = old.copy(
      markers = old.markers + state.markers,
      subtitleSync = (old.subtitleSync.orEmpty() + state.subtitleSync.orEmpty()).ifEmpty { null },
    )
    personal.setExtra(PLAYER_STATE, dataJson.encodeToString(PlayerPersonalState.serializer(), state))
  }

  private suspend fun addSources(sources: List<EntertainmentSource>): List<String> {
    val existing = db.sources().all()
    val urls = existing.mapTo(HashSet()) { it.url }
    val ids = existing.mapTo(HashSet()) { it.id.lowercase() }
    var position = db.sources().nextPosition()
    val added = ArrayList<String>()
    for (source in sources) {
      val url = SourceAddress.normalize(source.url)
      if (!urls.add(url)) continue
      // The Mac requires a UUID.
      val id = source.id.takeIf { it.lowercase() !in ids && runCatching { UUID.fromString(it) }.isSuccess }
        ?: UUID.randomUUID().toString().uppercase()
      ids.add(id.lowercase())
      db.sources().insert(SourceEntity(id, source.name.trim(), url, position++))
      added.add(id)
    }
    return added
  }

  /**
   * Writes the current data to `<name><time>.json`, reading history a page at a time, then keeps
   * the newest [keep] files that match [group]. Call inside a transaction.
   */
  private suspend fun writeBackup(name: String, group: Regex? = null, keep: Int = 0) {
    // History is left empty here and streamed into its place. Quotes inside values are escaped,
    // so the marker can only be the member itself.
    val frame = ArchiveReader.write(current(personal.load())).decodeToString()
    val marker = "\"history\":{"
    val split = frame.indexOf("$marker}") + marker.length
    check(split >= marker.length) { "The backup could not be prepared." }
    backups.mkdirs()
    var time = clock()
    while (File(backups, "$name$time.json").exists()) time++
    val target = File(backups, "$name$time.json")
    val temporary = File(backups, "${target.name}.tmp")
    FileOutputStream(temporary).use { output ->
      val writer = output.bufferedWriter()
      writer.write(frame, 0, split)
      var after = ""
      var first = true
      while (true) {
        val page = db.history().after(after, SQL_CHUNK)
        if (page.isEmpty()) break
        after = page.last().fileUrl
        for (row in page) {
          if (!first) writer.write(",")
          first = false
          writer.write(Json.encodeToString(String.serializer(), row.fileUrl))
          writer.write(":")
          val record = PlaybackRecord(row.seconds, row.duration, AppleDate.ofEpochMillis(row.updated))
          writer.write(Json.encodeToString(PlaybackRecord.serializer(), record))
        }
      }
      writer.write(frame, split, frame.length - split)
      writer.flush()
      output.fd.sync()
    }
    if (!temporary.renameTo(target)) throw ArchiveException("The backup could not be saved.")
    if (group != null) backupsNamed(group).drop(keep).forEach { it.delete() }
  }

  private fun stamp(file: File): Long = file.name.removeSuffix(".json").substringAfterLast('-').toLongOrNull() ?: 0

  /** Backups of one kind, newest first. */
  private fun backupsNamed(group: Regex): List<File> =
    backups.listFiles { file -> group.matches(file.name) }?.sortedByDescending(::stamp).orEmpty()

  companion object {
    private const val APP_PREFERENCES = "appPreferences"
    private const val PLAYER_STATE = "playerState"
    private const val DISCOVERY_BACKUP_DONE = "discoveryBackup"
    private const val TAG = "Myra"
    private const val KEPT_BACKUPS = 5
    private const val AUTO_INTERVAL_MILLIS = 60 * 60 * 1000L
    private val AUTO_BACKUP = Regex("auto-[0-9]+\\.json")
    private val IMPORT_BACKUP = Regex("personal-before-(merge|replace)-[0-9]+\\.json")
    private val PRE_DISCOVERY_BACKUP = Regex("personal-pre-discovery-v2-[0-9]+\\.json")
    private val CORRECTION_BACKUP = Regex("personal-before-correction-[0-9]+\\.json")

    /**
     * The union of both sides, as Swift `mergedPersonal`: the newest playback record wins and this
     * device's ratings and notes are kept. Settings Swift leaves local are filled from the import
     * only where this device has none.
     */
    fun merge(local: EntertainmentPersonalData, imported: EntertainmentPersonalData): EntertainmentPersonalData {
      val collections = LinkedHashMap(local.collections.associateBy { it.id.lowercase() })
      for (collection in imported.collections) {
        val mine = collections[collection.id.lowercase()]
        collections[collection.id.lowercase()] =
          mine?.copy(titleIDs = mine.titleIDs + collection.titleIDs) ?: collection
      }
      val history = HashMap(local.history)
      for ((url, record) in imported.history) {
        val mine = history[url]
        if (mine == null || mine.updated.secondsSinceReference <= record.updated.secondsSinceReference) {
          history[url] = record
        }
      }
      val feedback = imported.recommendationFeedback?.let { other ->
        val mine = local.recommendationFeedback ?: RecommendationFeedback()
        val liked = mine.liked + (other.liked - mine.disliked)
        val dismissed = HashMap(mine.dismissed)
        for ((id, date) in other.dismissed) {
          val old = dismissed[id]
          if (old == null || old.secondsSinceReference < date.secondsSinceReference) dismissed[id] = date
        }
        RecommendationFeedback(liked, mine.disliked + (other.disliked - liked), dismissed)
      } ?: local.recommendationFeedback
      val smart = local.smartCollections?.let { mine ->
        mine + imported.smartCollections.orEmpty().filter { other -> mine.none { it.id.equals(other.id, ignoreCase = true) } }
      } ?: imported.smartCollections
      return local.copy(
        watchlist = local.watchlist + imported.watchlist,
        watched = local.watched + imported.watched,
        followed = local.followed + imported.followed,
        knownEpisodeIDs = local.knownEpisodeIDs + imported.knownEpisodeIDs,
        collections = collections.values.toList(),
        matchCorrections = local.matchCorrections + imported.matchCorrections,
        history = history,
        recommendationFeedback = feedback,
        ratings = (imported.ratings.orEmpty() + local.ratings.orEmpty()).ifEmpty { null },
        notes = (imported.notes.orEmpty() + local.notes.orEmpty()).ifEmpty { null },
        titleQualities = (imported.titleQualities.orEmpty() + local.titleQualities.orEmpty()).ifEmpty { null },
        thumbs = (imported.thumbs.orEmpty() + local.thumbs.orEmpty()).ifEmpty { null },
        smartCollections = smart?.take(200),
        homeCategories = local.homeCategories ?: imported.homeCategories,
        preferences = local.preferences.copy(
          preferredQuality = local.preferences.preferredQuality ?: imported.preferences.preferredQuality,
        ),
        // Null means the pre-5.0 migration is still pending, so either side keeps it pending.
        identityVersion = local.identityVersion?.takeIf { imported.identityVersion != null },
      )
    }
  }
}
