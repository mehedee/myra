package com.mehedee.myra.tv.data.archive

import androidx.room.withTransaction
import com.mehedee.myra.tv.core.ArchiveException
import com.mehedee.myra.tv.core.ArchiveReader
import com.mehedee.myra.tv.core.AppPreferences
import com.mehedee.myra.tv.core.EntertainmentArchive
import com.mehedee.myra.tv.core.EntertainmentGrouping
import com.mehedee.myra.tv.core.EntertainmentPersonalData
import com.mehedee.myra.tv.core.EntertainmentSource
import com.mehedee.myra.tv.core.PlayerPersonalState
import com.mehedee.myra.tv.core.PortableIds
import com.mehedee.myra.tv.core.RecommendationFeedback
import com.mehedee.myra.tv.core.Title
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
  private val backups: File,
  private val clock: () -> Long = System::currentTimeMillis,
) {
  private val migrating = Mutex()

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
      val local = personal.loadWithHistory()
      writeBackup(current(local), "personal-before-${mode.name.lowercase()}-${clock()}.json")
      val incoming = archive.personal
      var result = if (mode == ImportMode.REPLACE) incoming else merge(local, incoming)
      // Null asks for the pre-5.0 identity migration once every source has been scanned.
      if (incoming.identityVersion == null) result = result.copy(identityVersion = null)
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

  suspend fun export(): ByteArray {
    val archive = db.withTransaction { current(personal.loadWithHistory()) }
    val data = archive.personal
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
    )
    val bytes = ArchiveReader.write(
      archive.copy(
        personal = cleaned,
        sources = archive.sources.map { it.copy(url = PortableIds.portableId(it.url)) },
        playerState = archive.playerState?.let { it.copy(markers = PortableIds.portableMap(it.markers)) },
      )
    )
    ArchiveReader.read(bytes)
    return bytes
  }

  /** A dated copy of the personal data, at most three kept. Nothing is written for an empty library. */
  suspend fun autoBackup() {
    val archive = db.withTransaction { current(personal.loadWithHistory()) }
    val data = archive.personal
    if (data.history.isEmpty() && PersonalIdentityMigration.referencedIds(data).isEmpty()) return
    writeBackup(archive, "auto-${clock() / 86_400_000}.json")
    backups.listFiles { file -> file.name.startsWith("auto-") && file.name.endsWith(".json") }
      ?.sortedByDescending { it.name }?.drop(3)?.forEach { it.delete() }
  }

  fun backupFiles(): List<File> =
    backups.listFiles { file -> file.name.endsWith(".json") }?.sortedByDescending { it.lastModified() }.orEmpty()

  /**
   * Moves pre-5.0 title IDs to the folder-based series IDs. Waits until every source has been
   * scanned, so a half-read library cannot strand references.
   */
  suspend fun migrateIdentities() = migrating.withLock {
    db.withTransaction {
      val state = personal.load()
      if (state.identityVersion == PersonalIdentityMigration.VERSION) return@withTransaction
      val sources = db.sources().all()
      if (sources.isEmpty() || sources.any { it.lastScan == null } || db.files().count() == 0) {
        return@withTransaction
      }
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
        writeBackup(current(data), "personal-pre-5.0-${clock()}.json")
        personal.putHistory(moved.data.history.filter { data.history[it.key] != it.value })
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

  private suspend fun playerState(): PlayerPersonalState? =
    personal.extra(PLAYER_STATE)?.let { dataJson.decodeFromString(PlayerPersonalState.serializer(), it) }

  private suspend fun storeExtras(archive: EntertainmentArchive, mode: ImportMode) {
    archive.appPreferences?.let {
      if (mode == ImportMode.REPLACE || personal.extra(APP_PREFERENCES) == null) {
        personal.setExtra(APP_PREFERENCES, dataJson.encodeToString(AppPreferences.serializer(), it))
      }
    }
    var state = archive.playerState ?: return
    val old = playerState()
    if (mode == ImportMode.MERGE && old != null) state = state.copy(markers = old.markers + state.markers)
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

  private fun writeBackup(archive: EntertainmentArchive, name: String) {
    val bytes = ArchiveReader.write(archive)
    backups.mkdirs()
    val temporary = File(backups, "$name.tmp")
    FileOutputStream(temporary).use {
      it.write(bytes)
      it.fd.sync()
    }
    if (!temporary.renameTo(File(backups, name))) throw ArchiveException("The backup could not be saved.")
  }

  companion object {
    private const val APP_PREFERENCES = "appPreferences"
    private const val PLAYER_STATE = "playerState"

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
        mine + imported.smartCollections.orEmpty().filter { other -> mine.none { it.id == other.id } }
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
        smartCollections = smart?.take(200),
        homeCategories = local.homeCategories ?: imported.homeCategories,
        preferences = local.preferences.copy(
          preferredQuality = local.preferences.preferredQuality ?: imported.preferences.preferredQuality,
        ),
        identityVersion = local.identityVersion ?: imported.identityVersion,
      )
    }
  }
}
