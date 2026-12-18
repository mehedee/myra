package com.mehedee.myra.tv.player.tracks

import java.util.Locale

enum class TrackKind { AUDIO, SUBTITLE }

/**
 * What the player knows about one track, with no Media3 types. [id] is stable while one file plays
 * and means nothing in another file.
 */
data class TrackFacts(
  val id: String,
  val kind: TrackKind,
  /** The tag in the file ("eng", "en-US", "und") or null. */
  val language: String?,
  /** The track's title in the file, for example "English [SDH]". */
  val label: String?,
  val mimeType: String?,
  val channelCount: Int? = null,
  val forced: Boolean = false,
  val default: Boolean = false,
  val commentary: Boolean = false,
  val selected: Boolean = false,
  /** A subtitle file next to the film, not a track inside it. */
  val external: Boolean = false,
)

/** One row of the track list, ready to show. */
data class PlayerTrack(
  val id: String,
  val kind: TrackKind,
  /** The normalised two letter code, or null when the file does not say. */
  val language: String?,
  /** "English", or "Unknown" when the file does not say. */
  val languageName: String,
  /** The title stored in the file, when it adds to [languageName]. */
  val label: String?,
  /** "Dolby Digital", "DTS-HD", "SRT", "PGS"; null when unknown. */
  val codec: String?,
  val channels: Int?,
  /** "Mono", "Stereo", "5.1", "7.1"; null for subtitles. */
  val channelLayout: String?,
  val forced: Boolean,
  val default: Boolean,
  val selected: Boolean,
  /** A subtitle file next to the film, not a track inside it. */
  val external: Boolean = false,
) {
  /** "English · Dolby Digital · 5.1": the row text. The file's own title comes first when it differs. */
  val summary: String
    get() = listOfNotNull(
      label?.takeIf { !it.equals(languageName, ignoreCase = true) },
      languageName.takeIf { language != null || label == null },
      codec,
      channelLayout,
      "Forced".takeIf { forced },
    ).joinToString(" · ")
}

/**
 * Every track that the player can play, for the quick menu. [subtitlesOff] is true when no
 * subtitle track is shown; no row of [subtitles] is [PlayerTrack.selected] then.
 */
data class TrackList(
  val audio: List<PlayerTrack> = emptyList(),
  val subtitles: List<PlayerTrack> = emptyList(),
  val subtitlesOff: Boolean = true,
) {
  companion object {
    val EMPTY = TrackList()
  }
}

object TrackModel {
  /** [subtitlesEnabled] is false when the text type is switched off in the player. */
  fun build(facts: List<TrackFacts>, subtitlesEnabled: Boolean, locale: Locale = Locale.getDefault()): TrackList {
    fun row(fact: TrackFacts, selected: Boolean): PlayerTrack {
      // An untagged track titled "English" is English: the row stores that language, not null.
      val language = Languages.normalise(fact.language) ?: Languages.fromLabel(fact.label)
      return PlayerTrack(
        id = fact.id,
        kind = fact.kind,
        language = language,
        languageName = Languages.displayName(language, locale) ?: "Unknown",
        label = fact.label?.trim()?.takeIf { it.isNotEmpty() },
        codec = codecName(fact.mimeType, fact.kind),
        channels = fact.channelCount?.takeIf { it > 0 },
        channelLayout = if (fact.kind == TrackKind.AUDIO) channelLayout(fact.channelCount) else null,
        forced = fact.forced,
        default = fact.default,
        selected = selected,
        external = fact.external,
      )
    }
    val audio = facts.filter { it.kind == TrackKind.AUDIO }.map { row(it, it.selected) }
    val subtitles = facts.filter { it.kind == TrackKind.SUBTITLE }
      .map { row(it, it.selected && subtitlesEnabled) }
    return TrackList(audio, subtitles, subtitlesOff = subtitles.none { it.selected })
  }

  fun channelLayout(count: Int?): String? = when {
    count == null || count <= 0 -> null
    count == 1 -> "Mono"
    count == 2 -> "Stereo"
    count == 6 -> "5.1"
    count == 8 -> "7.1"
    else -> "$count ch"
  }

  /** A short name for a MIME type, null when it is unknown. */
  fun codecName(mimeType: String?, kind: TrackKind): String? {
    val mime = mimeType?.lowercase(Locale.ROOT) ?: return null
    // What Media3 turns text tracks into; the format of the file is lost.
    if ("media3-cues" in mime) return null
    return when (kind) {
      TrackKind.AUDIO -> when {
        "eac3-joc" in mime -> "Dolby Atmos"
        "eac3" in mime -> "Dolby Digital Plus"
        "ac3" in mime -> "Dolby Digital"
        "true-hd" in mime -> "Dolby TrueHD"
        "dts.uhd" in mime -> "DTS:X"
        "dts.hd;profile=lbr" in mime -> "DTS Express"
        "dts.hd" in mime -> "DTS-HD"
        "dts" in mime -> "DTS"
        "mp4a" in mime || "aac" in mime -> "AAC"
        "opus" in mime -> "Opus"
        "vorbis" in mime -> "Vorbis"
        "flac" in mime -> "FLAC"
        "mpeg" in mime || "mp3" in mime -> "MP3"
        "raw" in mime || "pcm" in mime -> "PCM"
        else -> mime.substringAfter('/').removePrefix("x-").uppercase(Locale.ROOT)
      }
      TrackKind.SUBTITLE -> when {
        "subrip" in mime -> "SRT"
        "ssa" in mime -> "ASS"
        "vtt" in mime -> "WebVTT"
        "pgs" in mime -> "PGS"
        "dvbsubs" in mime -> "DVB"
        "vobsub" in mime -> "VobSub"
        "ttml" in mime -> "TTML"
        "tx3g" in mime || "3gpp-tt" in mime -> "TX3G"
        "cea-608" in mime || "cea-708" in mime -> "CC"
        else -> mime.substringAfter('/').removePrefix("x-").uppercase(Locale.ROOT)
      }
    }
  }
}
