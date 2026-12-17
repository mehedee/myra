package com.mehedee.myra.tv.core.search

import com.mehedee.myra.tv.core.foldName
import com.mehedee.myra.tv.core.home.isAlphanumeric
import com.mehedee.myra.tv.core.home.isMarkCodePoint

/** Bounded, deterministic spelling tolerance. */
object FuzzySearch {
  const val MAXIMUM_QUERY = 256

  /** Case and accents folded, everything but letters and numbers turned into single spaces. */
  fun normalize(text: String): String {
    val folded = if (text.all { it.code < 0x80 }) text.lowercase() else foldName(text)
    val result = StringBuilder(folded.length)
    var pendingSpace = false
    var i = 0
    while (i < folded.length) {
      val c = folded.codePointAt(i)
      i += Character.charCount(c)
      if (isAlphanumeric(c)) {
        if (pendingSpace && result.isNotEmpty()) result.append(' ')
        pendingSpace = false
        result.appendCodePoint(c)
      } else {
        pendingSpace = true
      }
    }
    return result.toString()
  }

  /** An FTS query of up to 64 trigrams, or null when no word has three letters. */
  fun matchExpression(query: String): String? {
    val fragments = LinkedHashSet<String>()
    for (token in normalize(query).split(' ')) {
      for (i in 0..token.length - 3) {
        fragments.add("\"${token.substring(i, i + 3)}\"")
        if (fragments.size == 64) break
      }
      if (fragments.size == 64) break
    }
    return if (fragments.isEmpty()) null else fragments.joinToString(" OR ")
  }

  /** The distinct trigrams of a text, sorted, for a trigram column. */
  fun indexGrams(text: String): String {
    val seen = sortedSetOf<String>()
    for (word in normalize(text).split(' ')) {
      for (i in 0..word.length - 3) seen.add(word.substring(i, i + 3))
    }
    return seen.joinToString(" ")
  }

  /** Null rejects a candidate; exact phrases precede prefix and approximate token matches. */
  fun score(query: String, name: String): Int? {
    val compiled = CompiledQuery.of(query) ?: return null
    val haystack = normalize(name)
    return compiled.score(haystack, 0, haystack.length).takeIf { it >= 0 }
  }

  /** Levenshtein distance over grapheme clusters, or `maximum + 1` when it is greater. */
  fun editDistance(left: String, right: String, maximum: Int): Int {
    val starts = IntArray(left.length + 1)
    val count = Graphemes.starts(left, 0, left.length, starts)
    return EditDistance(right.length).distance(left, starts, count, right, 0, right.length, maximum)
  }
}

/**
 * Levenshtein distance over grapheme clusters, as Swift compares `[Character]`. Rows are reused,
 * and it gives up once [maximum] is passed.
 */
internal class EditDistance(capacity: Int) {
  private var previous = IntArray(capacity + 1)
  private var current = IntArray(capacity + 1)
  private var starts = IntArray(capacity + 1)

  /** [word] has [size] clusters starting at [wordStarts]; see [Graphemes.starts]. */
  fun distance(
    word: String,
    wordStarts: IntArray,
    size: Int,
    text: String,
    start: Int,
    end: Int,
    maximum: Int,
  ): Int {
    // A text has no more clusters than code units.
    if (size - (end - start) > maximum) return maximum + 1
    if (end - start >= previous.size) {
      val capacity = (end - start) * 2 + 1
      previous = IntArray(capacity)
      current = IntArray(capacity)
      starts = IntArray(capacity)
    }
    val length = Graphemes.starts(text, start, end, starts)
    if (kotlin.math.abs(size - length) > maximum) return maximum + 1
    for (j in 0..length) previous[j] = j
    for (i in 0 until size) {
      val from = wordStarts[i]
      val width = wordStarts[i + 1] - from
      current[0] = i + 1
      var lowest = i + 1
      for (j in 0 until length) {
        val other = starts[j]
        val same =
          starts[j + 1] - other == width && word[from] == text[other] &&
            (width == 1 || word.regionMatches(from, text, other, width))
        var cost = previous[j] + if (same) 0 else 1
        if (previous[j + 1] + 1 < cost) cost = previous[j + 1] + 1
        if (current[j] + 1 < cost) cost = current[j] + 1
        current[j + 1] = cost
        if (cost < lowest) lowest = cost
      }
      if (lowest > maximum) return maximum + 1
      previous = current.also { current = previous }
    }
    return previous[length]
  }
}

