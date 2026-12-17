package com.mehedee.myra.tv.data

import androidx.room.withTransaction
import com.mehedee.myra.tv.core.DirectoryEntry
import com.mehedee.myra.tv.core.EntertainmentGrouping
import com.mehedee.myra.tv.core.EntryKind
import com.mehedee.myra.tv.core.MatchCorrection
import com.mehedee.myra.tv.core.MediaFile
import com.mehedee.myra.tv.core.Placement
import com.mehedee.myra.tv.core.Title
import com.mehedee.myra.tv.core.Version
import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.data.db.FileEntity
import com.mehedee.myra.tv.data.db.HistoryEntity
import com.mehedee.myra.tv.data.db.MyraDatabase
import com.mehedee.myra.tv.data.db.SQL_CHUNK
import com.mehedee.myra.tv.data.db.SourceEntity
import com.mehedee.myra.tv.data.db.TitleEntity

/** The only place that decides which title a file row belongs to. */
internal class LibraryWriter(private val db: MyraDatabase, private val personal: PersonalStore) {
  private fun place(file: FileEntity, corrections: Map<String, MatchCorrection>): Placement =
    EntertainmentGrouping.placement(file.name, file.url, corrections[file.url])

  private fun Placement.entity() =
    TitleEntity(key, name, year, kind.id, EntertainmentGrouping.sortKey(name), 0)

  /**
   * Stores one batch of scanned files in a transaction. The caller leaves titleId, season,
   * episode and firstDiscovered unset. Call inside a transaction that has checked the source.
   */
  suspend fun putScanned(files: List<FileEntity>, now: Long) {
    db.withTransaction {
      val corrections = personal.load().matchCorrections
      val known = db.files().discovered(files.map { it.url }).associateBy { it.url }
      val titles = LinkedHashMap<String, TitleEntity>()
      val touched = HashSet<String>()
      val rows = files.map { file ->
        val placement = place(file, corrections)
        titles.getOrPut(placement.key) { placement.entity() }
        touched.add(placement.key)
        known[file.url]?.let { touched.add(it.titleId) }
        file.copy(
          titleId = placement.key,
          season = placement.season,
          episode = placement.episode,
          firstDiscovered = known[file.url]?.firstDiscovered ?: now,
        )
      }
      db.files().put(rows)
      db.titles().insertNew(titles.values.toList())
      tidy(touched)
    }
  }

  /** Re-places files after their match corrections changed. */
  suspend fun regroup(urls: Collection<String>) {
    db.withTransaction {
      val corrections = personal.load().matchCorrections
      for (chunk in urls.chunked(SQL_CHUNK)) {
        val touched = HashSet<String>()
        val titles = LinkedHashMap<String, TitleEntity>()
        val rows = db.files().get(chunk).map { file ->
          val placement = place(file, corrections)
          titles[placement.key] = placement.entity()
          touched.add(file.titleId)
          touched.add(placement.key)
          file.copy(titleId = placement.key, season = placement.season, episode = placement.episode)
        }
        if (rows.isEmpty()) continue
        db.files().put(rows)
        db.titles().upsert(titles.values.toList())
        tidy(touched)
      }
    }
  }

  suspend fun tidy(titleIds: Collection<String>) {
    for (chunk in titleIds.chunked(SQL_CHUNK)) {
      db.titles().refreshAdded(chunk)
      db.titles().deleteEmpty(chunk)
    }
  }

  /** The files of one title as core versions, in the order core sorts them. */
  suspend fun versions(titleId: String, sources: Map<String, SourceEntity>): List<Version> {
    val files = db.files().forTitle(titleId)
    val history = HashMap<String, HistoryEntity>()
    for (chunk in files.map { it.url }.chunked(SQL_CHUNK)) {
      for (record in db.history().get(chunk)) history[record.fileUrl] = record
    }
    return EntertainmentGrouping.orderVersions(
      files.map { file ->
        val source = sources[file.sourceId]
        val record = history[file.url]
        Version(
          MediaFile(
            file.sourceId, source?.name.orEmpty(), source?.url.orEmpty(),
            DirectoryEntry(file.name, file.url, EntryKind.FILE, file.size, file.modified),
            file.relativePath, file.artworkUrl,
          ),
          firstDiscovered = file.firstDiscovered,
          progressSeconds = record?.seconds ?: 0.0,
          duration = record?.duration ?: 0.0,
          lastPlayed = record?.updated,
          season = file.season,
          episode = file.episode,
        )
      }
    )
  }

  suspend fun title(entity: TitleEntity, sources: Map<String, SourceEntity>): Title =
    Title(
      entity.id, entity.name, entity.year, if (entity.kind == "series") Kind.SERIES else Kind.MOVIE,
      versions(entity.id, sources),
    )
}
