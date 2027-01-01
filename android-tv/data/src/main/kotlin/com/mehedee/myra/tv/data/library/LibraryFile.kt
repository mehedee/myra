package com.mehedee.myra.tv.data.library

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import com.mehedee.myra.tv.core.DirectoryEntry
import com.mehedee.myra.tv.core.DirectoryListing
import com.mehedee.myra.tv.core.EntertainmentGrouping
import com.mehedee.myra.tv.core.EntryKind
import com.mehedee.myra.tv.core.EpisodeInfo
import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.core.MediaFile
import com.mehedee.myra.tv.core.MediaFileType
import com.mehedee.myra.tv.core.Metadata
import com.mehedee.myra.tv.core.Title
import com.mehedee.myra.tv.core.Version
import com.mehedee.myra.tv.core.percentDecode
import com.mehedee.myra.tv.data.TitleSummary
import com.mehedee.myra.tv.data.dataJson
import java.io.Closeable
import java.io.File
import java.time.ZoneId
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer

/** The newest library format this app reads; see "Contract A" in the plan. */
const val LIBRARY_FORMAT = 1

class LibraryException(val reason: String, message: String) : Exception(message)

data class Channel(val id: Long, val name: String, val root: String, val titles: Int)

data class LibraryInfo(val build: String, val built: Long, val titles: Int, val files: Int)

/** What saving a folder did: how many files are new, and whether anything a page shows is different. */
data class Saved(val added: Int, val changed: Boolean)

enum class TitleOrder { NEWEST, NAME }

/** A folder as the library knows it. [modified] is the date its parent lists; null means "read it again". */
data class KnownFolder(val id: Long, val channel: Long, val path: String, val modified: Long?, val checked: Long)

/** A file with its place, for a saved playback position. */
data class LocatedFile(val titleKey: String, val name: String, val season: Int?, val episode: Int?)

@Serializable
private data class Details(val seasonCounts: Map<String, Int>? = null, val episodes: Map<String, Episode>? = null) {
  @Serializable
  data class Episode(val name: String? = null, val minutes: Int? = null, val still: String? = null, val airDate: String? = null)
}

/**
 * One `library.db` on disk. Every call reads only the rows it returns; nothing is kept in memory but
 * the channels. Not thread safe: [LibraryStore] lets one caller in at a time.
 */
class LibraryFile private constructor(val file: File, private val db: SQLiteDatabase) : Closeable {
  private val roots: Map<Long, String> =
    rows("SELECT id, root FROM channels") { it.getLong(0) to it.getString(1) }.toMap()

  val info: LibraryInfo get() = freshInfo()

  internal fun freshInfo() = LibraryInfo(
    meta("build").orEmpty(), meta("built")?.toLongOrNull() ?: 0,
    meta("titles")?.toIntOrNull() ?: 0, meta("files")?.toIntOrNull() ?: 0,
  )

  /** The zone the Mac read the servers' dates in. Another one would make every folder look changed. */
  val zone: ZoneId = runCatching { ZoneId.of(meta("zone")) }.getOrDefault(ZoneId.systemDefault())

  override fun close() = db.close()

  private fun meta(key: String): String? =
    rows("SELECT value FROM meta WHERE key = ?", key) { it.getString(0) }.firstOrNull()

  private fun <T> rows(sql: String, vararg arguments: String, read: (Cursor) -> T): List<T> =
    db.rawQuery(sql, arguments).use { cursor -> buildList { while (cursor.moveToNext()) add(read(cursor)) } }

  // Reading

  fun channels(): List<Channel> = rows(
    """SELECT c.id, c.name, c.root, (SELECT COUNT(*) FROM channel_titles t WHERE t.channel = c.id)
      FROM channels c ORDER BY c.position, c.id""",
  ) { Channel(it.getLong(0), it.getString(1), it.getString(2), it.getInt(3)) }

  fun channelPage(channel: Long, order: TitleOrder, kind: Kind?, offset: Int, limit: Int): List<TitleSummary> = rows(
    // By name the whole channel is sorted, so only ids are; the rest is read for one page.
    if (order == TitleOrder.NEWEST) """SELECT $SUMMARY FROM channel_titles ct JOIN titles t ON t.id = ct.title
      WHERE ct.channel = ? ${kind.filter()} ORDER BY ct.added DESC, ct.title LIMIT ? OFFSET ?"""
    else """SELECT $SUMMARY FROM titles t WHERE t.id IN (SELECT t.id FROM channel_titles ct JOIN titles t ON t.id = ct.title
      WHERE ct.channel = ? ${kind.filter()} ORDER BY t.sort, t.id LIMIT ? OFFSET ?) ORDER BY t.sort, t.id""",
    "$channel", "$limit", "$offset", read = ::summary,
  )

