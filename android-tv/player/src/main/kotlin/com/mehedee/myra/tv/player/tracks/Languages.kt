package com.mehedee.myra.tv.player.tracks

import java.util.Locale

/** Language codes and names for tracks. Pure, so the rules run in JVM tests. */
object Languages {
  const val ENGLISH = "en"

  private val iso3to2: Map<String, String> by lazy {
    val map = HashMap<String, String>()
    for (code in Locale.getISOLanguages()) {
      runCatching { Locale(code).isO3Language }.getOrNull()?.let { map[it] = code }
    }
    // Bibliographic codes that MKV files still use.
    map.putAll(
      mapOf(
        "fre" to "fr", "ger" to "de", "chi" to "zh", "dut" to "nl", "gre" to "el", "cze" to "cs",
        "slo" to "sk", "rum" to "ro", "per" to "fa", "may" to "ms", "ice" to "is", "mac" to "mk",
        "bur" to "my", "wel" to "cy", "baq" to "eu", "alb" to "sq", "arm" to "hy", "geo" to "ka",
        "tib" to "bo",
      ),
    )
    map
  }

  /**
   * The two letter code of [tag] ("eng", "en-US", "en_GB" all give "en"), or null when the tag is
   * empty or undetermined ("und", "zxx", "mis", "mul").
   */
  fun normalise(tag: String?): String? {
    val base = tag?.trim()?.lowercase(Locale.ROOT)?.split('-', '_')?.firstOrNull().orEmpty()
    if (base.isEmpty() || base in UNDETERMINED) return null
    return when (base.length) {
      2 -> base
      3 -> iso3to2[base] ?: base
      else -> null
    }
  }

  private val UNDETERMINED = setOf("und", "zxx", "mis", "mul", "qaa", "undefined", "unknown")

  /** "English", in the language of the interface unless [locale] is given. */
  fun displayName(tag: String?, locale: Locale = Locale.getDefault()): String? {
    val code = normalise(tag) ?: return null
    val name = Locale.forLanguageTag(code).getDisplayLanguage(locale)
    if (name.isBlank() || name.equals(code, ignoreCase = true)) return code.uppercase(Locale.ROOT)
    return name.replaceFirstChar { it.titlecase(locale) }
  }

  private val MODIFIERS = setOf(
    "forced", "sdh", "cc", "hi", "hearing", "impaired", "default", "full", "signs", "songs", "sub", "subs",
    "subtitle", "subtitles", "srt", "ass", "ssa", "vtt", "idx", "sup", "pgs", "ttml", "dfxp", "dub", "dubbed",
    "audio", "ac", "dd", "dts", "aac", "flac", "atmos", "hd", "stereo", "mono", "ch",
  )

  private fun words(label: String): List<String> =
    label.lowercase(Locale.ROOT).split(Regex("[^a-z]+")).filter { it.isNotEmpty() }

  /**
   * Whether [label] names [code]. An undetermined track is often titled "English", "English [SDH]"
   * or "Movie.2021.eng.srt". The full language name counts anywhere; a code ("en", "eng") counts only
   * as the first or last word, so "A Man en Route" is not English.
   */
  fun labelNames(label: String?, code: String): Boolean {
    if (label.isNullOrBlank()) return false
    val target = normalise(code) ?: return false
    val name = Locale.forLanguageTag(target).getDisplayLanguage(Locale.ENGLISH).lowercase(Locale.ROOT)
    val iso3 = runCatching { Locale(target).isO3Language }.getOrNull().orEmpty()
    val words = words(label)
    val names = buildSet {
      add(name)
      if (target == "bn") add("bangla")
    }
    if (words.any { it in names }) return true
    val core = words.filter { it !in MODIFIERS || it == target }
    val codes = setOfNotNull(target, iso3.takeIf { it.isNotEmpty() })
    val first = core.firstOrNull()
    val last = core.lastOrNull()
    return (first != null && first in codes) || (last != null && last in codes)
  }

  /**
   * The language that a track title names by its full English name ("English", "English [SDH]",
   * "Hindi 5.1"), or null when it names none or two different ones. Codes are not read: "en" in a
   * title may be a word.
   */
  fun fromLabel(label: String?): String? {
    if (label.isNullOrBlank()) return null
    val found = words(label).mapNotNull { displayNames[it] }.distinct()
    return found.singleOrNull()
  }

  /** The language code that a sidecar file name ends with ("Movie.en.srt", "English.srt"), or null. */
  fun fromFileName(name: String): String? {
    val all = words(name)
    var index = all.lastIndex
    while (index >= 0 && all[index] in MODIFIERS && all[index] != "hi") index--
    if (index < 0) return null
    if (all[index] == "hi") {
      // "English.HI" is hearing impaired; a bare ".hi" is Hindi.
      val before = all.subList(0, index).lastOrNull { it !in MODIFIERS }
      return before?.let(::byWord) ?: "hi"
    }
    return byWord(all[index])
  }

  private fun byWord(word: String): String? =
    SHORT_CODES[word] ?: if (word.length >= 4) displayNames[word] else null

  private val displayNames: Map<String, String> by lazy {
    val map = HashMap<String, String>()
    for (code in Locale.getISOLanguages()) {
      val name = Locale(code).getDisplayLanguage(Locale.ENGLISH).lowercase(Locale.ROOT)
      if (name.length >= 4) map.putIfAbsent(name, code)
    }
    map["bangla"] = "bn"
    map
  }

  private val SHORT_CODES = mapOf(
    "en" to "en", "eng" to "en", "hi" to "hi", "hin" to "hi", "bn" to "bn", "ben" to "bn", "ta" to "ta",
    "tam" to "ta", "te" to "te", "tel" to "te", "ml" to "ml", "mal" to "ml", "kn" to "kn", "kan" to "kn",
    "ko" to "ko", "kor" to "ko", "ja" to "ja", "jpn" to "ja", "es" to "es", "spa" to "es", "fr" to "fr",
    "fra" to "fr", "fre" to "fr", "de" to "de", "deu" to "de", "ger" to "de", "ar" to "ar", "ara" to "ar",
    "zh" to "zh", "zho" to "zh", "chi" to "zh", "ru" to "ru", "rus" to "ru", "pt" to "pt", "por" to "pt",
    "it" to "it", "ita" to "it", "tr" to "tr", "tur" to "tr", "id" to "id", "ind" to "id", "th" to "th",
    "tha" to "th",
  )
}
