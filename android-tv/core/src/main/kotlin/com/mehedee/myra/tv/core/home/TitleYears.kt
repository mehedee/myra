package com.mehedee.myra.tv.core.home

import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.core.Title
import java.time.Year

/**
 * Release years for display, filters and TMDB lookups. The title ID keeps the Swift file-name rule
 * ("Blade Runner 2049 (2017)" is `movie|blade runner|2049`), so this never changes an ID: it only
 * decides which year a person sees and which year TMDB is asked for.
 */
object TitleYears {
  private val bracketed = Regex("""[(\[]\s*((?:19|20)\d{2})\s*[)\]]""")
  private val plain = Regex("""(?<![\p{L}\p{N}])((?:19|20)\d{2})(?![\p{L}\p{N}])""")
  private val trailingBracketed = Regex("""\s*[(\[]\s*(?:19|20)\d{2}\s*[)\]]\s*$""")
  private val releaseTokens = Regex("""(?i)(?<![\p{L}\p{N}])(?:2160p|1080p|720p|480p|4k|bluray|blu-ray|webrip|web-dl|hdtv|dvdrip|x264|x265)""")

  /** The latest year a release can have: next year, for films announced early. */
  fun latest(now: Int = Year.now().value): Int = now + 1

  /** [year] when it is a four-digit year no later than [latest]. */
  fun valid(year: String?, now: Int = Year.now().value): String? =
    year?.takeIf { it.length == 4 && (it.toIntOrNull() ?: 0).let { value -> value in 1880..latest(now) } }

  private fun stem(fileName: String): String {
    val dot = fileName.lastIndexOf('.')
    val base = if (dot > 0 && fileName.length - dot <= 5) fileName.substring(0, dot) else fileName
    return base.replace('_', ' ')
  }

  /** The last year in brackets in [text]: "Blade Runner 2049 (2017) 1080p" gives 2017. */
  fun bracketedYear(text: String, now: Int = Year.now().value): String? =
    bracketed.findAll(text).mapNotNull { valid(it.groupValues[1], now) }.lastOrNull()

  /**
   * The last plain year in [text] before the release tokens, so "Blade Runner 2049 2017 1080p"
   * gives 2017. A lone number is a year only when [lone] is true: "Blade Runner 2049" has none.
   */
  fun plainYear(text: String, lone: Boolean, now: Int = Year.now().value): String? {
    val cut = releaseTokens.find(text)?.range?.first ?: text.length
    val all = plain.findAll(text.substring(0, cut)).map { it.groupValues[1] }.toList()
    if (all.isEmpty() || (all.size == 1 && !lone)) return null
    return all.mapNotNull { valid(it, now) }.lastOrNull()
  }

  /**
   * The year to show for [title]: a bracketed year in a file name, a year folder, the title's
   * own year, then a plain year left in the file names. TMDB's release date is not used here;
   * [TitleFacetDerivation.traits] puts it ahead of this one.
   */
  fun fromNames(title: Title, folderYear: String?, now: Int = Year.now().value): String? {
    val names = title.versions.map { stem(it.media.entry.name) }
    if (title.kind == Kind.MOVIE) {
      for (name in names) bracketedYear(name, now)?.let { return it }
    }
    valid(folderYear, now)?.let { if (title.kind == Kind.MOVIE) return it }
    valid(title.year, now)?.let { return it }
    if (title.kind == Kind.MOVIE) for (name in names) plainYear(name, lone = false, now = now)?.let { return it }
    return valid(folderYear, now)
  }

  /**
   * The name and year to send to TMDB. A year after [latest] is part of the title ("Blade Runner
   * 2049"), so it goes back into the name, and the year comes from the file names instead.
   */
  fun lookup(title: Title, now: Int = Year.now().value): Pair<String, String?> {
    var name = title.name
    val own = title.year
    if (own != null && valid(own, now) == null) name = "$name $own"
    // "1917 (2019)" is the whole name when the file name starts with a number.
    val inName = bracketed.find(name)?.groupValues?.get(1)?.let { valid(it, now) }
    if (inName != null) name = name.replace(trailingBracketed, "").trim().ifEmpty { name }
    val year = valid(own, now) ?: inName ?: fromNames(title, null, now)
    return name to year
  }
}
