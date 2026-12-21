package com.mehedee.myra.tv.core.home

/** A sorted set of TMDB ids, compact because every record of a large library holds one per family. */
class IdSet private constructor(private val values: IntArray) {
  val size: Int get() = values.size

  operator fun get(index: Int): Int = values[index]

  operator fun contains(id: Int): Boolean = values.binarySearch(id) >= 0

  /** How many ids both sets hold. */
  fun shared(other: IdSet): Int {
    var i = 0
    var j = 0
    var count = 0
    while (i < values.size && j < other.values.size) {
      val difference = values[i].compareTo(other.values[j])
      if (difference == 0) count++
      if (difference <= 0) i++
      if (difference >= 0) j++
    }
    return count
  }

  fun toList(): List<Int> = values.asList()

  override fun equals(other: Any?) = other is IdSet && values.contentEquals(other.values)
  override fun hashCode() = values.contentHashCode()
  override fun toString() = values.contentToString()

  companion object {
    val EMPTY = IdSet(IntArray(0))

    fun of(ids: Collection<Int>): IdSet =
      if (ids.isEmpty()) EMPTY else IdSet(ids.toIntArray().apply { sort() }.distinct().toIntArray())
  }
}

/** What Discovery compares besides genres. Empty without metadata. */
data class DiscoveryFacts(
  val keywords: IdSet = IdSet.EMPTY,
  /** The first eight actors. */
  val cast: IdSet = IdSet.EMPTY,
  val directors: IdSet = IdSet.EMPTY,
  /** TMDB ids of the same kind that TMDB recommends or calls similar. */
  val related: IdSet = IdSet.EMPTY,
) {
  companion object {
    val NONE = DiscoveryFacts()
    const val CAST = 8
  }
}
