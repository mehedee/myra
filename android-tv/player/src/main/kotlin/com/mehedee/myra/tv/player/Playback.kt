package com.mehedee.myra.tv.player

import com.mehedee.myra.tv.player.subtitles.SubtitleStyle
import com.mehedee.myra.tv.player.tracks.PreferredLanguages

/** One playable item. The app maps its catalogue types to this. */
data class PlaybackRequest(
  val url: String,
  val title: String,
  /** Second line, for example "S2 · E5 · The Bear". */
  val subtitle: String? = null,
  val startPositionMs: Long = 0,
  /** Used until the player knows the real duration, and when VLC reports none. */
  val durationHintMs: Long? = null,
  /** Sent by the Myra player only. The VLC intent cannot carry headers. */
  val httpHeaders: Map<String, String> = emptyMap(),
  /** The Myra player loads all of them. VLC receives the first one. */
  val externalSubtitleUrls: List<String> = emptyList(),
  val introRange: LongRange? = null,
  val chapterMarks: List<Long> = emptyList(),
  val nextUp: NextUp? = null,
  /** Where the end credits start. The Up Next card shows from here when it is set. */
  val creditsStartMs: Long? = null,
  /** The releases of this item, including this one. The player offers a choice when there are two or more. */
  val versions: List<VersionOption> = emptyList(),
  /** The language the title was made in (TMDB, "hi"), for "original audio". Null when unknown. */
  val originalLanguage: String? = null,
  /**
   * The language of the subtitles to give VLC, whose intent has no language extra: of
   * [externalSubtitleUrls] only the one in this language is passed. Null passes none.
   */
  val preferredSubtitleLanguage: String? = null,
)

/** One release of an item, for example label "2160p · HDR · 14.2 GB". */
data class VersionOption(val id: String, val label: String, val url: String)

data class NextUp(val title: String, val request: PlaybackRequest)

data class PlaybackResult(
  /** The [PlaybackRequest.url] that this result belongs to. */
  val url: String,
  val positionMs: Long,
  /** 0 when unknown. */
  val durationMs: Long,
  val completed: Boolean,
  /** True when playback went on to [PlaybackRequest.nextUp]. It does not imply [completed]. */
  val playedNext: Boolean = false,
  /**
   * False when [positionMs] may not come from real playback: a seek that was ignored, a VLC
   * failure or an empty VLC result. Such a result never lowers saved progress.
   */
  val advanced: Boolean = true,
)

enum class PlayerEngine { MYRA, VLC }

data class PlayerPreferences(
  val defaultEngine: PlayerEngine = PlayerEngine.MYRA,
  val autoSwitchToVlc: Boolean = true,
  /** The starting style. [com.mehedee.myra.tv.player.viewing.ViewingSession.subtitleStyle] follows changes. */
  val subtitleStyle: SubtitleStyle = SubtitleStyle.DEFAULT,
  /** English audio and English subtitles unless the file has none. */
  val languages: PreferredLanguages = PreferredLanguages(),
  /** False: the Up Next card waits for OK in place of counting down. */
  val autoplayNext: Boolean = true,
  /** Skips a marked intro, and credits with a scene after them, without a key press. */
  val autoSkip: Boolean = false,
  /** The speed a title starts with. */
  val speed: Float = 1f,
)

/** How the picture fills the screen. */
enum class PictureMode(val label: String, val detail: String, internal val ratio: Float? = null) {
  FIT("Fit", "The whole picture"),
  FILL("Fill", "No black bars; the edges are cut"),
  STRETCH("Stretch", "No black bars; the shape changes"),
  WIDE("16:9", "For a picture that looks too narrow", 16f / 9),
  CLASSIC("4:3", "For a picture that looks too wide", 4f / 3),
}

/** The intro and credits that the viewer set in the player; null clears one. */
data class MarkerEdit(
  val url: String,
  val introRange: LongRange?,
  val creditsStartMs: Long?,
  val durationMs: Long,
  /** For every episode of the series, not only this one. */
  val wholeSeries: Boolean,
)

/** The external player. Its result goes to whoever launched it, not to [PlayerScreen]. */
interface ExternalPlayer {
  val isInstalled: Boolean

  /** Returns false when the player is missing or refuses the file; no result follows then. */
  fun launch(request: PlaybackRequest): Boolean
}

/** Lets the caller read the running player's position before it replaces the screen. */
class PlayerProgress {
  internal var source: (() -> PlaybackResult?)? = null

  /** Null when no player is running. Call on the main thread. */
  fun latest(): PlaybackResult? = source?.invoke()
}
