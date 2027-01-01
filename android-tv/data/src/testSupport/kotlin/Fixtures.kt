package com.mehedee.myra.tv.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.mehedee.myra.tv.core.EntertainmentGrouping
import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.core.percentDecode
import com.mehedee.myra.tv.data.db.MyraDatabase
import com.mehedee.myra.tv.data.library.LibraryStore
import java.io.File
import java.util.UUID

const val ROOT = "http://media.test/English/"

/** A file for [makeLibrary]: its folder below the channel's root and its encoded name. */
data class Film(val folder: String, val leaf: String, val added: Long = 1_000, val size: Long? = 5_000, val channel: Int = 1)

/**
 * Writes a library as Contract A says it. [folders] gives the dates that parents list; a folder of a file
 * that is not named gets 100.
 */
fun makeLibrary(
  file: File,
  files: List<Film>,
  folders: Map<String, Long?> = emptyMap(),
  roots: List<String> = listOf(ROOT),
  build: String = UUID.randomUUID().toString(),
  format: Int = 1,
  checked: Long = 500,
  posters: Map<String, String> = emptyMap(),
  details: Map<String, String> = emptyMap(),
  names: Map<String, String> = emptyMap(),
): String {
  file.delete()
  val db = SQLiteDatabase.openOrCreateDatabase(file, null)
  listOf(
    "CREATE TABLE meta(key TEXT PRIMARY KEY, value TEXT)",
    "CREATE TABLE channels(id INTEGER PRIMARY KEY, name TEXT NOT NULL, root TEXT NOT NULL UNIQUE, position INTEGER NOT NULL)",
    "CREATE TABLE folders(id INTEGER PRIMARY KEY, channel INTEGER NOT NULL, path TEXT NOT NULL, modified INTEGER, checked INTEGER NOT NULL, artwork TEXT, tv INTEGER NOT NULL DEFAULT 0, UNIQUE(channel, path))",
    "CREATE TABLE titles(id INTEGER PRIMARY KEY, key TEXT NOT NULL UNIQUE, name TEXT NOT NULL, year TEXT, series INTEGER NOT NULL, sort TEXT NOT NULL, added INTEGER NOT NULL, rating REAL, poster TEXT, backdrop TEXT, overview TEXT, genres TEXT, language TEXT, runtime INTEGER, release TEXT, details TEXT)",
    "CREATE TABLE files(id INTEGER PRIMARY KEY, folder INTEGER NOT NULL, title INTEGER NOT NULL, leaf TEXT NOT NULL, name TEXT, size INTEGER, season INTEGER, episode INTEGER, added INTEGER NOT NULL)",
    "CREATE TABLE channel_titles(channel INTEGER NOT NULL, title INTEGER NOT NULL, added INTEGER NOT NULL, PRIMARY KEY(channel, added DESC, title)) WITHOUT ROWID",
    "CREATE VIRTUAL TABLE search USING fts4(name, tokenize=unicode61 \"remove_diacritics=1\", prefix=\"2,3\")",
    "CREATE INDEX files_title ON files(title)", "CREATE INDEX files_folder ON files(folder, leaf)",
    "CREATE INDEX titles_added ON titles(added DESC)", "CREATE INDEX channel_titles_title ON channel_titles(title)",
  ).forEach(db::execSQL)
  roots.forEachIndexed { i, root -> db.execSQL("INSERT INTO channels VALUES(?, ?, ?, ?)", arrayOf(i + 1, root.trimEnd('/').substringAfterLast('/'), root, i)) }
  val folderIds = HashMap<Pair<Int, String>, Long>()
  fun folder(channel: Int, path: String): Long = folderIds.getOrPut(channel to path) {
    val parent = path.trimEnd('/').substringBeforeLast('/', "")
    if (path.isNotEmpty()) folder(channel, if (parent.isEmpty()) "" else "$parent/")
    db.execSQL(
      "INSERT INTO folders(channel, path, modified, checked) VALUES(?, ?, ?, ?)",
      arrayOf(channel, path, if (path.isEmpty()) null else if (path in folders) folders[path] else 100L, checked),
    )
    folderIds.size + 1L
  }
  val titles = LinkedHashMap<String, Long>()
  for (film in files) {
    val name = percentDecode(film.leaf)!!
    val placement = EntertainmentGrouping.placement(name, roots[film.channel - 1] + film.folder + film.leaf)
    val title = titles.getOrPut(placement.key) {
      val id = titles.size + 1L
      val shown = names[placement.key] ?: placement.name
      db.execSQL(
        "INSERT INTO titles(id, key, name, year, series, sort, added, poster, details) VALUES(?, ?, ?, ?, ?, ?, 0, ?, ?)",
        arrayOf(id, placement.key, shown, placement.year, if (placement.kind == Kind.SERIES) 1 else 0, EntertainmentGrouping.sortKey(shown), posters[placement.key], details[placement.key]),
      )
      db.execSQL("INSERT INTO search(docid, name) VALUES(?, ?)", arrayOf(id, shown))
      id
    }
    db.execSQL(
      "INSERT INTO files(folder, title, leaf, size, season, episode, added) VALUES(?, ?, ?, ?, ?, ?, ?)",
      arrayOf(folder(film.channel, film.folder), title, film.leaf, film.size, placement.season, placement.episode, film.added),
    )
  }
  for (path in folders.keys) folder(1, path)
  db.execSQL("UPDATE titles SET added = (SELECT MAX(added) FROM files WHERE title = titles.id)")
  db.execSQL("INSERT INTO channel_titles SELECT d.channel, f.title, MAX(f.added) FROM files f JOIN folders d ON d.id = f.folder GROUP BY 1, 2")
  val facts = mapOf("format" to "$format", "build" to build, "built" to "1", "zone" to "Asia/Dhaka", "channels" to "${roots.size}", "titles" to "${titles.size}", "files" to "${files.size}")
  facts.forEach { (key, value) -> db.execSQL("INSERT INTO meta VALUES(?, ?)", arrayOf(key, value)) }
  db.version = format
  db.close()
  File(file.path + "-journal").delete()
  return build
}

/** A library with an in-memory personal database, and a place for its files. */
class TestLibrary(val now: LongArray = longArrayOf(10_000)) {
  private val context = ApplicationProvider.getApplicationContext<Context>()
  val folder = File(context.cacheDir, UUID.randomUUID().toString()).apply { mkdirs() }
  val store = LibraryStore(File(folder, "library"), { now[0] })
  val gate = PlaybackGate { now[0] }
  val library = MyraLibrary(
    Room.inMemoryDatabaseBuilder(context, MyraDatabase::class.java).allowMainThreadQueries().build(), store, gate, clock = { now[0] },
  )

  suspend fun install(files: List<Film>, folders: Map<String, Long?> = emptyMap(), roots: List<String> = listOf(ROOT), checked: Long = 500): String {
    val incoming = store.incoming("incoming.db")
    return makeLibrary(incoming, files, folders, roots, checked = checked).also { library.install(incoming) }
  }
}