/** A query prepared once and matched against many normalised names. Not thread-safe. */
internal class CompiledQuery private constructor(val needle: String) {
  private class Word(val text: String) {
    val starts = IntArray(text.length + 1)
    /** Length in grapheme clusters, the unit of every spelling rule. */
    val size = Graphemes.starts(text, 0, text.length, starts)
    val exactOnly: Boolean
    val threshold: Int
    val letters = letterMask(text, 0, text.length)
    val pairs = pairMask(text)
    /** The most letters and adjacent pairs that [threshold] edits can remove. */
    val spareLetters: Int
    val sparePairs: Int

    init {
      val digits = (0 until size).all { Character.isDigit(text.codePointAt(starts[it])) }
      exactOnly = digits || size < 4
      threshold = if (exactOnly) 0 else if (size >= 8) 2 else 1
      val widest = IntArray(size) { starts[it + 1] - starts[it] }.apply { sort() }.takeLast(threshold)
      spareLetters = widest.sum()
      sparePairs = widest.sumOf { it + 1 }
    }
  }

  private val words = needle.split(' ').map(::Word)
  private val distance = EditDistance(64)

  /** True when some word is long enough for spelling tolerance. */
  val isApproximate: Boolean = words.any { it.size >= 3 }

  /**
   * False only when no name with these character sets can match: one edit changes one grapheme
   * cluster, so it removes at most that cluster's letters and one more adjacent pair than that.
   */
  fun mayMatch(letters: Long, pairs: Long): Boolean {
    for (word in words) {
      if (java.lang.Long.bitCount(word.letters and letters.inv()) > word.spareLetters) return false
      if (java.lang.Long.bitCount(word.pairs and pairs.inv()) > word.sparePairs) return false
    }
    return true
  }

  /** The score of the normalised name `text[start, end)`, or -1. Allocates nothing. */
  fun score(text: String, start: Int, end: Int): Int {
    val length = end - start
    if (length == needle.length && text.regionMatches(start, needle, 0, length)) return 0
    if (contains(text, start, end)) return 10
    var total = 20
    for (word in words) {
      var best = Int.MAX_VALUE
      var from = start
      while (from < end) {
        var to = text.indexOf(' ', from)
        if (to < 0 || to > end) to = end
        val cost = cost(word, text, from, to)
        if (cost < best) best = cost
        if (best == 0) break
        from = to + 1
      }
      if (best == Int.MAX_VALUE) return -1
      total += best
    }
    return total
  }

  fun contains(text: String, start: Int, end: Int): Boolean {
    var i = start
    val last = end - needle.length
    while (i <= last) {
      if (text.regionMatches(i, needle, 0, needle.length)) return true
      i++
    }
    return false
  }

  private fun cost(word: Word, text: String, start: Int, end: Int): Int {
    val length = end - start
    val size = word.text.length
    if (length >= size && text.regionMatches(start, word.text, 0, size)) return if (length == size) 0 else 1
    if (word.exactOnly) return Int.MAX_VALUE
    val result = distance.distance(word.text, word.starts, word.size, text, start, end, word.threshold)
    return if (result <= word.threshold) 10 + result else Int.MAX_VALUE
  }

  companion object {
    fun of(query: String): CompiledQuery? {
      val needle = FuzzySearch.normalize(query)
      if (needle.isEmpty() || needle.length > FuzzySearch.MAXIMUM_QUERY) return null
      return CompiledQuery(needle)
    }

    fun letterMask(text: String, start: Int, end: Int): Long {
      var mask = 0L
      for (i in start until end) {
        val c = text[i]
        if (c == ' ' || c == '\n') continue
        val bit = when (c) {
          in 'a'..'z' -> c - 'a'
          in '0'..'9' -> 26 + (c - '0')
          else -> 36 + c.code % 28
        }
        mask = mask or (1L shl bit)
      }
      return mask
    }

    fun pairMask(text: String): Long {
      var mask = 0L
      for (i in 1 until text.length) {
        val a = text[i - 1]
        val b = text[i]
        if (a == ' ' || a == '\n' || b == ' ' || b == '\n') continue
        mask = mask or (1L shl ((a.code * 31 + b.code) % 64))
      }
      return mask
    }
  }
}
