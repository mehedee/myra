package com.mehedee.myra.tv.player

import java.util.Locale

/** How well the film plays: sets the colour of the dot and the sentence on the Info panel. */
internal enum class HealthLevel { GOOD, WARNING, BAD, NEUTRAL }

internal enum class HdrKind(val label: String) { HDR10("HDR10"), HLG("HLG"), DOLBY_VISION("Dolby Vision") }

/**
 * What the Info panel can say about the running film. A null value is unknown, and its row or number is
 * left out. [bufferSeconds], [bitrateMbit], [droppedFrames] and [connectionMbit] are the live numbers. The
 * Myra player measures them (see `LiveFacts`); VLC and any value that the stream does not give stay null.
 * No panel shows a made-up number.
 */
internal data class PlaybackFacts(
  val engine: PlayerEngine = PlayerEngine.MYRA,
  val hardwareDecoder: Boolean? = null,
  /** Why VLC plays, for example "Myra player cannot decode DTS-HD". Null when VLC is not the engine. */
  val vlcReason: String? = null,
  val playing: Boolean = true,
  val buffering: Boolean = false,
  val errorMessage: String? = null,
  val videoMime: String? = null,
  val videoWidth: Int = 0,
  val videoHeight: Int = 0,
  val frameRate: Float = 0f,
  val lumaBitDepth: Int = 0,
  val hdr: HdrKind? = null,
  val audioMime: String? = null,
  val audioChannels: Int = 0,
  val audioLanguage: String? = null,
  val audioOutput: String? = null,
  val subtitles: String? = null,
  /** The container of the file, for example "MKV". */
  val container: String? = null,
  /** For example "Living room server · 6.1 GB"; the request does not carry it, so it stays null. */
  val server: String? = null,
  val connection: String? = null,
  val bufferSeconds: Int? = null,
  val bufferTargetSeconds: Int? = null,
  val bitrateMbit: Double? = null,
  val droppedFrames: Int? = null,
  val totalFrames: Int? = null,
  val connectionMbit: Double? = null,
)

internal enum class InfoAction { RECONNECT, VERSION, PLAY_IN_VLC, COPY_DIAGNOSTICS }

internal data class InfoStat(
  val label: String,
  val value: String,
  val caption: String,
  val level: HealthLevel = HealthLevel.GOOD,
  /** 0 to 1 for a small bar under the number; null for none. */
  val fraction: Float? = null,
)

internal data class InfoRow(val label: String, val value: String)

internal data class InfoPanelState(
  val level: HealthLevel,
  val verdict: String,
  val why: String,
  /** Only the live numbers that are known. */
  val stats: List<InfoStat>,
  val rows: List<InfoRow>,
  /** The best fix first. */
  val actions: List<InfoAction>,
)

internal object PlaybackInfoModel {
  /** Yellow below this much buffer, or when drops pass [DROPS_WARNING]. */
  const val LOW_BUFFER_SECONDS = 3
  const val DROPS_WARNING = 0.05

  fun videoCodec(mime: String?): String? = when (mime?.lowercase(Locale.ROOT)) {
    null -> null
    "video/hevc" -> "HEVC"
    "video/avc" -> "H.264"
    "video/av01" -> "AV1"
    "video/x-vnd.on2.vp9", "video/vp9" -> "VP9"
    "video/mpeg2" -> "MPEG-2"
    "video/mp4v-es" -> "MPEG-4"
    "video/dolby-vision" -> "Dolby Vision"
    "video/x-vnd.on2.vp8" -> "VP8"
    else -> mime.substringAfter('/').removePrefix("x-").uppercase(Locale.ROOT)
  }

  fun audioCodec(mime: String?): String? = when (mime?.lowercase(Locale.ROOT)) {
    null -> null
    "audio/eac3", "audio/eac3-joc" -> "E-AC-3"
    "audio/ac3" -> "AC-3"
    "audio/vnd.dts" -> "DTS"
    "audio/vnd.dts.hd" -> "DTS-HD"
    "audio/vnd.dts.uhd" -> "DTS:X"
    "audio/true-hd" -> "TrueHD"
    "audio/mp4a-latm" -> "AAC"
    "audio/mpeg" -> "MP3"
    "audio/opus" -> "Opus"
    "audio/flac" -> "FLAC"
    "audio/vorbis" -> "Vorbis"
    else -> mime.substringAfter('/').removePrefix("x-").uppercase(Locale.ROOT)
  }

  fun channels(count: Int): String? = when {
    count <= 0 -> null
    count == 1 -> "Mono"
    count == 2 -> "Stereo"
    count == 6 -> "5.1"
    count == 8 -> "7.1"
    else -> "$count ch"
  }

  /** "1080p", "2160p"; an odd size reads "1280 × 536". */
  fun resolution(width: Int, height: Int): String? = when {
    height <= 0 -> null
    height >= 2000 || width >= 3800 -> "2160p"
    height >= 1000 || width >= 1900 -> "1080p"
    height >= 700 || width >= 1260 -> "720p"
    height >= 560 -> "576p"
    height >= 400 -> "480p"
    width > 0 -> "$width × $height"
    else -> "${height}p"
  }

  fun frames(rate: Float): String? =
    rate.takeIf { it > 1f }?.let { String.format(Locale.ROOT, "%.3f", it).trimEnd('0').trimEnd('.') + " fps" }

