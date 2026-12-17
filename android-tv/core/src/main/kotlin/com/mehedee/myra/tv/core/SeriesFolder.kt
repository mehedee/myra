package com.mehedee.myra.tv.core

/** What the folders above a file say about the series it belongs to. */
data class SeriesFolder(
  val name: String,
  val year: String?,
  /** The season folder's number; 0 for a Specials folder, null when the show has no season folders. */
  val season: Int?,
) {
  companion object {
    private val seasonExpression =
      Icu.regex("^${Icu.SPACE}*season[ ._-]*0*(${Icu.DIGIT}{1,3}|all)${Icu.END}", ignoreCase = true)
    private val markerExpression = Icu.regex("\\((?:TV|Web)[^)]*\\)", ignoreCase = true)
    private val yearExpression = Icu.regex("(?:19|20)${Icu.DIGIT}{2}")
    private val releaseExpression =
      Icu.regex(
        "${Icu.START}(?:2160p|1080p|720p|576p|480p|4k|bluray|blu-ray|webrip|web-dl|hdtv|dvdrip|x264|x265)${Icu.END}",
        ignoreCase = true,
      )
    private val genericNames =
      setOf(
        "tv", "tv shows", "tv show", "tv series", "series", "shows", "anime", "media", "video",
        "videos", "downloads", "movies",
      )

    /** Reads the folders above a file URL. Null when they do not describe a series. */
    fun read(url: String): SeriesFolder? {
      val path = MediaUrl.parse(url)?.decodedPath ?: return null
      // Cheap rejection: nearly every movie path ends here.
      if (!path.contains("Season", ignoreCase = true) && !path.contains("(TV") && !path.contains("(Web")) {
        return null
      }
      return read(path.split('/').filter { it.isNotEmpty() }.dropLast(1).takeLast(3))
    }

    /** [folders] are the folder names above the file, outermost first. */
    fun read(folders: List<String>): SeriesFolder? {
      for (offset in folders.indices.reversed()) {
        val season = seasonNumber(folders[offset])
        if (season != null && offset > 0) return show(folders[offset - 1], season)
        if (isSpecials(folders[offset]) && offset > 0 && hasSeriesMarker(folders[offset - 1])) {
          return show(folders[offset - 1], 0)
        }
        if (hasSeriesMarker(folders[offset])) return show(folders[offset], null)
      }
      return null
    }

    /** "Season 20 (Part-2)" is 20. "Season ALL" holds one unnumbered run, so it is 1. */
    fun seasonNumber(folder: String): Int? {
      val match = seasonExpression.find(folder) ?: return null
      return asciiInt(match.groupValues[1]) ?: 1
    }

    private fun isSpecials(folder: String): Boolean {
      val name = folder.lowercase()
      return listOf("special", "ova", "ona", "extras").any { name.startsWith(it) }
    }

    private fun hasSeriesMarker(folder: String) =
      folder.contains('(') && markerExpression.containsMatchIn(folder)

    private fun show(folder: String, season: Int?): SeriesFolder? {
      var name = folder
      var year: String? = null
      val bracket = folder.indexOfFirst { it == '(' || it == '[' }
      if (bracket > 0) {
        year = yearExpression.find(folder.substring(bracket))?.value
        name = folder.substring(0, bracket)
      }
      name = name.replace('_', ' ')
      // "Show.Name.2010.720p" uses dots for spaces; "St. Elsewhere" does not.
      if (!name.contains(' ')) name = name.replace('.', ' ')
      releaseExpression.find(name)?.let { if (it.range.first > 0) name = name.substring(0, it.range.first) }
      name = name.trim { it in " -–—_" }
      if (name.isEmpty() || name.lowercase() in genericNames) return null
      return SeriesFolder(name, year, season)
    }
  }
}

/**
 * Reads an episode number from a file that a series folder already vouches for. Never used on its
 * own: a bare number in a movie's file name means nothing.
 */
object EpisodeNumber {
  data class Found(val season: Int?, val episode: Int)

  private val D = Icu.DIGIT
  private fun expression(pattern: String) = Icu.regex(pattern, ignoreCase = true)
  private val crossed = expression("(?<![0-9])($D{1,2})x($D{2,3})(?![0-9])")
  private val seasoned =
    expression("${Icu.START}S($D{1,2})[ -]*(?:EP?|Episode)?[ -]*($D{1,4})${Icu.END}")
  private val labelled =
    expression("${Icu.START}(?:EP?|Episode)[ -]*($D{1,4})(?:v$D)?${Icu.END}")
  private val dashed = expression("(?:^| )- ?($D{1,4})(?:v$D)?(?= |$)")
  private val leading = expression("^($D{1,4})(?= |$)")
  private val loose = expression("(?<= )($D{2,4})(?:v$D)?(?= |$)")
  private val brackets = expression("\\[[^\\]]*\\]|\\([^)]*\\)")

  fun read(fileName: String): Found? {
    var name = deletingPathExtension(fileName)
      .replace('_', ' ').replace('.', ' ').replace('{', ' ').replace('}', ' ')
    numbers(crossed, name)?.let { return Found(it[0], it[1]) }
    numbers(seasoned, name)?.let { return Found(it[0], it[1]) }
    // Release groups, checksums and quality sit in brackets and are full of unrelated numbers.
    name = brackets.replace(name, " ").split(' ').filter { it.isNotEmpty() }.joinToString(" ")
    for (pattern in listOf(labelled, dashed, leading, loose)) {
      val found = numbers(pattern, name)?.firstOrNull()
      if (found != null && found !in 1900..2099) return Found(null, found)
    }
    return null
  }

  private fun numbers(pattern: Regex, text: String): List<Int>? {
    val match = pattern.find(text) ?: return null
    val values = match.groupValues.drop(1).mapNotNull(::asciiInt)
    return values.takeIf { it.size == match.groupValues.size - 1 }
  }
}
