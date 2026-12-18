package com.mehedee.myra.tv.player

internal enum class SkipKind { INTRO, CREDITS }

/** A button on screen: jump to [targetMs]. */
internal data class SkipOffer(val kind: SkipKind, val targetMs: Long) {
  /** Changes when the offer is a different one, so the 8 s timer starts again. */
  val key: String get() = "${kind.name}:$targetMs"
}

/**
 * Skip Intro and Skip Credits, from the markers a request already has: [PlaybackRequest.introRange],
 * [PlaybackRequest.creditsStartMs] and [PlaybackRequest.chapterMarks]. No new marker source.
 */
internal object Skip {
  /** A skip button hides itself after this long. Showing the controls brings it back. */
  const val HIDE_AFTER_MS = 8_000L

  /** The scene after the credits must start at least this long after the credits do. */
  const val MIN_CREDITS_MS = 10_000L

  /** The scene must leave at least this much film, or "skip" would end the film. */
  const val MIN_SCENE_MS = 3_000L

  /**
   * Where a marked scene after the credits starts: the first chapter mark that is at least
   * [MIN_CREDITS_MS] after the credits start and [MIN_SCENE_MS] before the end. Null when there is none,
   * and then no Skip Credits button shows.
   */
  fun sceneAfterCredits(creditsStartMs: Long?, chapterMarks: List<Long>, durationMs: Long): Long? {
    val credits = creditsStartMs?.takeIf { it > 0 } ?: return null
    return chapterMarks.sorted().firstOrNull { mark ->
      mark >= credits + MIN_CREDITS_MS && (durationMs <= 0 || mark <= durationMs - MIN_SCENE_MS)
    }
  }

  /**
   * True from the credits to a marked scene after them. The Up Next card waits then: Skip Credits
   * owns OK until the scene starts, and the card may show from the scene on.
   */
  fun holdsUpNext(positionMs: Long, durationMs: Long, creditsStartMs: Long?, chapterMarks: List<Long>): Boolean {
    val credits = creditsStartMs?.takeIf { it > 0 } ?: return false
    val scene = sceneAfterCredits(credits, chapterMarks, durationMs) ?: return false
    return positionMs >= credits && positionMs < scene
  }

  /**
   * The offer at [positionMs], or null. Skip Intro runs from the start of the intro to its end. Skip
   * Credits runs from the credits to the scene after them; the Up Next card does not show in that
   * range (see [holdsUpNext]), so the two offers never compete for OK.
   */
  fun offer(
    positionMs: Long,
    durationMs: Long,
    introRange: LongRange?,
    creditsStartMs: Long?,
    chapterMarks: List<Long>,
  ): SkipOffer? {
    if (introRange != null && positionMs >= introRange.first && positionMs < introRange.last) {
      return SkipOffer(SkipKind.INTRO, introRange.last)
    }
    val credits = creditsStartMs?.takeIf { it > 0 } ?: return null
    val scene = sceneAfterCredits(credits, chapterMarks, durationMs) ?: return null
    return if (positionMs >= credits && positionMs < scene) SkipOffer(SkipKind.CREDITS, scene) else null
  }
}