  private fun Kind?.filter() = if (this == null) "" else "AND t.series = ${if (this == Kind.SERIES) 1 else 0}"

  fun newest(limit: Int): List<TitleSummary> =
    rows("SELECT $SUMMARY FROM titles t ORDER BY t.added DESC LIMIT ?", "$limit", read = ::summary)

  /** Titles with a word that starts with each typed word. */
  fun search(text: String, limit: Int): List<TitleSummary> {
    val words = text.split(notWord).filter { it.isNotEmpty() }
    if (words.isEmpty()) return emptyList()
    val match = words.joinToString(" ") { "$it*" }
    val sort = EntertainmentGrouping.sortKey(text.trim())
    return rows(
      """SELECT $SUMMARY FROM titles t WHERE t.id IN (SELECT docid FROM search WHERE search MATCH ?)
        ORDER BY t.sort = ? DESC, t.sort LIKE ? ESCAPE '\' DESC, t.rating IS NULL, t.rating DESC, t.sort LIMIT ?""",
      match, sort, sort.replace(likeSpecial, "\\\\$0") + "%",
      "$limit", read = ::summary,
    )
  }

  /** In the order of [keys]; keys that are not in the library are left out. */
  fun summaries(keys: List<String>): List<TitleSummary> {
    val found = keys.distinct().chunked(500).flatMap { part ->
      rows("SELECT $SUMMARY FROM titles t WHERE t.key IN (${part.joinToString(",") { "?" }})", *part.toTypedArray(), read = ::summary)
    }.associateBy { it.id }
    return keys.mapNotNull(found::get)
  }

  private fun summary(row: Cursor) = TitleSummary(
    id = row.getString(0),
    name = row.getString(1),
    year = row.text(2),
    kind = if (row.getInt(3) == 1) Kind.SERIES else Kind.MOVIE,
    posterUrl = row.text(4) ?: row.text(11)?.let { artwork(row.getLong(12), row.getString(13), it) },
    rating = if (row.isNull(5)) null else row.getDouble(5),
    latestAdded = row.getLong(6),
    backdropUrl = row.text(7),
    overview = row.text(8).orEmpty(),
    genres = genres(row.text(9)),
    language = row.text(10).orEmpty(),
    runtimeMinutes = if (row.isNull(14)) null else row.getInt(14),
  )

  /** A title with every file, without playback positions. */
  fun title(key: String): Title? {
    val row = rows(
      """SELECT t.id, t.name, t.year, t.series, t.rating, t.poster, t.backdrop, t.overview, t.genres, t.language, t.runtime,
        t.release, t.details FROM titles t WHERE t.key = ?""",
      key,
    ) { c ->
      val details = c.text(12)?.let { runCatching { dataJson.decodeFromString(Details.serializer(), it) }.getOrNull() }
      val matched = (5..8).any { !c.isNull(it) } || !c.isNull(11) || details != null
      c.getLong(0) to Title(
        id = key, name = c.getString(1), year = c.text(2), kind = if (c.getInt(3) == 1) Kind.SERIES else Kind.MOVIE,
        versions = emptyList(),
        // Without TMDB facts the name keeps the rules for a parsed name.
        metadata = if (!matched) null else Metadata(
          providerId = 0, title = c.getString(1), overview = c.text(7).orEmpty(), posterUrl = c.text(5),
          rating = if (c.isNull(4)) 0.0 else c.getDouble(4), releaseDate = c.text(11), genres = genres(c.text(8)),
          language = c.text(9).orEmpty(), runtimeMinutes = if (c.isNull(10)) null else c.getInt(10), backdropUrl = c.text(6),
          seasonCounts = details?.seasonCounts,
          episodes = details?.episodes?.mapValues { (_, e) -> EpisodeInfo(e.name, e.minutes, e.still, e.airDate) },
        ),
      )
    }.firstOrNull() ?: return null
    return row.second.copy(versions = EntertainmentGrouping.orderVersions(versions(row.first)))
  }

