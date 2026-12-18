@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.mehedee.myra.tv.player.engine

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import com.mehedee.myra.tv.player.HdrKind
import com.mehedee.myra.tv.player.PlaybackFacts
import java.util.Locale

/**
 * What the running player already knows, for the Info panel: formats of the video and audio track, the
 * engine and the state. Buffer, bitrate and dropped frames are not read here: they stay null until an
 * engine wave measures them (see [PlaybackFacts]).
 */
internal fun PlayerController.playbackFacts(): PlaybackFacts {
  val video = player.videoFormat
  val audio = player.audioFormat
  return PlaybackFacts(
    playing = wantsToPlay,
    buffering = isBuffering,
    errorMessage = errorMessage,
    videoMime = video?.sampleMimeType,
    videoWidth = video?.width?.coerceAtLeast(0) ?: 0,
    videoHeight = video?.height?.coerceAtLeast(0) ?: 0,
    frameRate = video?.frameRate?.takeIf { it > 0f } ?: 0f,
    lumaBitDepth = video?.colorInfo?.lumaBitdepth?.coerceAtLeast(0) ?: 0,
    hdr = video?.hdrKind(),
    audioMime = audio?.sampleMimeType,
    audioChannels = audio?.channelCount?.coerceAtLeast(0) ?: 0,
    audioLanguage = audio?.language?.takeIf { it != "und" }
      ?.let { Locale.forLanguageTag(it).getDisplayLanguage(Locale.ENGLISH) }
      ?.takeIf { it.isNotBlank() },
    container = containerLabel(request.url),
  )
}

private fun Format.hdrKind(): HdrKind? = when {
  sampleMimeType == MimeTypes.VIDEO_DOLBY_VISION -> HdrKind.DOLBY_VISION
  colorInfo?.colorTransfer == C.COLOR_TRANSFER_ST2084 -> HdrKind.HDR10
  colorInfo?.colorTransfer == C.COLOR_TRANSFER_HLG -> HdrKind.HLG
  else -> null
}

/** "MKV" from the file extension in the address, or null when it is not one that Myra names. */
internal fun containerLabel(url: String): String? {
  val extension = url.substringBefore('?').substringAfterLast('.', "").lowercase(Locale.ROOT)
  return when (extension) {
    "mkv" -> "MKV"
    "mp4", "m4v" -> "MP4"
    "avi" -> "AVI"
    "ts", "m2ts" -> "TS"
    "mov" -> "MOV"
    "webm" -> "WebM"
    else -> null
  }
}
