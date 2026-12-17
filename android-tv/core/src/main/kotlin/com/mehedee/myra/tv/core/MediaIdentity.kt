package com.mehedee.myra.tv.core

/** What a file name says about its title. */
data class MediaIdentity(
  val title: String,
  val year: String? = null,
  val season: String? = null,
  val episode: String? = null,
  val imdbId: String? = null,
) {
  val cacheKey: String
    get() = listOf(title.lowercase(), year.orEmpty(), season.orEmpty(), episode.orEmpty(), imdbId.orEmpty())
      .joinToString("|")

  companion object {
    private val D = Icu.DIGIT
    private val episodeExpression =
      Icu.regex("${Icu.START}S($D{1,2})E($D{1,3})${Icu.END}", ignoreCase = true)
    private val yearExpression = Icu.regex("${Icu.START}(?:19|20)$D{2}${Icu.END}")
    private val releaseExpression =
      Icu.regex(
        "${Icu.START}(?:2160p|1080p|720p|480p|4k|bluray|blu-ray|webrip|web-dl|hdtv|dvdrip|x264|x265|h264|h265)${Icu.END}",
        ignoreCase = true,
      )

    fun parse(filename: String): MediaIdentity {
      var name = deletingPathExtension(filename).replace('.', ' ').replace('_', ' ')
      var season: String? = null
      var episode: String? = null
      var year: String? = null
      episodeExpression.find(name)?.let {
        season = asciiInt(it.groupValues[1])?.toString()
        episode = asciiInt(it.groupValues[2])?.toString()
        name = name.substring(0, it.range.first)
      }
      yearExpression.find(name)?.let {
        if (name.substring(0, it.range.first).trimSpacesAndPunctuation().isNotEmpty()) {
          year = it.value
          name = name.substring(0, it.range.first)
        }
      }
      releaseExpression.find(name)?.let { name = name.substring(0, it.range.first) }
      var title = name.trimSpacesAndPunctuation()
      if (title.isEmpty()) title = deletingPathExtension(filename)
      return MediaIdentity(title, year, season, episode)
    }
  }
}