  private fun versions(title: Long): List<Version> = rows(
    """SELECT c.id, c.name, c.root, d.path, d.artwork, f.leaf, f.name, f.size, f.season, f.episode, f.added
      FROM files f JOIN folders d ON d.id = f.folder JOIN channels c ON c.id = d.channel WHERE f.title = ?""",
    "$title",
  ) { c ->
    val address = c.getString(2) + c.getString(3) + c.getString(5)
    val added = c.getLong(10)
    Version(
      MediaFile(
        sourceId = c.getString(0), sourceName = c.getString(1), sourceRoot = c.getString(2),
        entry = DirectoryEntry(
          c.text(6) ?: decoded(c.getString(5)), address, EntryKind.FILE, if (c.isNull(7)) null else c.getLong(7), added,
        ),
        relativePath = c.getString(3) + c.getString(5),
        artworkUrl = c.text(4)?.let { artwork(c.getLong(0), c.getString(3), it) },
      ),
      firstDiscovered = added,
      season = if (c.isNull(8)) null else c.getInt(8),
      episode = if (c.isNull(9)) null else c.getInt(9),
    )
  }

  private fun artwork(channel: Long, path: String, artwork: String) =
    if (artwork.startsWith("http://") || artwork.startsWith("https://")) artwork else roots[channel] + path + artwork

  fun locate(address: String): LocatedFile? {
    val (channel, path) = place(address.substringBeforeLast('/') + "/") ?: return null
    return rows(
      """SELECT t.key, f.name, f.leaf, f.season, f.episode FROM folders d JOIN files f ON f.folder = d.id
        JOIN titles t ON t.id = f.title WHERE d.channel = ? AND d.path = ? AND f.leaf = ?""",
      "$channel", path, address.substringAfterLast('/'),
    ) {
      LocatedFile(it.getString(0), it.text(1) ?: decoded(it.getString(2)), if (it.isNull(3)) null else it.getInt(3), if (it.isNull(4)) null else it.getInt(4))
    }.firstOrNull()
  }

  /** The channel a folder address is in, and the address below the channel's root. */
  private fun place(address: String): Pair<Long, String>? =
    roots.entries.filter { address.startsWith(it.value) }.maxByOrNull { it.value.length }
      ?.let { it.key to address.removePrefix(it.value) }

  // Checking for new

  fun folder(channel: Long, path: String): KnownFolder? = folders("channel = ? AND path = ?", "$channel", path).firstOrNull()

  /** The folders that hold files of a title. */
  fun foldersOf(key: String): List<KnownFolder> =
    folders("id IN (SELECT f.folder FROM files f JOIN titles t ON t.id = f.title WHERE t.key = ?) ORDER BY path", key)

  /** The folders directly inside [parent]. */
  fun children(parent: KnownFolder): List<KnownFolder> =
    below(parent.channel, parent.path).filter { it.path.removePrefix(parent.path).trimEnd('/').none { c -> c == '/' } }

  /** Every folder below a path, without the folder itself. */
  private fun below(channel: Long, path: String): List<KnownFolder> =
    // '0' follows '/', and a path ends in '/', so this is the prefix range on the (channel, path) index.
    if (path.isEmpty()) folders("channel = ? AND path > ''", "$channel")
    else folders("channel = ? AND path > ? AND path < ?", "$channel", path, path.dropLast(1) + "0")

  private fun folders(where: String, vararg arguments: String) =
    rows("SELECT id, channel, path, modified, checked FROM folders WHERE $where", *arguments) {
      KnownFolder(it.getLong(0), it.getLong(1), it.getString(2), if (it.isNull(3)) null else it.getLong(3), it.getLong(4))
    }

