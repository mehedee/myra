package com.mehedee.myra.tv.core.home

import com.mehedee.myra.tv.core.BestVersionPicker
import com.mehedee.myra.tv.core.Title
import com.mehedee.myra.tv.core.Version

/**
 * The audio and subtitle languages of one release, as language codes ("en", "hi").
 *
 * Before a file has played, the only source is its folder and file name, which often names the
 * audio tracks ("[Dual Audio][Hindi 5.1+English 5.1]"). After the first play, the real track list
 * can replace it: part 2 passes a [ReleaseTracks] lookup to [TitleRecordFactory].
 */
data class AudioLanguages(
  /** Audio languages, the original language first. At most one means "nothing to show". */
  val audio: List<String> = emptyList(),
  /** Subtitle languages, when they are known. */
  val subtitles: List<String> = emptyList(),
  /** The name says "Dual Audio" or "Multi Audio" but not which languages. */
  val multiUnnamed: Boolean = false,
) {
  /** True when a card or the title page has something to say about languages. */
  val hasMultipleAudio: Boolean get() = audio.size >= 2 || multiUnnamed

  companion object {
    val NONE = AudioLanguages()
  }
}

/** What a player found in a file's track lists. Stored per release by part 2. */
data class ReleaseTracks(val audio: List<String>, val subtitles: List<String>)

/** Reads languages from release names, and applies the English rule. Pure, so it runs in JVM tests. */
object AudioLanguageParser {
  private val codes = mapOf(
    "english" to "en", "hindi" to "hi", "tamil" to "ta", "telugu" to "te", "malayalam" to "ml",
    "kannada" to "kn", "bengali" to "bn", "bangla" to "bn", "korean" to "ko", "japanese" to "ja",
    "chinese" to "zh", "spanish" to "es", "french" to "fr", "german" to "de", "russian" to "ru",
    "punjabi" to "pa", "marathi" to "mr",
  )

  /** A name that says "ESub" or "English Subs" carries English subtitles. */
  private val englishSubtitleWords = setOf("esub", "esubs", "engsub", "engsubs", "ensub", "ensubs")

  private fun tokens(name: String): List<String> =
    name.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }

  /**
   * The languages that the names of one release announce, in order of appearance. Audio counts only
   * when it is a multi-audio name: "English" alone in "The English Patient.mkv" is a title. Subtitles
   * are read from every name, whatever the audio, and each keeps its own language: "Hindi Subs" is
   * "hi", "ESub" is "en".
   */
  fun fromNames(names: List<String>, original: String? = null): AudioLanguages {
    val multi = names.any { TitleFacetDerivation.isMultiAudio(it) }
    val found = LinkedHashSet<String>()
    val subtitles = LinkedHashSet<String>()
    for (name in names) {
      val words = tokens(name)
      for ((index, word) in words.withIndex()) {
        codes[word]?.let { code ->
          // "English Subs" or "English Subtitles" names subtitles, not an audio track.
          val next = words.getOrNull(index + 1)
          if (next == "subs" || next == "sub" || next == "subtitles" || next == "subtitle") subtitles.add(code)
          else if (multi) found.add(code)
        }
        if (word in englishSubtitleWords) subtitles.add("en")
      }
    }
    val audio = ordered(found.toList(), original)
    if (!multi) return if (subtitles.isEmpty()) AudioLanguages.NONE else AudioLanguages(subtitles = subtitles.toList())
    return AudioLanguages(audio = audio, subtitles = subtitles.toList(), multiUnnamed = audio.size < 2)
  }

  /** The original language first, the others in the order given. */
  fun ordered(audio: List<String>, original: String?): List<String> {
    val first = original?.lowercase()?.takeIf { it in audio } ?: return audio
    return listOf(first) + audio.filter { it != first }
  }

  /** The release that Home shows and plays: the one that resumes, else the best ranked. */
  fun forTitle(title: Title, original: String?, stored: (Version) -> ReleaseTracks? = { null }): AudioLanguages {
    val release = title.resumeVersion ?: BestVersionPicker.ranked(title.versions).firstOrNull() ?: return AudioLanguages.NONE
    return forRelease(release, original, stored)
  }

  fun forRelease(release: Version, original: String?, stored: (Version) -> ReleaseTracks? = { null }): AudioLanguages {
    stored(release)?.let { tracks ->
      return AudioLanguages(ordered(tracks.audio.distinct(), original), tracks.subtitles.distinct())
    }
    val media = release.media
    val names = media.relativePath.split('/').filter { it.isNotEmpty() } + media.entry.name
    return fromNames(names.distinct(), original)
  }

  /**
   * The text of a card badge. Null when there is nothing to show: one language, or none known.
   * Two languages read "English · Hindi"; three or more read "English + 2".
   */
  fun badge(languages: AudioLanguages, label: (String) -> String): String? = when {
    languages.audio.size >= 3 -> "${label(languages.audio[0])} + ${languages.audio.size - 1}"
    languages.audio.size == 2 -> "${label(languages.audio[0])} · ${label(languages.audio[1])}"
    languages.multiUnnamed -> "Dual audio"
    else -> null
  }

  /**
   * What plays on its own, by the owner's rule: "Prefer English audio" is on for every library, and
   * English subtitles are on whenever the release has them. [audio] is null when no track is known.
   */
  fun plays(languages: AudioLanguages, preferEnglishAudio: Boolean = true): PlayPlan {
    val audio = when {
      languages.audio.isEmpty() -> null
      preferEnglishAudio && "en" in languages.audio -> "en"
      else -> languages.audio.first()
    }
    return PlayPlan(audio, "en".takeIf { it in languages.subtitles })
  }

  /** Which audio and subtitle language start with the film. */
  data class PlayPlan(val audio: String?, val subtitles: String?)
}
