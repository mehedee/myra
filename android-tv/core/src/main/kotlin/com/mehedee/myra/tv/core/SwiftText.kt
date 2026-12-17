package com.mehedee.myra.tv.core

import java.text.Normalizer

/**
 * The Foundation string behaviour the Swift catalogue relies on. Title IDs depend on every
 * function here, so change one only when the Swift rule changes.
 *
 * Android's regex engine is ICU and rejects `UNICODE_CHARACTER_CLASS`, while the JVM defaults
 * `\b`, `\d` and `\s` to other rules. Patterns therefore spell out the ICU meaning.
 */
internal object Icu {
  const val WORD = "[\\p{L}\\p{M}\\p{Nd}\\p{Pc}]"
  /** `\b` before a word character. */
  const val START = "(?<!$WORD)"
  /** `\b` after a word character. */
  const val END = "(?!$WORD)"
  const val DIGIT = "\\p{Nd}"
  const val SPACE = "[\\t\\n\\x0B\\f\\r\\x85\\p{Z}]"

  fun regex(pattern: String, ignoreCase: Boolean = false): Regex {
    var flags = 0
    if (ignoreCase) flags = java.util.regex.Pattern.CASE_INSENSITIVE or java.util.regex.Pattern.UNICODE_CASE
    return java.util.regex.Pattern.compile(pattern, flags).toRegex()
  }
}

/** Swift's `Int(_:)` accepts ASCII digits only. */
internal fun asciiInt(text: String): Int? =
  if (text.isNotEmpty() && text.all { it in '0'..'9' }) text.toIntOrNull() else null

private fun isWhitespaceOrNewline(c: Int) =
  c in 0x09..0x0D || c == 0x85 || Character.isSpaceChar(c)

private fun isPunctuation(c: Int) =
  when (Character.getType(c).toByte()) {
    Character.CONNECTOR_PUNCTUATION, Character.DASH_PUNCTUATION, Character.START_PUNCTUATION,
    Character.END_PUNCTUATION, Character.INITIAL_QUOTE_PUNCTUATION,
    Character.FINAL_QUOTE_PUNCTUATION, Character.OTHER_PUNCTUATION -> true
    else -> false
  }

private fun String.trimCodePoints(drop: (Int) -> Boolean): String {
  var start = 0
  var end = length
  while (start < end) {
    val c = codePointAt(start)
    if (!drop(c)) break
    start += Character.charCount(c)
  }
  while (end > start) {
    val c = codePointBefore(end)
    if (!drop(c)) break
    end -= Character.charCount(c)
  }
  return substring(start, end)
}

/** `trimmingCharacters(in: .whitespacesAndNewlines)`. */
internal fun String.trimSpaces(): String = trimCodePoints(::isWhitespaceOrNewline)

/** `trimmingCharacters(in: .whitespacesAndNewlines.union(.punctuationCharacters))`. */
internal fun String.trimSpacesAndPunctuation(): String =
  trimCodePoints { isWhitespaceOrNewline(it) || isPunctuation(it) }

private fun isMark(c: Int) =
  when (Character.getType(c).toByte()) {
    Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK, Character.ENCLOSING_MARK -> true
    else -> false
  }

/**
 * `folding(options: [.caseInsensitive, .diacriticInsensitive], locale: en_US_POSIX)`.
 * Like CoreFoundation, marks are removed only from Latin, Greek and Cyrillic bases (below U+0510),
 * so Bengali, Hindi and other vowel signs survive. Surviving marks are then reordered as
 * CoreFoundation does, see [reorderMarks].
 */
internal fun foldName(name: String): String {
  val result = StringBuilder(name.length)
  var strippingBase = false
  var i = 0
  while (i < name.length) {
    val c = name.codePointAt(i)
    i += Character.charCount(c)
    if (isMark(c)) {
      if (!strippingBase) result.appendCodePoint(c)
      continue
    }
    var kept = String(Character.toChars(c))
    strippingBase = c < 0x510
    if (c >= 0x80) {
      val parts = Normalizer.normalize(kept, Normalizer.Form.NFD)
      val base = parts.codePointAt(0)
      if (base < 0x510) {
        strippingBase = true
        kept = buildString {
          var j = 0
          while (j < parts.length) {
            val p = parts.codePointAt(j)
            j += Character.charCount(p)
            if (!isMark(p)) appendCodePoint(p)
          }
        }
      }
    }
    // Foundation folds the dotless i to itself, but its uppercase form is a plain "I".
    if (c == 0x131) {
      result.append(kept)
      continue
    }
    // Lower, upper, lower approximates full case folding ("ß" and "ẞ" both become "ss").
    result.append(kept.lowercase().uppercase().lowercase().replace('ς', 'σ').replace("\u0307", ""))
  }
  return reorderMarks(result.toString())
}

/**
 * `CFUniCharPrioritySort`: a stable sort of each run of marks by combining class. Unlike Unicode
 * canonical ordering, class 0 marks (most vowel signs) also move, ahead of marks such as the
 * Bengali nukta: "য়া" (ya, nukta, aa) folds to ya, aa, nukta.
 */
private fun reorderMarks(text: String): String {
  if (text.all { it.code < 0x80 }) return text
  val points = text.codePoints().toArray()
  var changed = false
  for (i in 1 until points.size) {
    var j = i
    while (j > 0 && isMark(points[j]) && isMark(points[j - 1]) && sortsBefore(points[j], points[j - 1])) {
      points[j] = points[j - 1].also { points[j - 1] = points[j] }
      changed = true
      j--
    }
  }
  return if (changed) String(points, 0, points.size) else text
}

private fun sortsBefore(mark: Int, previous: Int): Boolean {
  val a = firstDecomposed(previous)
  val b = firstDecomposed(mark)
  if (!hasCombiningClass(a)) return false
  if (!hasCombiningClass(b)) return true
  // Both classes are above 0, so canonical ordering swaps the pair exactly when a's is higher.
  return Normalizer.normalize(a + b, Normalizer.Form.NFD) == b + a
}

private fun firstDecomposed(mark: Int): String {
  val parts = Normalizer.normalize(String(Character.toChars(mark)), Normalizer.Form.NFD)
  return String(Character.toChars(parts.codePointAt(0)))
}

/** The JDK exposes no combining classes. U+0345 has the highest one, so any other class moves past it. */
private fun hasCombiningClass(mark: String): Boolean =
  mark == "\u0345" || Normalizer.normalize("\u0345$mark", Normalizer.Form.NFD) != "\u0345$mark"

/** Swift `String` ordering: scalar order of the canonical (NFC) forms. */
internal fun swiftCompare(left: String, right: String): Int {
  val a = Normalizer.normalize(left, Normalizer.Form.NFC)
  val b = Normalizer.normalize(right, Normalizer.Form.NFC)
  var i = 0
  while (i < a.length && i < b.length) {
    val x = a.codePointAt(i)
    val y = b.codePointAt(i)
    if (x != y) return x.compareTo(y)
    i += Character.charCount(x)
  }
  return a.length.compareTo(b.length)
}

/** `NSString.deletingPathExtension` for a single file name. */
internal fun deletingPathExtension(name: String): String {
  val dot = name.lastIndexOf('.')
  if (dot <= 0 || dot == name.length - 1 || name[dot - 1] == '/') return name
  val extension = name.substring(dot + 1)
  if (extension.any { it == ' ' || it == '/' }) return name
  return name.substring(0, dot)
}

internal fun pathExtension(name: String): String {
  val stem = deletingPathExtension(name)
  return if (stem.length == name.length) "" else name.substring(stem.length + 1)
}
