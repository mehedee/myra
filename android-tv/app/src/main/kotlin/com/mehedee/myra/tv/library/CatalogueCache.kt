package com.mehedee.myra.tv.library

import com.mehedee.myra.tv.core.home.HomeCatalogueIndex
import com.mehedee.myra.tv.core.home.RecordReader
import com.mehedee.myra.tv.core.home.RecordWriter
import com.mehedee.myra.tv.core.search.FuzzySearchIndex
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.CheckedOutputStream
import java.util.zip.CRC32

/**
 * The built [Catalogue] on disk, so the next launch needs no rebuild. It is a cache: any file that
 * is missing, cut short, from another app version or fails its checksum reads as null and is
 * replaced by the next build.
 *
 * [version] is the app's version code and [build] the commit it was built from. A new app version, or
 * a rebuilt one with other record logic, may sort or classify titles differently, so a file is
 * only read by the build that wrote it. [DERIVATION] is raised by hand when the logic that makes
 * records changes without the format changing.
 */
class CatalogueCache(private val file: File, private val version: Int, private val build: String = "") {
  /**
   * What the file was built from: the database generation, the library of each source and the
   * name and root address of each, which also feed the records (a file without a resolution tag
   * takes its quality from the source's name).
   */
  internal data class Stamp(
    val generation: Long,
    val libraries: Map<String, String>,
    val origins: Map<String, String> = emptyMap(),
  )

  internal class Saved(val catalogue: Catalogue, val stamp: Stamp)

  /** False when the search keys were released, as they are during a rebuild. */
  internal fun write(catalogue: Catalogue, stamp: Stamp): Boolean {
    val search = catalogue.search ?: return false
    val temporary = File(file.path + ".tmp")
    try {
      val checksum = CRC32()
      // The buffer is in front of the checksum, so the checksum sees large blocks, not single bytes.
      DataOutputStream(BufferedOutputStream(CheckedOutputStream(FileOutputStream(temporary), checksum), BUFFER)).use { out ->
        out.writeInt(MAGIC)
        out.writeInt(FORMAT)
        out.writeInt(version)
        out.writeInt(DERIVATION)
        out.writeUTF(build)
        out.writeLong(stamp.generation)
        out.writeInt(stamp.libraries.size)
        for ((id, library) in stamp.libraries) {
          out.writeUTF(id)
          out.writeUTF(library)
        }
        out.writeInt(stamp.origins.size)
        for ((id, origin) in stamp.origins) {
          out.writeUTF(id)
          out.writeUTF(origin)
        }
        out.writeInt(catalogue.seasons.size)
        val records = RecordWriter(out)
        for ((id, count) in catalogue.seasons) {
          records.text(id)
          records.int(count)
        }
        val list = catalogue.index.records
        out.writeInt(list.size)
        for (record in list.toList()) records.record(record)
        search.write(out)
        out.flush()
        // The checksum covers everything before it.
        out.writeLong(checksum.value)
      }
      return temporary.renameTo(file) || (file.delete() && temporary.renameTo(file))
    } catch (_: IOException) {
      temporary.delete()
      return false
    }
  }

  internal fun read(): Saved? {
    if (!file.isFile) return null
    return try {
      val source = Summed(FileInputStream(file))
      DataInputStream(source).use { input ->
        if (input.readInt() != MAGIC || input.readInt() != FORMAT || input.readInt() != version) return null
        if (input.readInt() != DERIVATION || input.readUTF() != build) return null
        val generation = input.readLong()
        val libraries = LinkedHashMap<String, String>()
        repeat(bounded(input.readInt())) { libraries[input.readUTF()] = input.readUTF() }
        val origins = LinkedHashMap<String, String>()
        repeat(bounded(input.readInt())) { origins[input.readUTF()] = input.readUTF() }
        val seasonCount = bounded(input.readInt())
        val records = RecordReader(input)
        val seasons = HashMap<String, Int>(seasonCount * 2)
        repeat(seasonCount) { seasons[records.text()] = records.int() }
        val count = bounded(input.readInt())
        val list = ArrayList<com.mehedee.myra.tv.core.home.TitleRecord>(count)
        repeat(count) { list.add(records.record()) }
        val ids = HashMap<String, String>(count * 2)
        for (record in list) ids[record.id] = record.id
        val search = FuzzySearchIndex.read(input) { ids[it] ?: it }
        val expected = source.checksum()
        if (input.readLong() != expected) return null
        if (input.read() != -1) return null
        Saved(Catalogue(HomeCatalogueIndex(list), search, seasons, libraries), Stamp(generation, libraries, origins))
      }
    } catch (_: IOException) {
      null
    } catch (_: RuntimeException) {
      null
    }
  }

  fun delete() {
    file.delete()
  }

  private fun bounded(size: Int): Int {
    if (size < 0 || size > LIMIT) throw IOException("Bad size")
    return size
  }

  /**
   * A buffered stream that sums the bytes read so far, not the bytes buffered ahead, and sums
   * them in blocks. [checksum] covers exactly what was handed out before the call.
   */
  private class Summed(private val source: InputStream) : InputStream() {
    private val buffer = ByteArray(BUFFER)
    private val sum = CRC32()
    private var position = 0
    private var limit = 0
    private var summed = 0

    private fun fill(): Boolean {
      sum.update(buffer, summed, position - summed)
      position = 0
      summed = 0
      limit = 0
      val count = source.read(buffer, 0, buffer.size)
      if (count <= 0) return false
      limit = count
      return true
    }

    override fun read(): Int {
      if (position == limit && !fill()) return -1
      return buffer[position++].toInt() and 0xFF
    }

    override fun read(target: ByteArray, offset: Int, length: Int): Int {
      if (length == 0) return 0
      if (position == limit && !fill()) return -1
      val count = minOf(length, limit - position)
      System.arraycopy(buffer, position, target, offset, count)
      position += count
      return count
    }

    fun checksum(): Long {
      sum.update(buffer, summed, position - summed)
      summed = position
      return sum.value
    }

    override fun close() = source.close()
  }

  private companion object {
    const val MAGIC = 0x4D595243
    /** The file layout. Version 1 was written by the builds before World titles; they are never read. */
    const val FORMAT = 2
    /**
     * Raised whenever the code that derives a record changes without the layout changing. 3: records
     * carry audio languages, from the file names or from the tracks of a release that played.
     * 4: records carry what Discovery v2 compares.
     */
    const val DERIVATION = 4
    const val BUFFER = 64 * 1024
    const val LIMIT = 10_000_000
  }
}
