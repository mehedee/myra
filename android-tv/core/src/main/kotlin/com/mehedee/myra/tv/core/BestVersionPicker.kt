package com.mehedee.myra.tv.core

/** Release ranking (the part of Swift `BestVersionPicker` that the series outline needs). */
object BestVersionPicker {
  fun height(version: Version): Int =
    Version.qualityTokens(version.media.entry.name).maxOfOrNull {
      when (it) {
        "2160p", "4K" -> 2160
        "1080p" -> 1080
        "720p" -> 720
        "480p" -> 480
        else -> 0
      }
    } ?: 0

  /** Highest resolution first, then the smallest known size; ties keep their order. */
  fun ranked(versions: List<Version>): List<Version> =
    versions.sortedWith(
      compareByDescending<Version> { height(it) }
        .thenBy { it.media.entry.size?.takeIf { size -> size > 0 } ?: Long.MAX_VALUE }
    )
}
