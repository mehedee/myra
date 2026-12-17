package com.mehedee.myra.tv.player.engine

import java.net.URLDecoder

/** Reads the format and name of a sidecar subtitle from its URL. */
internal object ExternalSubtitle {
  fun name(url: String): String {
    val segment = url.substringBefore('#').substringBefore('?').trimEnd('/').substringAfterLast('/')
    return runCatching { URLDecoder.decode(segment.replace("+", "%2B"), "UTF-8") }.getOrDefault(segment)
  }

  /** Null for a format that Media3 cannot read. */
  fun mimeType(url: String): String? = when (name(url).substringAfterLast('.', "").lowercase()) {
    "srt" -> "application/x-subrip"
    "vtt" -> "text/vtt"
    "ass", "ssa" -> "text/x-ssa"
    "ttml", "dfxp" -> "application/ttml+xml"
    else -> null
  }
}
