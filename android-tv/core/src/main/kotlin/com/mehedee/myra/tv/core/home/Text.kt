package com.mehedee.myra.tv.core.home

/** `CharacterSet.alphanumerics`: letters, marks and numbers. */
internal fun isAlphanumeric(codePoint: Int): Boolean =
  when (Character.getType(codePoint).toByte()) {
    Character.UPPERCASE_LETTER, Character.LOWERCASE_LETTER, Character.TITLECASE_LETTER,
    Character.MODIFIER_LETTER, Character.OTHER_LETTER, Character.NON_SPACING_MARK,
    Character.COMBINING_SPACING_MARK, Character.ENCLOSING_MARK, Character.DECIMAL_DIGIT_NUMBER,
    Character.LETTER_NUMBER, Character.OTHER_NUMBER -> true
    else -> false
  }

internal fun isMarkCodePoint(codePoint: Int): Boolean =
  when (Character.getType(codePoint).toByte()) {
    Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK, Character.ENCLOSING_MARK -> true
    else -> false
  }

/** Runs of letters and numbers, lowercased. A mark stays with the letter it sits on. */
internal fun lettersAndNumbers(text: String): List<String> {
  val result = ArrayList<String>()
  val current = StringBuilder()
  var i = 0
  while (i < text.length) {
    val c = text.codePointAt(i)
    i += Character.charCount(c)
    if (isAlphanumeric(c) && (current.isNotEmpty() || !isMarkCodePoint(c))) {
      current.appendCodePoint(c)
    } else if (current.isNotEmpty()) {
      result.add(current.toString().lowercase())
      current.setLength(0)
    }
  }
  if (current.isNotEmpty()) result.add(current.toString().lowercase())
  return result
}