  /**
   * Saves one folder as the server lists it now, in one transaction. Files and folders that are gone
   * from the listing leave the library. The folder's own date becomes unknown until [completed], so a
   * check that stops half way is taken up again.
   */
  fun save(channel: Long, path: String, listing: DirectoryListing, now: Long): Saved = transaction {
    val root = roots.getValue(channel)
    val prefix = root + path
    fun relative(entry: DirectoryEntry) = entry.url.takeIf { it.startsWith(prefix) }?.removePrefix(prefix)
    val id = putFolder(channel, path, null, now, listing.artworkUrl?.removePrefix(prefix), byTv = true)

    val known = rows("SELECT id, leaf, size, added, title FROM files WHERE folder = ?", "$id") {
      it.getString(1) to FileRow(it.getLong(0), if (it.isNull(2)) null else it.getLong(2), it.getLong(3), it.getLong(4))
    }.toMap()
    val touched = HashSet<Long>()
    var added = 0
    val listed = listing.entries.filter(MediaFileType::isVideo).mapNotNull { e -> relative(e)?.takeIf { '/' !in it }?.let { it to e } }.toMap()
    for ((leaf, entry) in listed) {
      val row = known[leaf]
      if (row == null) {
        touched += insertFile(id, leaf, entry, now)
        added++
      } else if (row.size != entry.size || (entry.modifiedAt != null && row.added != entry.modifiedAt)) {
        db.execSQL("UPDATE files SET size = ?, added = ? WHERE id = ?", arrayOf(entry.size, entry.modifiedAt ?: row.added, row.id))
        touched += row.title
      }
    }
    for ((leaf, row) in known) if (leaf !in listed) {
      db.execSQL("DELETE FROM files WHERE id = ?", arrayOf(row.id))
      touched += row.title
    }

    val folders = listing.entries.filter { it.kind == EntryKind.FOLDER }.mapNotNull(::relative)
      .map { it.trimEnd('/') + "/" }.filterTo(HashSet()) { it != "/" && it.count { c -> c == '/' } == 1 }
    val old = children(KnownFolder(id, channel, path, null, now))
    val names = old.mapTo(HashSet()) { it.path.removePrefix(path) }
    for (name in folders) if (name !in names) putFolder(channel, path + name, null, 0, null, byTv = false)
    for (folder in old) if (folder.path.removePrefix(path) !in folders) touched += removeTree(folder)
    touched.forEach(::settle)
    recount()
    Saved(added, touched.isNotEmpty())
  }

  fun holdsFiles(channel: Long, path: String): Boolean = rows(
    "SELECT 1 FROM folders d JOIN files f ON f.folder = d.id WHERE d.channel = ? AND d.path = ? LIMIT 1", "$channel", path,
  ) { }.isNotEmpty()

  /** Everything below the folder was read: its date counts from now on. */
  fun completed(channel: Long, path: String, modified: Long?) {
    db.execSQL("UPDATE folders SET modified = ? WHERE channel = ? AND path = ?", arrayOf(modified, channel, path))
  }

  private class FileRow(val id: Long, val size: Long?, val added: Long, val title: Long)

  private fun putFolder(channel: Long, path: String, modified: Long?, checked: Long, artwork: String?, byTv: Boolean): Long {
    val values = ContentValues().apply {
      put("modified", modified)
      put("checked", checked)
      put("artwork", artwork)
      put("tv", if (byTv) 1 else 0)
    }
    val known = folder(channel, path)
    if (known != null) {
      db.update("folders", values, "id = ?", arrayOf("${known.id}"))
      return known.id
    }
    values.put("channel", channel)
    values.put("path", path)
    return db.insertOrThrow("folders", null, values)
  }

  private fun removeTree(folder: KnownFolder): Set<Long> {
    val touched = HashSet<Long>()
    for (each in below(folder.channel, folder.path) + folder) {
      rows("SELECT DISTINCT title FROM files WHERE folder = ?", "${each.id}") { touched += it.getLong(0) }
      db.execSQL("DELETE FROM files WHERE folder = ?", arrayOf(each.id))
      db.execSQL("DELETE FROM folders WHERE id = ?", arrayOf(each.id))
    }
    return touched
  }

  /** Returns the title the file joined. */
  private fun insertFile(folder: Long, leaf: String, entry: DirectoryEntry, now: Long): Long {
    val placement = EntertainmentGrouping.placement(entry.name, entry.url)
    val title = rows("SELECT id FROM titles WHERE key = ?", placement.key) { it.getLong(0) }.firstOrNull()
      ?: correctedTitle(folder, placement.key)
      ?: run {
        val id = db.insertOrThrow("titles", null, ContentValues().apply {
          put("key", placement.key)
          put("name", placement.name)
          put("year", placement.year)
          put("series", if (placement.kind == Kind.SERIES) 1 else 0)
          put("sort", EntertainmentGrouping.sortKey(placement.name))
          put("added", 0)
        })
        db.execSQL("INSERT INTO search(docid, name) VALUES(?, ?)", arrayOf(id, placement.name))
        id
      }
    db.insertOrThrow("files", null, ContentValues().apply {
      put("folder", folder)
      put("title", title)
      put("leaf", leaf)
      put("name", entry.name.takeIf { it != decoded(leaf) })
      put("size", entry.size)
      put("season", placement.season)
      put("episode", placement.episode)
      put("added", entry.modifiedAt ?: now)
    })
    return title
  }

