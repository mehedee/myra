package com.mehedee.myra.tv.core.search

import com.mehedee.myra.tv.core.Title
import com.mehedee.myra.tv.core.trimSpaces

/**
 * One searchable thing: a title or a file. Each name is scored on its own and the best wins, so
 * [names] holds the display name and its aliases. [sortKey] orders equal scores.
 */
data class SearchDocument(val id: String, val names: List<String>, val sortKey: String = names.firstOrNull().orEmpty()) {
  companion object {
    /** File names kept per title, so a very long series stays bounded. */
    const val MAXIMUM_FILE_NAMES = 200

    /** The display name, the parsed name (with its year) and every distinct file name. */
    fun of(title: Title): SearchDocument {
      val files = LinkedHashSet<String>()
      for (version in title.versions) {
        files.add(version.media.entry.name)
        if (files.size == MAXIMUM_FILE_NAMES) break
      }
      return SearchDocument(
        title.id,
        listOfNotNull(title.displayName, title.name, title.year?.let { "${title.name} $it" }) + files,
        title.displayName,
      )
    }
  }
}

data class SearchPage(val ids: List<String>, val total: Int)

/**
 * An in-memory index. Names are normalised once; a query allocates only its hit list.
 * A title with three short names costs about 170 bytes (JVM estimate from the benchmark test), and
 * names outside Latin-1 cost more. A 100-episode series
 * with its file names costs about 6 KB (JVM estimate). The id string, held by the catalogue too, is extra. Build it off
 * the main thread. Immutable; searches may run on any thread.
 */
class FuzzySearchIndex private constructor(private val entries: Array<Entry>) {
  private class Entry(
    val id: String,
    /** Normalised names joined by '\n'. */
    val keys: String,
    val letters: Long,
    val pairs: Long,
  )

  constructor(documents: Iterable<SearchDocument>) : this(sorted(documents))

  val size: Int get() = entries.size

  /**
   * Best matches first. Queries under three characters match nothing. When no word has three
   * letters, only names containing the query match. [isCancelled] stops a superseded search,
   * which then returns an empty page.
   */
  fun search(
    query: String,
    limit: Int = 50,
    offset: Int = 0,
    fuzzy: Boolean = true,
    isCancelled: () -> Boolean = { false },
  ): SearchPage {
    val empty = SearchPage(emptyList(), 0)
    if (query.trimSpaces().length < MINIMUM_QUERY) return empty
    val compiled = CompiledQuery.of(query) ?: return empty
    val approximate = fuzzy && compiled.isApproximate
    // Hits are packed as score and position, so sorting them needs no objects.
    var hits = LongArray(256)
    var count = 0
    for (position in entries.indices) {
      if (position and 2047 == 0 && isCancelled()) return empty
      val entry = entries[position]
      val score = if (approximate) best(compiled, entry) else if (compiled.contains(entry.keys, 0, entry.keys.length)) 0 else -1
      if (score < 0) continue
      if (count == hits.size) hits = hits.copyOf(count * 2)
      hits[count++] = (score.toLong() shl 32) or position.toLong()
    }
    hits.sort(0, count)
    val from = offset.coerceIn(0, count)
    val to = minOf(count, from + limit.coerceIn(1, MAXIMUM_PAGE))
    return SearchPage((from until to).map { entries[(hits[it] and 0xFFFFFFFFL).toInt()].id }, count)
  }

  private fun best(query: CompiledQuery, entry: Entry): Int {
    if (!query.mayMatch(entry.letters, entry.pairs)) return -1
    val keys = entry.keys
    var best = -1
    var start = 0
    while (start <= keys.length) {
      var end = keys.indexOf('\n', start)
      if (end < 0) end = keys.length
      val score = query.score(keys, start, end)
      if (score >= 0 && (best < 0 || score < best)) best = score
      if (best == 0) break
      start = end + 1
    }
    return best
  }

  /** Saves the normalised keys, so [read] needs no normalising. */
  fun write(out: java.io.DataOutput) {
    out.writeInt(entries.size)
    for (entry in entries) {
      val id = entry.id.toByteArray(Charsets.UTF_8)
      out.writeInt(id.size)
      out.write(id)
      val keys = entry.keys.toByteArray(Charsets.UTF_8)
      out.writeInt(keys.size)
      out.write(keys)
    }
  }

  /**
   * Makes the keys of each document as it is added, so the raw names are not kept and the work is
   * spread over the build. [build] only sorts. Not thread-safe.
   */
  class Builder {
    private val sorted = ArrayList<Pair<String, Entry>>()

    fun add(document: SearchDocument) {
      val keys = document.names.map(FuzzySearch::normalize).filter { it.isNotEmpty() }.distinct()
        .joinToString("\n")
      if (keys.isEmpty()) return
      sorted.add(document.sortKey.lowercase() to entry(document.id, keys))
    }

    /** [beforeSort] runs when the most memory is held, for measurement. */
    fun build(beforeSort: () -> Unit = {}): FuzzySearchIndex {
      beforeSort()
      sorted.sortWith(compareBy<Pair<String, Entry>> { it.first }.thenBy { it.second.id })
      return FuzzySearchIndex(Array(sorted.size) { sorted[it].second })
    }
  }

  companion object {
    private fun sorted(documents: Iterable<SearchDocument>): Array<Entry> {
      val builder = Builder()
      for (document in documents) builder.add(document)
      return builder.build().entries
    }

    private fun entry(id: String, keys: String) =
      Entry(id, keys, CompiledQuery.letterMask(keys, 0, keys.length), CompiledQuery.pairMask(keys))

    /** Reads what [write] wrote: entries are already in order, only the letter masks are made. */
    fun read(input: java.io.DataInput, id: (String) -> String = { it }): FuzzySearchIndex {
      val count = input.readInt()
      if (count < 0 || count > MAXIMUM_ENTRIES) throw java.io.IOException("Bad search size")
      fun text(): String {
        val size = input.readInt()
        if (size < 0 || size > MAXIMUM_KEYS) throw java.io.IOException("Bad search text")
        val bytes = ByteArray(size)
        input.readFully(bytes)
        return String(bytes, Charsets.UTF_8)
      }
      return FuzzySearchIndex(Array(count) { entry(id(text()), text()) })
    }

    private const val MAXIMUM_ENTRIES = 10_000_000
    private const val MAXIMUM_KEYS = 1 shl 24
    const val MINIMUM_QUERY = 3
    const val MAXIMUM_PAGE = 500
  }
}
