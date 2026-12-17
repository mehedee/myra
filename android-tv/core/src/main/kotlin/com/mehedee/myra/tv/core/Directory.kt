package com.mehedee.myra.tv.core

import java.text.CollationKey
import java.text.Collator
import java.util.Locale

sealed class DirectoryException(message: String) : Exception(message) {
  class InvalidUrl : DirectoryException("The address is not a valid HTTP URL.")
  class OutsideCategoryRoot : DirectoryException("The address is outside this category.")
  class UnsupportedListing : DirectoryException("This page is not a supported directory listing.")
  class BadResponse(val code: Int) : DirectoryException("The server returned HTTP status $code.")
}

enum class EntryKind { FOLDER, FILE }

/** One row of a listing. [url] is the absolute URL string; [modifiedAt] is epoch milliseconds. */
data class DirectoryEntry(
  val name: String,
  val url: String,
  val kind: EntryKind,
  val size: Long? = null,
  val modifiedAt: Long? = null,
)

data class DirectoryListing(val url: String, val entries: List<DirectoryEntry>, val artworkUrl: String?)

object MediaFileType {
  private val video = setOf("mp4", "mkv", "avi", "mov", "m4v", "ts", "webm")
  private val image = setOf("jpg", "jpeg", "png", "webp")

  fun isVideo(entry: DirectoryEntry): Boolean = entry.kind == EntryKind.FILE && extension(entry) in video

  fun isArtwork(entry: DirectoryEntry): Boolean = entry.kind == EntryKind.FILE && extension(entry) in image

  private fun extension(entry: DirectoryEntry) =
    MediaUrl.parse(entry.url)?.pathExtension?.lowercase().orEmpty()
}

/**
 * Approximates Foundation's `localizedStandardCompare`: locale collation with digit runs compared
 * as numbers. Only used for display order, never for identity.
 */
object NaturalOrder : Comparator<String> {
  private val digits = Regex("[0-9]+")
  private val collator = ThreadLocal.withInitial { Collator.getInstance(Locale.US) }

  /** A precomputed sort key: build one per name, then compare keys. */
  internal class Key(private val collation: CollationKey, private val name: String) : Comparable<Key> {
    override fun compareTo(other: Key): Int {
      val result = collation.compareTo(other.collation)
      return if (result != 0) result else name.compareTo(other.name)
    }
  }

  internal fun key(name: String): Key =
    Key(collator.get()!!.getCollationKey(digits.replace(name) { it.value.padStart(20, '0') }), name)

  override fun compare(a: String, b: String): Int = key(a).compareTo(key(b))
}

enum class DirectorySortField { NAME, DATE }

object DirectoryEntrySorter {
  /** Folders always come first. Entries without a date follow dated ones in both directions. */
  fun sorted(
    entries: List<DirectoryEntry>,
    by: DirectorySortField,
    ascending: Boolean,
  ): List<DirectoryEntry> =
    entries.map { it to NaturalOrder.key(it.name) }.sortedWith { (left, leftKey), (right, rightKey) ->
      if (left.kind != right.kind) return@sortedWith if (left.kind == EntryKind.FOLDER) -1 else 1
      val names = leftKey.compareTo(rightKey)
      val comparison =
        when (by) {
          DirectorySortField.NAME -> names
          DirectorySortField.DATE -> {
            val l = left.modifiedAt
            val r = right.modifiedAt
            when {
              l != null && r != null -> l.compareTo(r)
              l == null && r == null -> names
              l == null -> return@sortedWith 1
              else -> return@sortedWith -1
            }
          }
        }
      if (comparison == 0) names else if (ascending) comparison else -comparison
    }.map { it.first }
}
