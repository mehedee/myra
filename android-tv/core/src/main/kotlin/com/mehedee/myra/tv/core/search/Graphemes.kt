package com.mehedee.myra.tv.core.search

import com.mehedee.myra.tv.core.home.isMarkCodePoint

/**
 * Grapheme cluster boundaries as Swift's `Character` draws them, for normalised names (letters,
 * marks and numbers only). `java.text.BreakIterator` differs between the JDK and Android, so the
 * UAX #29 rules that can apply to such text are spelled out: marks, Hangul jamo and the Indic
 * conjuncts of Devanagari, Bengali, Gujarati, Oriya, Telugu and Malayalam.
 */
internal object Graphemes {
  /**
   * Writes the start of each cluster of `text[start, end)` into [into], then [end], and returns
   * the cluster count. [into] needs `end - start + 1` slots. Allocates nothing.
   */
  fun starts(text: String, start: Int, end: Int, into: IntArray): Int {
    var count = 0
    var previous = 0
    // 1 after an Indic consonant, 2 once a virama follows it.
    var conjunct = 0
    var i = start
    while (i < end) {
      val c = text.codePointAt(i)
      // Nothing below U+0300 extends a cluster.
      val consonant = c >= 0x300 && isIndicConsonant(c)
      val joins =
        c >= 0x300 && i > start &&
          (extends(c) || (consonant && conjunct == 2) || joinsHangul(previous, c))
      if (!joins) {
        into[count++] = i
        conjunct = 0
      }
      if (consonant) conjunct = 1 else if (conjunct == 1 && isVirama(c)) conjunct = 2
      previous = c
      i += Character.charCount(c)
    }
    into[count] = end
    return count
  }

  private fun extends(c: Int): Boolean =
    when (c) {
      // Thai and Lao "am", and the halfwidth kana voicing marks, are letters that extend.
      0x0E33, 0x0EB3, 0xFF9E, 0xFF9F -> true
      // Myanmar, Tai Tham and similar spacing marks that start their own cluster.
      0x102B, 0x102C, 0x1038, in 0x1062..0x1064, in 0x1067..0x106D, 0x1083, in 0x1087..0x108C,
      0x108F, in 0x109A..0x109C, 0x1A61, 0x1A63, 0x1A64, 0xAA7B, 0xAA7D -> false
      else -> isMarkCodePoint(c)
    }

  private fun isVirama(c: Int) =
    c == 0x094D || c == 0x09CD || c == 0x0ACD || c == 0x0B4D || c == 0x0C4D || c == 0x0D4D

  private fun isIndicConsonant(c: Int): Boolean =
    when (c) {
      in 0x0915..0x0939, in 0x0958..0x095F, in 0x0978..0x097F,
      in 0x0995..0x09A8, in 0x09AA..0x09B0, 0x09B2, in 0x09B6..0x09B9, 0x09DC, 0x09DD, 0x09DF,
      0x09F0, 0x09F1,
      in 0x0A95..0x0AA8, in 0x0AAA..0x0AB0, 0x0AB2, 0x0AB3, in 0x0AB5..0x0AB9, 0x0AF9,
      in 0x0B15..0x0B28, in 0x0B2A..0x0B30, 0x0B32, 0x0B33, in 0x0B35..0x0B39, 0x0B5C, 0x0B5D,
      0x0B5F, 0x0B71,
      in 0x0C15..0x0C28, in 0x0C2A..0x0C39, in 0x0C58..0x0C5A,
      in 0x0D15..0x0D3A -> true
      else -> false
    }

  private fun joinsHangul(previous: Int, c: Int): Boolean {
    val syllable = previous - 0xAC00
    val isSyllable = syllable in 0..11171
    val open = isSyllable && syllable % 28 == 0
    return when {
      previous in 0x1100..0x115F -> c in 0x1100..0x11A7 || c - 0xAC00 in 0..11171
      open || previous in 0x1160..0x11A7 -> c in 0x1160..0x11FF
      isSyllable || previous in 0x11A8..0x11FF -> c in 0x11A8..0x11FF
      else -> false
    }
  }
}