  /** "HEVC 10-bit · 2160p · 23.976 fps". */
  fun video(f: PlaybackFacts): String? {
    val codec = videoCodec(f.videoMime)?.let { c -> if (f.lumaBitDepth > 8) "$c ${f.lumaBitDepth}-bit" else c }
    return listOfNotNull(codec, resolution(f.videoWidth, f.videoHeight), frames(f.frameRate))
      .joinToString(" · ").ifEmpty { null }
  }

  /** "English · E-AC-3 · 5.1". */
  fun audio(f: PlaybackFacts): String? =
    listOfNotNull(f.audioLanguage, audioCodec(f.audioMime), channels(f.audioChannels))
      .joinToString(" · ").ifEmpty { null }

  private fun format(value: Double) = String.format(Locale.ROOT, "%.1f", value)

  fun build(f: PlaybackFacts, versionCount: Int, vlcInstalled: Boolean, canCopyDiagnostics: Boolean): InfoPanelState {
    val buffer = f.bufferSeconds
    val dropRate = if (f.droppedFrames != null && (f.totalFrames ?: 0) > 0) f.droppedFrames.toDouble() / f.totalFrames!! else null
    val slowNetwork = f.bitrateMbit != null && f.connectionMbit != null && f.connectionMbit < f.bitrateMbit
    val lowBuffer = buffer != null && buffer < LOW_BUFFER_SECONDS
    val dropping = dropRate != null && dropRate > DROPS_WARNING

    val level: HealthLevel
    val verdict: String
    val why: String
    when {
      f.errorMessage != null -> { level = HealthLevel.BAD; verdict = "The film has stopped"; why = f.errorMessage }
      lowBuffer && slowNetwork -> {
        level = HealthLevel.WARNING; verdict = "The network is too slow"
        why = "The file needs ${format(f.bitrateMbit!!)} Mbit/s. The server sends ${format(f.connectionMbit!!)}."
      }
      lowBuffer -> { level = HealthLevel.WARNING; verdict = "The buffer is low"; why = "Myra is waiting for more of the film." }
      dropping -> {
        level = HealthLevel.WARNING; verdict = "The TV is dropping frames"
        why = "A smaller version may play more smoothly."
      }
      f.buffering -> { level = HealthLevel.NEUTRAL; verdict = "Loading"; why = "Myra is filling the buffer." }
      !f.playing -> { level = HealthLevel.NEUTRAL; verdict = "Paused"; why = "The film is paused." }
      buffer != null -> { level = HealthLevel.GOOD; verdict = "Playing well"; why = "The buffer is full and the picture is smooth." }
      else -> { level = HealthLevel.GOOD; verdict = "Playing"; why = "Nothing has gone wrong." }
    }

    val stats = buildList {
      if (buffer != null) {
        val target = f.bufferTargetSeconds
        add(
          InfoStat(
            "Buffer", "$buffer s", target?.let { "of $it s" }.orEmpty(),
            if (lowBuffer) HealthLevel.WARNING else HealthLevel.GOOD,
            target?.takeIf { it > 0 }?.let { (buffer.toFloat() / it).coerceIn(0f, 1f) },
          ),
        )
      }
      if (f.bitrateMbit != null) add(InfoStat("Bitrate", format(f.bitrateMbit), "Mbit/s"))
      if (f.droppedFrames != null) {
        add(
          InfoStat(
            "Dropped frames", String.format(Locale.US, "%,d", f.droppedFrames),
            f.totalFrames?.let { "of " + String.format(Locale.US, "%,d", it) }.orEmpty(),
            if (dropping) HealthLevel.WARNING else HealthLevel.GOOD,
          ),
        )
      }
    }

    val engine = buildString {
      append(if (f.engine == PlayerEngine.VLC) "VLC" else "Myra player")
      when (f.hardwareDecoder) {
        true -> append(" · Hardware decoder")
        false -> append(" · Software decoder")
        null -> Unit
      }
    }
    val rows = buildList {
      add(InfoRow("Engine", engine))
      f.vlcReason?.let { add(InfoRow("Why VLC", it)) }
      video(f)?.let { add(InfoRow("Video", it)) }
      f.hdr?.let { add(InfoRow("Dynamic range", it.label)) }
      audio(f)?.let { add(InfoRow("Audio", it)) }
      f.audioOutput?.let { add(InfoRow("Audio output", it)) }
      f.subtitles?.let { add(InfoRow("Subtitles", it)) }
      f.container?.let { add(InfoRow("File", it)) }
      f.server?.let { add(InfoRow("Server", it)) }
      f.connection?.let { add(InfoRow("Connection", it)) }
    }

    val needsFix = level == HealthLevel.WARNING || level == HealthLevel.BAD
    val actions = buildList {
      if (needsFix) add(InfoAction.RECONNECT)
      if (versionCount > 1) add(InfoAction.VERSION)
      if (f.engine == PlayerEngine.MYRA && vlcInstalled) add(InfoAction.PLAY_IN_VLC)
      if (canCopyDiagnostics) add(InfoAction.COPY_DIAGNOSTICS)
    }
    // Without a problem, the diagnostics come first, as in the design.
    val ordered = if (!needsFix && InfoAction.COPY_DIAGNOSTICS in actions) {
      listOf(InfoAction.COPY_DIAGNOSTICS) + actions.filter { it != InfoAction.COPY_DIAGNOSTICS }
    } else actions
    return InfoPanelState(level, verdict, why, stats, rows, ordered)
  }
}
