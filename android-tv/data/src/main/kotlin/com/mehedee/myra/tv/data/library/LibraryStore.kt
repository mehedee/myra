package com.mehedee.myra.tv.data.library

import java.io.File
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** [generation] grows with every change, so that an open page reads its rows again. */
data class LibraryState(val info: LibraryInfo?, val previous: Boolean, val generation: Int)

/**
 * The library on disk: the file in use, and the one before it. The pointer file names both, so one
 * rename switches them together, and a power cut leaves the old pair or the new one.
 */
class LibraryStore(
  private val folder: File,
  private val clock: () -> Long = System::currentTimeMillis,
  private val io: CoroutineDispatcher = Dispatchers.IO,
) {
  private val lock = Mutex()
  private val pointer = File(folder, "current")
  private var open: LibraryFile? = null
  private var loaded = false
  private val mutableState = MutableStateFlow(LibraryState(null, previous = false, generation = 0))
  val state: StateFlow<LibraryState> = mutableState

  /** Opens the library, and falls back to the previous file when the current one is damaged. */
  suspend fun load() = locked { }

  /** Null without a library. */
  suspend fun <T> read(block: (LibraryFile) -> T): T? = locked { open?.let(block) }

  /** Like [read], for a change: when it was [visible], open pages read their rows again. */
  suspend fun <T> change(visible: (T) -> Boolean, block: (LibraryFile) -> T): T? = locked {
    open?.let(block)?.also { if (visible(it)) publish() }
  }

  private suspend fun <T> locked(block: () -> T): T = withContext(io) {
    lock.withLock {
      if (!loaded) {
        folder.mkdirs()
        val names = names()
        val usable = names.firstOrNull { name -> runCatching { open = LibraryFile.open(File(folder, name)) }.isSuccess }
        // What a broken transfer or an interrupted switch left behind.
        folder.listFiles().orEmpty().filter { it != pointer && it.name !in names && !it.name.removeSuffix("-journal").let(names::contains) }
          .forEach { it.delete() }
        if (usable != null && usable != names.first()) point(listOf(usable))
        loaded = true
        publish()
      }
      block()
    }
  }

  /** A place for a file that is on its way in. The first use of the store clears leftovers, so that comes first. */
  suspend fun incoming(name: String): File = locked { File(folder, name) }

  val freeBytes: Long get() = folder.apply { mkdirs() }.usableSpace

  /**
   * Checks [file] and takes it into use. The library in use stays when anything is wrong with it.
   * The same build twice changes nothing. [build] is the one that was announced, when there was one.
   */
  suspend fun install(file: File, build: String? = null): LibraryInfo = locked {
    val now = open
    LibraryFile.check(file)
    val next = LibraryFile.open(file)
    var finished = false
    try {
      if (build != null && next.info.build != build) throw LibraryException("bad_library", "The library is not the one that was announced.")
      if (next.info.build == now?.info?.build) return@locked now.info
      if (now != null) next.carryOver(now)
      next.close()
      val name = "library-${clock()}.db".let { if (File(folder, it).exists()) "library-${clock() + 1}.db" else it }
      if (!file.renameTo(File(folder, name))) throw LibraryException("no_space", "The library could not be saved on the TV.")
      val opened = LibraryFile.open(File(folder, name))
      try {
        point(listOfNotNull(name, now?.file?.name))
      } catch (error: Exception) {
        opened.close()
        File(folder, name).delete()
        throw error
      }
      finished = true
      swap(opened)
      opened.info
    } finally {
      if (!finished) next.close()
    }
  }

  /** Back to the library before the last transfer. The newer one stays, so this can be undone. */
  suspend fun goBack(): Boolean = locked {
    val names = names()
    val previous = names.getOrNull(1) ?: return@locked false
    val opened = runCatching { LibraryFile.open(File(folder, previous)) }.getOrNull() ?: return@locked false
    point(listOf(previous, names[0]))
    swap(opened)
    true
  }

  private fun swap(next: LibraryFile) {
    val names = names()
    open?.close()
    open = next
    folder.listFiles().orEmpty().filter { it.name.startsWith("library-") && it.name.removeSuffix("-journal") !in names }.forEach { it.delete() }
    publish()
  }

  private fun publish() {
    mutableState.value = LibraryState(open?.freshInfo(), names().size > 1, mutableState.value.generation + 1)
  }

  private fun names(): List<String> {
    val named = if (pointer.exists()) pointer.readLines().filter { it.isNotBlank() && File(folder, it).exists() } else emptyList()
    // A pointer that was lost must not cost the library: the newest files stand in for it.
    return named.ifEmpty { folder.list().orEmpty().filter { it.startsWith("library-") && it.endsWith(".db") }.sortedDescending().take(2) }
  }

  private fun point(names: List<String>) {
    val next = File(folder, "current.next")
    next.outputStream().use { out ->
      out.write(names.joinToString("\n").toByteArray())
      out.fd.sync()
    }
    if (!next.renameTo(pointer)) throw LibraryException("no_space", "The library could not be saved on the TV.")
  }
}
