package com.mehedee.myra.tv.player.tracks

/**
 * The languages to play with. [audio] null means the file's own (original) audio; [subtitles] null
 * means no subtitles. The defaults are English audio and English subtitles.
 */
data class PreferredLanguages(
  val audio: String? = Languages.ENGLISH,
  val subtitles: String? = Languages.ENGLISH,
) {
  companion object {
    /** The languages that Settings offers. A null entry is "Original" for audio and "Off" for subtitles. */
    val CHOICES: List<String> = listOf("en", "hi", "bn", "ta", "te", "ml", "kn", "ko", "ja", "es", "fr", "de", "ar", "zh")
  }
}

/** A track the user picked, kept so that a later file with another track order gets the same choice. */
data class RememberedTrack(
  val kind: TrackKind,
  /** Subtitles only: the user switched them off. The other fields are empty then. */
  val off: Boolean = false,
  val language: String? = null,
  val label: String? = null,
  val codec: String? = null,
  val channels: Int? = null,
  val forced: Boolean = false,
) {
  companion object {
    fun subtitlesOff() = RememberedTrack(TrackKind.SUBTITLE, off = true)

    fun of(track: PlayerTrack) = RememberedTrack(
      kind = track.kind,
      language = track.language,
      label = track.label,
      codec = track.codec,
      channels = track.channels,
      forced = track.forced,
    )
  }
}

/** What is remembered for one title; for a series, for all of its episodes. */
data class RememberedChoices(val audio: RememberedTrack? = null, val subtitle: RememberedTrack? = null) {
  fun with(choice: RememberedTrack): RememberedChoices =
    if (choice.kind == TrackKind.AUDIO) copy(audio = choice) else copy(subtitle = choice)
}

/** What to switch to once a file's tracks are known. A null id leaves the player's own pick. */
data class TrackDecision(
  val audioId: String? = null,
  val subtitleId: String? = null,
  /** True when subtitles must be off, not left to the player. */
  val subtitlesOff: Boolean = false,
)

object TrackPolicy {
  /**
   * Remembered choices win. Without a match: audio in the preferred language (else the language the
   * title was made in, else the file's own); subtitles in the preferred language, off when the file has
   * none. A forced track counts only when no other track has that language.
   */
  fun decide(
    tracks: List<TrackFacts>,
    languages: PreferredLanguages,
    remembered: RememberedChoices = RememberedChoices(),
    originalLanguage: String? = null,
  ): TrackDecision {
    val audio = tracks.filter { it.kind == TrackKind.AUDIO }
    val text = tracks.filter { it.kind == TrackKind.SUBTITLE }
    return TrackDecision(audioId = audioId(audio, languages, remembered.audio, originalLanguage))
      .withSubtitles(text, languages, remembered.subtitle)
  }

  private fun audioId(
    audio: List<TrackFacts>,
    languages: PreferredLanguages,
    remembered: RememberedTrack?,
    originalLanguage: String?,
  ): String? {
    remembered?.let { TrackMatcher.match(it, audio)?.let { match -> return match.id } }
    val wanted = languages.audio ?: Languages.normalise(originalLanguage) ?: return null
    return bestOf(audio.filter { TrackMatcher.speaks(it, wanted) }, TrackKind.AUDIO)?.id
  }

  private fun TrackDecision.withSubtitles(
    text: List<TrackFacts>,
    languages: PreferredLanguages,
    remembered: RememberedTrack?,
  ): TrackDecision {
    if (remembered != null) {
      if (remembered.off) return copy(subtitlesOff = true)
      TrackMatcher.match(remembered, text)?.let { return copy(subtitleId = it.id) }
    }
    val wanted = languages.subtitles ?: return copy(subtitlesOff = true)
    val matching = text.filter { TrackMatcher.speaks(it, wanted) }
    val pick = bestOf(matching.filter { !it.forced }.ifEmpty { matching }, TrackKind.SUBTITLE)
    return if (pick == null) copy(subtitlesOff = true) else copy(subtitleId = pick.id)
  }

  /** Not a commentary, then the file's default, then for audio the most channels. */
  internal fun bestOf(candidates: List<TrackFacts>, kind: TrackKind): TrackFacts? =
    candidates.withIndex().sortedWith(
      compareBy<IndexedValue<TrackFacts>>(
        { it.value.commentary },
        { !it.value.default },
        { if (kind == TrackKind.AUDIO) -(it.value.channelCount ?: 0) else 0 },
        { it.index },
      ),
    ).firstOrNull()?.value
}

object TrackMatcher {
  /** Whether [track] is in [language]: by its tag, or by its title when the tag is undetermined. */
  fun speaks(track: TrackFacts, language: String): Boolean {
    val target = Languages.normalise(language) ?: return false
    // The resolved language: the tag, else the language that the title names in full.
    val own = Languages.normalise(track.language) ?: Languages.fromLabel(track.label)
    return if (own != null) own == target else Languages.labelNames(track.label, target)
  }

  /**
   * The track of [candidates] that best matches [remembered], or null when none has its language.
   * Track numbers differ between files, so it compares language, then title, codec, forced flag and
   * channel count.
   */
  fun match(remembered: RememberedTrack, candidates: List<TrackFacts>): TrackFacts? {
    val language = Languages.normalise(remembered.language)
    val sameLanguage = candidates.filter { candidate ->
      if (language != null) speaks(candidate, language)
      else (Languages.normalise(candidate.language) ?: Languages.fromLabel(candidate.label)) == null
    }
    if (sameLanguage.isEmpty()) return null
    fun score(track: TrackFacts): Int {
      var score = 0
      if (same(remembered.label, track.label)) score += 8
      if (remembered.codec != null && remembered.codec == TrackModel.codecName(track.mimeType, track.kind)) score += 4
      if (remembered.forced == track.forced) score += 2
      if (remembered.channels != null && remembered.channels == track.channelCount) score += 1
      return score
    }
    return sameLanguage.withIndex().maxWithOrNull(
      compareBy<IndexedValue<TrackFacts>>({ score(it.value) }, { -it.index }),
    )?.value
  }

  private fun same(a: String?, b: String?): Boolean =
    !a.isNullOrBlank() && !b.isNullOrBlank() && a.trim().equals(b.trim(), ignoreCase = true)
}

/** Keeps the choices of the running session, which also apply to its next episodes, and saves each one. */
class TrackChoices(
  initial: RememberedChoices = RememberedChoices(),
  private val save: (RememberedTrack) -> Unit = {},
) {
  var current: RememberedChoices = initial
    private set

  fun remember(choice: RememberedTrack) {
    current = current.with(choice)
    save(choice)
  }
}
