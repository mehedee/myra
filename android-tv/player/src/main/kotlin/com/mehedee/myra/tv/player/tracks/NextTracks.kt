package com.mehedee.myra.tv.player.tracks

import java.util.Locale

/**
 * The line on the Up Next card that says which tracks the next episode plays with. The next file is not
 * open yet, so the answer follows the rules and the file that is playing: the remembered pick first,
 * else the preferred language when this file has it, else this file's own audio. It never names a
 * language that nothing suggests.
 */
object NextTracks {
  fun line(
    remembered: RememberedChoices,
    languages: PreferredLanguages,
    current: TrackList,
    locale: Locale = Locale.ENGLISH,
  ): String? {
    fun name(code: String?) = Languages.displayName(code, locale)

    val audio = remembered.audio?.language?.let(Languages::normalise)
      ?: languages.audio?.takeIf { wanted -> current.audio.any { Languages.normalise(it.language) == wanted } }
      ?: (current.audio.firstOrNull { it.selected } ?: current.audio.firstOrNull())?.language
    val subtitles = when (val pick = remembered.subtitle) {
      null -> languages.subtitles?.takeIf { wanted -> current.subtitles.any { Languages.normalise(it.language) == wanted } }
      else -> if (pick.off) null else pick.language?.let(Languages::normalise)
    }
    return listOfNotNull(
      name(audio)?.let { "$it audio" },
      name(subtitles)?.let { "$it subtitles" } ?: "No subtitles".takeIf { audio != null || current.subtitles.isNotEmpty() },
    ).joinToString(" · ").ifEmpty { null }
  }
}