  /**
   * A match corrected on the Mac has another key than the file name gives. The new file goes where a
   * neighbour with the same parsed key already is, so a new episode joins its corrected series.
   */
  private fun correctedTitle(folder: Long, key: String): Long? {
    val (channel, path) = rows("SELECT channel, path FROM folders WHERE id = ?", "$folder") { it.getLong(0) to it.getString(1) }.first()
    val parent = path.trimEnd('/').substringBeforeLast('/', "").let { if (it.isEmpty()) path else "$it/" }
    if (parent.isEmpty()) return null
    return rows(
      """SELECT f.title, d.path, f.leaf, f.name FROM folders d JOIN files f ON f.folder = d.id
        WHERE d.channel = ? AND d.path >= ? AND d.path < ? LIMIT 200""",
      "$channel", parent, parent.dropLast(1) + "0",
    ) { c ->
      val leaf = c.getString(2)
      c.getLong(0).takeIf {
        EntertainmentGrouping.placement(c.text(3) ?: decoded(leaf), roots[channel] + c.getString(1) + leaf).key == key
      }
    }.firstNotNullOfOrNull { it }
  }

  /** Brings a title's date, its channels and its existence in line with its files. */
  private fun settle(title: Long) {
    db.execSQL("DELETE FROM channel_titles WHERE title = ?", arrayOf(title))
    val left = rows("SELECT COUNT(*) FROM files WHERE title = ?", "$title") { it.getInt(0) }.first()
    if (left == 0) {
      db.execSQL("DELETE FROM titles WHERE id = ?", arrayOf(title))
      db.execSQL("DELETE FROM search WHERE docid = ?", arrayOf(title))
      return
    }
    db.execSQL("UPDATE titles SET added = (SELECT MAX(added) FROM files WHERE title = ?) WHERE id = ?", arrayOf(title, title))
    db.execSQL(
      """INSERT INTO channel_titles(channel, title, added)
        SELECT d.channel, f.title, MAX(f.added) FROM files f JOIN folders d ON d.id = f.folder WHERE f.title = ? GROUP BY d.channel""",
      arrayOf(title),
    )
  }

  private fun recount() {
    for (table in listOf("titles", "files")) {
      db.execSQL("UPDATE meta SET value = (SELECT COUNT(*) FROM $table) WHERE key = ?", arrayOf(table))
    }
  }

  private inline fun <T> transaction(block: () -> T): T {
    db.beginTransaction()
    try {
      return block().also { db.setTransactionSuccessful() }
    } finally {
      db.endTransaction()
    }
  }

  // Carrying over

  /**
   * Keeps what this TV read after the Mac did: every folder of [old] that the TV read itself, when the
   * Mac's reading of it in this file is older.
   */
  fun carryOver(old: LibraryFile) = transaction {
    val touched = HashSet<Long>()
    val own = old.rows("SELECT channel, path FROM folders WHERE tv = 1 ORDER BY channel, path") { it.getLong(0) to it.getString(1) }
    for ((oldChannel, path) in own) {
      val root = old.roots[oldChannel] ?: continue
      val channel = roots.entries.firstOrNull { it.value == root }?.key ?: continue
      val before = old.folder(oldChannel, path) ?: continue
      val here = folder(channel, path)
      if (here != null && here.checked >= before.checked) continue
      // A folder that the Mac saw disappear later, alone or with the folders around it, is not brought back.
      if (here == null && path.isNotEmpty()) {
        val around = generateSequence(path) { it.trimEnd('/').substringBeforeLast('/', "").let { up -> if (up.isEmpty()) "" else "$up/" } }
          .drop(1).firstNotNullOfOrNull { folder(channel, it) ?: if (it.isEmpty()) KnownFolder(0, channel, "", null, 0) else null }
        if (around != null && around.checked > before.checked) continue
      }
      val artwork = old.rows("SELECT artwork FROM folders WHERE id = ?", "${before.id}") { it.text(0) }.first()
      val id = putFolder(channel, path, before.modified, before.checked, artwork, byTv = true)
      val files = old.rows("SELECT leaf, name, size, added FROM files WHERE folder = ?", "${before.id}") {
        it.getString(0) to DirectoryEntry(
          it.text(1) ?: decoded(it.getString(0)), root + path + it.getString(0), EntryKind.FILE,
          if (it.isNull(2)) null else it.getLong(2), it.getLong(3),
        )
      }.toMap()
      val mine = rows("SELECT leaf, title FROM files WHERE folder = ?", "$id") { it.getString(0) to it.getLong(1) }.toMap()
      for ((leaf, title) in mine) if (leaf !in files) {
        db.execSQL("DELETE FROM files WHERE folder = ? AND leaf = ?", arrayOf(id, leaf))
        touched += title
      }
      for ((leaf, entry) in files) if (leaf !in mine) touched += insertFile(id, leaf, entry, before.checked)
      val kept = old.children(before).mapTo(HashSet()) { it.path }
      for (child in children(KnownFolder(id, channel, path, null, 0))) {
        if (child.path !in kept && child.checked < before.checked) touched += removeTree(child)
      }
      for (child in kept) if (folder(channel, child) == null) putFolder(channel, child, null, 0, null, byTv = false)
    }
    touched.forEach(::settle)
    recount()
  }

