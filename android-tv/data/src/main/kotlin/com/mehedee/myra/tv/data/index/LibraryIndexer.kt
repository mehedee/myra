package com.mehedee.myra.tv.data.index

import androidx.room.withTransaction
import com.mehedee.myra.tv.core.DirectoryException
import com.mehedee.myra.tv.core.EntryKind
import com.mehedee.myra.tv.core.UrlBoundary
import com.mehedee.myra.tv.data.LibraryWriter
import com.mehedee.myra.tv.data.dataJson
import com.mehedee.myra.tv.data.db.FileEntity
import com.mehedee.myra.tv.data.db.FolderEntity
import com.mehedee.myra.tv.data.db.MyraDatabase
import com.mehedee.myra.tv.data.db.SQL_CHUNK
import com.mehedee.myra.tv.data.db.SourceEntity
import java.io.IOException
import java.util.TreeSet
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer

/**
 * Crawls one source at a time per call. Files are committed in batches, a failed folder keeps its
 * old rows, and stale rows are removed only when the whole crawl has finished.
 */
internal class LibraryIndexer(
  private val db: MyraDatabase,
  private val writer: LibraryWriter,
  private val fetcher: DirectoryFetcher,
  private val clock: () -> Long = System::currentTimeMillis,
  private val retryDelayMillis: Long = 500,
  private val gate: PlaybackGate = PlaybackGate(),
) {
  private val state = MutableStateFlow(IndexProgress())
  val progress: StateFlow<IndexProgress> = state.asStateFlow()
  private val locks = ConcurrentHashMap<String, Mutex>()
  /** Sources whose scan stopped for playback. */
  private val paused: MutableSet<String> = ConcurrentHashMap.newKeySet()

  /** True when the last scan of [sourceId] stopped for playback and has to run again. */
  fun isPaused(sourceId: String) = sourceId in paused

  private class Folder(val url: String, val path: List<String>, val depth: Int)
  private class Outcome(val folder: Folder, val old: FolderEntity?, val fetched: Result<Fetched>)

  /** Something plays. What was read is saved. */
  private class Paused : Exception()

  /** The source was removed, changed or reset while it was being scanned. */
  private class SourceGone : Exception()

  /** A refresh was asked for. A scan that is already running keeps its progress. */
  fun queued(sourceId: String) {
    if (state.value.sources[sourceId]?.state != ScanState.SCANNING) {
      report(SourceProgress(sourceId, ScanState.QUEUED))
    }
  }

  fun forget(sourceId: String) {
    paused.remove(sourceId)
    state.update { IndexProgress(it.sources - sourceId) }
  }

  private fun report(progress: SourceProgress) =
    state.update { IndexProgress(it.sources + (progress.sourceId to progress)) }

  /**
   * Returns false when the source does not exist, the scan failed completely, or it stopped for
   * playback, which [isPaused] tells.
   */
  suspend fun scan(sourceId: String): Boolean =
    locks.getOrPut(sourceId) { Mutex() }.withLock {
      paused.remove(sourceId)
      try {
        crawl(sourceId)
      } catch (_: Paused) {
        paused.add(sourceId)
        report(SourceProgress(sourceId, ScanState.QUEUED))
        false
      } catch (_: SourceGone) {
        forget(sourceId)
        false
      } catch (error: CancellationException) {
        forget(sourceId)
        throw error
      } catch (error: Exception) {
        report(SourceProgress(sourceId, ScanState.FAILED, error = error.message))
        recordProblem(sourceId, error.message)
        false
      }
    }

  private suspend fun crawl(sourceId: String): Boolean {
    val source = db.sources().get(sourceId) ?: throw SourceGone()
    val boundary = UrlBoundary.of(source.url, sourceId)
    val started = clock()
    // An interrupted scan (the system stopped the worker) continues with the same generation.
    val resuming = source.scanStarted?.let { started - it in 0 until RESUME_MILLIS } == true
    val generation = source.scanGeneration.takeIf { resuming } ?: maxOf(started, (source.scanGeneration ?: 0) + 1)
    current(source) {
      db.sources().update(it.copy(scanGeneration = generation, scanStarted = if (resuming) it.scanStarted else started))
    }

    var progress = SourceProgress(sourceId, ScanState.SCANNING)
    report(progress)
    val queue = ArrayDeque<Folder>()
    val seen = HashSet<String>()
    queue.add(Folder(source.url, emptyList(), 0))
    seen.add(source.url)
    var failedFolders = 0
    // URL prefixes whose old rows must survive this scan.
    val failed = TreeSet<String>()
    var error: String? = null
    var streak = 0
    var truncated = false
    val pendingFiles = ArrayList<FileEntity>()
    val pendingFolders = ArrayList<FolderEntity>()

    suspend fun flush() {
      // A folder snapshot is written after all of its files, so a resume never loses any.
      while (pendingFiles.isNotEmpty()) {
        val batch = ArrayList(pendingFiles.subList(0, minOf(BATCH, pendingFiles.size)))
        current(source, generation) { writer.putScanned(batch, clock()) }
        pendingFiles.subList(0, batch.size).clear()
      }
      if (pendingFolders.isNotEmpty()) {
        current(source, generation) { db.folders().put(pendingFolders) }
        pendingFolders.clear()
      }
    }

    fun enqueue(parent: Folder, name: String, url: String) {
      if (parent.depth >= MAXIMUM_DEPTH || seen.size >= MAXIMUM_FOLDERS) {
        truncated = true
      } else if (seen.add(url)) {
        queue.add(Folder(url, parent.path + name, parent.depth + 1))
      }
    }

    while (queue.isNotEmpty()) {
      if (gate.isPlaying) {
        // Waiting here could outlast the worker's time limit: save and let it be scheduled again.
        flush()
        throw Paused()
      }
      val batch = ArrayList<Folder>()
      while (batch.size < 2 && queue.isNotEmpty()) batch.add(queue.removeFirst())
      val outcomes = coroutineScope {
        batch.map { folder ->
          async {
            val old = db.folders().get(sourceId, folder.url)
            val fetched =
              if (old != null && old.generation == generation) Result.success(Fetched.Unchanged)
              else if (streak >= BREAKER) Result.failure(IOException("The source is not reachable."))
              else fetchWithRetry(folder.url, boundary, old)
            Outcome(folder, old, fetched)
          }
        }.awaitAll()
      }
      for (outcome in outcomes) {
        val folder = outcome.folder
        val fetched = outcome.fetched.getOrNull()
        if (fetched == null) {
          streak++
          failedFolders++
          val prefix = folder.url.trimEnd('/') + "/"
          failed.add(prefix)
          // A redirected folder lists children outside its own address.
          outcome.old?.let { old ->
            for (pair in dataJson.decodeFromString(SUBFOLDERS, old.subfolders)) {
              if (!pair[1].startsWith(prefix)) failed.add(pair[1].trimEnd('/') + "/")
            }
          }
          if (error == null) {
            error = "${folder.path.joinToString("/").ifEmpty { "/" }}: ${outcome.fetched.exceptionOrNull()?.message}"
          }
          progress = progress.copy(failedFolders = failedFolders)
          continue
        }
        streak = 0
        when (fetched) {
          is Fetched.Unchanged -> {
            val old = outcome.old ?: continue
            current(source, generation) { db.files().keepFolder(sourceId, folder.url, old.generation, generation) }
            pendingFolders.add(old.copy(generation = generation))
            for (pair in dataJson.decodeFromString(SUBFOLDERS, old.subfolders)) enqueue(folder, pair[0], pair[1])
            progress = progress.copy(folders = progress.folders + 1, unchangedFolders = progress.unchangedFolders + 1)
          }
          is Fetched.Changed -> {
            val entries = fetched.listing.entries
            val folders = entries.filter { it.kind == EntryKind.FOLDER }
            for (entry in entries) {
              if (entry.kind != EntryKind.FILE || !boundary.contains(entry.url)) continue
              pendingFiles.add(
                FileEntity(
                  url = entry.url,
                  sourceId = sourceId,
                  titleId = "",
                  name = entry.name,
                  relativePath = (folder.path + entry.name).joinToString("/"),
                  folderUrl = folder.url,
                  artworkUrl = fetched.listing.artworkUrl,
                  season = null,
                  episode = null,
                  size = entry.size,
                  modified = entry.modifiedAt,
                  firstDiscovered = 0,
                  generation = generation,
                )
              )
              progress = progress.copy(files = progress.files + 1)
            }
            pendingFolders.add(
              FolderEntity(
                sourceId, folder.url, fetched.validators.etag, fetched.validators.lastModified,
                fetched.validators.hash,
                dataJson.encodeToString(SUBFOLDERS, folders.map { listOf(it.name, it.url) }), generation,
              )
            )
            for (entry in folders) enqueue(folder, entry.name, entry.url)
            progress = progress.copy(folders = progress.folders + 1)
          }
        }
      }
      if (pendingFiles.size >= BATCH || pendingFolders.size >= FOLDER_BATCH) flush()
      report(progress)
    }
    flush()

    val rootFailed = failed.contains(source.url.trimEnd('/') + "/")
    var removed = 0
    if (!rootFailed && !truncated) removed = removeStale(source, generation, outermost(failed))
    val now = clock()
    val ok = failedFolders == 0 && !truncated
    current(source, generation) {
      db.sources().update(
        it.copy(
          lastScan = if (rootFailed) it.lastScan else now,
          lastCompleteScan = if (ok) now else it.lastCompleteScan,
          lastProblem = if (ok) it.lastProblem else now,
          lastError = if (ok) null else error ?: "The source has too many folders; nothing was removed.",
          failedFolders = failedFolders,
          consecutiveFailures = if (ok) 0 else it.consecutiveFailures + 1,
          scanGeneration = null,
          scanStarted = null,
        )
      )
    }
    report(
      progress.copy(
        state = if (rootFailed) ScanState.FAILED else ScanState.DONE, removed = removed, error = error,
      )
    )
    return !rootFailed
  }

  private suspend fun fetchWithRetry(url: String, boundary: UrlBoundary, old: FolderEntity?): Result<Fetched> {
    val known = old?.let { FolderValidators(it.etag, it.lastModified, it.hash) }
    var attempt = 0
    while (true) {
      try {
        return Result.success(fetcher.fetch(url, boundary, known))
      } catch (error: CancellationException) {
        throw error
      } catch (error: Exception) {
        val transient = when (error) {
          is DirectoryException.BadResponse -> error.code == 429 || error.code >= 500
          is IOException -> true
          else -> false
        }
        if (++attempt >= 2 || !transient) return Result.failure(error)
        delay(retryDelayMillis)
      }
    }
  }

  /** Drops prefixes inside another, so the floor of a URL is the only prefix that can hold it. */
  private fun outermost(prefixes: TreeSet<String>): TreeSet<String> {
    val result = TreeSet<String>()
    for (prefix in prefixes) if (result.isEmpty() || !prefix.startsWith(result.last())) result.add(prefix)
    return result
  }

  /** Deletes what this scan did not see, except under folders that could not be read. */
  private suspend fun removeStale(source: SourceEntity, generation: Long, failed: TreeSet<String>): Int {
    var removed = 0
    fun kept(url: String) = failed.floor(url)?.let { url.startsWith(it) } == true
    var after = ""
    while (true) {
      val rows = db.files().stale(source.id, generation, after, SQL_CHUNK)
      if (rows.isEmpty()) break
      after = rows.last().url
      // folderUrl covers a redirected folder, whose files live under the target's address.
      val gone = rows.filter { !kept(it.url) && !kept(it.folderUrl.trimEnd('/') + "/") }
      if (gone.isEmpty()) continue
      current(source, generation) {
        db.files().delete(gone.map { it.url })
        writer.tidy(gone.map { it.titleId }.toSet())
      }
      removed += gone.size
    }
    for (chunk in db.folders().stale(source.id, generation).filter { !kept(it) }.chunked(SQL_CHUNK)) {
      current(source, generation) { db.folders().delete(source.id, chunk) }
    }
    return removed
  }

  /**
   * Runs [block] in a transaction, only while the source still has the scanned address and, with a
   * [generation], nothing has reset the scan.
   */
  private suspend fun current(source: SourceEntity, generation: Long? = null, block: suspend (SourceEntity) -> Unit) {
    db.withTransaction {
      val now = db.sources().get(source.id)
      if (now == null || now.url != source.url || (generation != null && now.scanGeneration != generation)) {
        throw SourceGone()
      }
      block(now)
    }
  }

  private suspend fun recordProblem(sourceId: String, message: String?) {
    db.withTransaction {
      db.sources().get(sourceId)?.let {
        db.sources().update(
          it.copy(lastProblem = clock(), lastError = message, consecutiveFailures = it.consecutiveFailures + 1)
        )
      }
    }
  }

  private companion object {
    const val BATCH = 500
    const val FOLDER_BATCH = 100
    const val BREAKER = 3
    const val MAXIMUM_DEPTH = 32
    const val MAXIMUM_FOLDERS = 100_000
    /** Longer than a film, so that a scan stopped for playback still continues where it was. */
    const val RESUME_MILLIS = 6 * 60 * 60 * 1000L
    val SUBFOLDERS = ListSerializer(ListSerializer(String.serializer()))
  }
}
