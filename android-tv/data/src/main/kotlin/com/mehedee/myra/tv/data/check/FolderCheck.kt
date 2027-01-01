package com.mehedee.myra.tv.data.check

import com.mehedee.myra.tv.core.DirectoryException
import com.mehedee.myra.tv.core.EntryKind
import com.mehedee.myra.tv.core.SeriesFolder
import com.mehedee.myra.tv.core.UrlBoundary
import com.mehedee.myra.tv.core.percentDecode
import com.mehedee.myra.tv.data.PlaybackGate
import com.mehedee.myra.tv.data.library.KnownFolder
import com.mehedee.myra.tv.data.library.LibraryStore
import java.io.IOException
import java.time.ZoneId
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** [target] is "channel:<id>" or "title:<key>". */
data class CheckProgress(
  val target: String,
  val running: Boolean = true,
  /** The folder being read, as a person would write it. */
  val folder: String = "",
  val read: Int = 0,
  val added: Int = 0,
  val failed: Int = 0,
  /** A film started, so the check stopped. */
  val interrupted: Boolean = false,
)

/**
 * "Check for new": reads folders one after another and saves each before the next. A folder that cannot
 * be read keeps its titles, and its date stays unknown, so the next check reads it again.
 */
internal class FolderCheck(
  private val store: LibraryStore,
  private val fetcher: DirectoryFetcher,
  private val playback: PlaybackGate,
  private val clock: () -> Long,
  private val report: (CheckProgress) -> Unit,
) {
  private var progress = CheckProgress("")
  private class FilmStarted : Exception()

  /** The top folder, then only folders that are new or have another date. */
  suspend fun channel(channel: Long) = reporting {
    walk(Place(channel) ?: return@reporting, "", null, depth = 0)
  }

  /** A film's folder; for a series the show's folder and every folder in it, whatever their dates say. */
  suspend fun title(key: String) = reporting {
    val folders = store.read { it.foldersOf(key) }.orEmpty()
    for ((channel, own) in folders.groupBy { it.channel }) {
      val place = Place(channel) ?: continue
      for (path in own.mapTo(LinkedHashSet()) { showFolder(it.path) }) {
        if (path.isEmpty()) continue
        val before = store.read { it.folder(channel, path) }?.modified
        val listing = read(place, path) ?: continue
        var complete = true
        for (child in listing.folders) complete = walk(place, child.path, child.date, depth = 1) && complete
        // Its own date is the parent's to tell. The old one still counts: the folder was just read.
        if (complete) store.change({ false }) { it.completed(channel, path, before) }
      }
    }
  }

  private fun showFolder(path: String): String {
    val name = path.trimEnd('/').substringAfterLast('/')
    val parent = path.trimEnd('/').substringBeforeLast('/', "")
    val plain = percentDecode(name) ?: name
    val season = SeriesFolder.seasonNumber(plain) != null || plain.startsWith("special", ignoreCase = true)
    return if (season && parent.isNotEmpty()) "$parent/" else path
  }

  private inline fun reporting(block: () -> Unit) {
    try {
      block()
    } catch (_: FilmStarted) {
      progress = progress.copy(interrupted = true)
    }
    report(progress.copy(running = false))
  }

  private class Place(val channel: Long, val root: String, val boundary: UrlBoundary, val zone: ZoneId)

  private suspend fun Place(channel: Long): Place? = store.read { library ->
    library.channels().firstOrNull { it.id == channel }?.let { Place(channel, it.root, UrlBoundary.of(it.root), library.zone) }
  }

  private class Child(val path: String, val date: Long?, val known: KnownFolder?)
  private class Listed(val folders: List<Child>)

  /** True when this folder and everything that changed below it was read. */
  private suspend fun walk(place: Place, path: String, date: Long?, depth: Int): Boolean {
    val listing = read(place, path) ?: return false
    var complete = true
    for (child in listing.folders) {
      val known = child.known?.modified
      if (known != null && known == child.date) continue
      // A link that leads back up would never end.
      if (depth < DEPTH) complete = walk(place, child.path, child.date, depth + 1) && complete
    }
    if (complete) store.change({ false }) { it.completed(place.channel, path, date) }
    return complete
  }

  /** Reads one folder from its server and saves it. Null when it could not be read. */
  private suspend fun read(place: Place, path: String): Listed? {
    currentCoroutineContext().ensureActive()
    if (playback.isPlaying) throw FilmStarted()
    val name = path.trimEnd('/').substringAfterLast('/')
    progress = progress.copy(folder = percentDecode(name) ?: name)
    report(progress)
    val listing = try {
      fetcher.fetch(place.root + path, place.boundary, place.zone)
    } catch (error: Exception) {
      if (error !is IOException && error !is DirectoryException) throw error
      null
    }
    val known = store.read { library -> library.folder(place.channel, path)?.let(library::children) }.orEmpty().associateBy { it.path }
    // A disk that is not mounted looks like an empty folder. Nothing is removed for that.
    val lost = listing != null && listing.entries.isEmpty() &&
      (known.isNotEmpty() || store.read { it.holdsFiles(place.channel, path) } == true)
    if (listing == null || lost) {
      progress = progress.copy(failed = progress.failed + 1)
      report(progress)
      return null
    }
    val added = store.change({ it.changed }) { it.save(place.channel, path, listing, clock()) }?.added ?: 0
    progress = progress.copy(read = progress.read + 1, added = progress.added + added)
    report(progress)
    val prefix = place.root + path
    return Listed(
      listing.entries.filter { it.kind == EntryKind.FOLDER && it.url.startsWith(prefix) }.map {
        val child = it.url.removePrefix(place.root).trimEnd('/') + "/"
        Child(child, it.modifiedAt, known[child])
      },
    )
  }

  private companion object {
    const val DEPTH = 12
  }
}