  companion object {
    private const val SUMMARY =
      """t.key, t.name, t.year, t.series, t.poster, t.rating, t.added, t.backdrop, t.overview, t.genres, t.language,
      CASE WHEN t.poster IS NULL THEN (SELECT d.artwork FROM files f JOIN folders d ON d.id = f.folder WHERE f.title = t.id AND d.artwork IS NOT NULL LIMIT 1) END,
      CASE WHEN t.poster IS NULL THEN (SELECT d.channel FROM files f JOIN folders d ON d.id = f.folder WHERE f.title = t.id AND d.artwork IS NOT NULL LIMIT 1) END,
      CASE WHEN t.poster IS NULL THEN (SELECT d.path FROM files f JOIN folders d ON d.id = f.folder WHERE f.title = t.id AND d.artwork IS NOT NULL LIMIT 1) END,
      t.runtime"""
    private val notWord = Regex("[^\\p{L}\\p{N}\\p{M}]+")
    private val likeSpecial = Regex("[\\\\%_]")
    private val tables = setOf("meta", "channels", "folders", "titles", "files", "channel_titles", "search")
    private val genreList = ListSerializer(String.serializer())

    private fun Cursor.text(column: Int): String? = if (isNull(column)) null else getString(column)

    private fun genres(text: String?): List<String> =
      text?.let { runCatching { dataJson.decodeFromString(genreList, it) }.getOrNull() }.orEmpty()

    private fun decoded(leaf: String): String = percentDecode(leaf) ?: leaf

    /** Opens a library that [check] accepted before. */
    fun open(file: File): LibraryFile {
      // Android would otherwise create a missing file, and delete a damaged one.
      val db = try {
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.NO_LOCALIZED_COLLATORS) {}
      } catch (error: SQLiteException) {
        throw LibraryException("bad_library", "The library file cannot be read.")
      }
      return try {
        // A TV may pick another journal by itself. The store expects one file, and a power cut is normal for a TV.
        db.disableWriteAheadLogging()
        db.execSQL("PRAGMA synchronous = FULL")
        db.rawQuery("PRAGMA cache_size = -2048", null).use { it.moveToFirst() }
        LibraryFile(file, db)
      } catch (error: Exception) {
        db.close()
        throw LibraryException("bad_library", "The library file cannot be read.")
      }
    }

    /** Refuses a file this app cannot use, with the reason in plain words. */
    fun check(file: File) {
      fun damaged(): Nothing = throw LibraryException("bad_library", "The library file is damaged. Send it again.")
      val db = try {
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS) {}
      } catch (_: SQLiteException) {
        damaged()
      }
      db.use {
        fun text(sql: String) = db.rawQuery(sql, null).use { c -> if (c.moveToFirst()) c.getString(0) else null }
        try {
          if (db.version > LIBRARY_FORMAT) throw LibraryException("newer_format", "This library needs a newer Myra on the TV.")
          val present = db.rawQuery("SELECT name FROM sqlite_master WHERE type = 'table'", null)
            .use { c -> buildSet { while (c.moveToNext()) add(c.getString(0)) } }
          if (db.version != LIBRARY_FORMAT || !present.containsAll(tables) || text("PRAGMA quick_check(1)") != "ok") damaged()
          // The Mac writes neither; they would run with the changes this TV makes.
          if (text("SELECT 1 FROM sqlite_master WHERE type IN ('trigger', 'view')") != null) damaged()
          if (text("SELECT value FROM meta WHERE key = 'build'").isNullOrEmpty()) damaged()
          if (text("SELECT COUNT(*) FROM channels") == "0") throw LibraryException("bad_library", "The library has no channels.")
        } catch (_: SQLiteException) {
          damaged()
        }
      }
    }
  }
}
