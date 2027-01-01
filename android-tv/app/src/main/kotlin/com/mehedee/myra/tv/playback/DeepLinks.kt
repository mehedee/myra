package com.mehedee.myra.tv.playback

import java.net.URLDecoder
import java.net.URLEncoder

/** `myra-sony://title?title=<id>` opens a page; `myra-sony://play?title=<id>&file=<url>` plays or resumes. */
internal data class DeepLink(val play: Boolean, val titleId: String, val fileUrl: String? = null)

internal object DeepLinks {
  private const val MAXIMUM_LENGTH = 8_192

  fun play(titleId: String, fileUrl: String) = "myra-sony://play?title=${encode(titleId)}&file=${encode(fileUrl)}"

  private fun encode(value: String) = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

  /** Null for anything that is not a Myra link with a title. Any app can send one. */
  fun parse(link: String?): DeepLink? {
    if (link == null || link.length > MAXIMUM_LENGTH || !link.startsWith("myra-sony://")) return null
    val rest = link.substringAfter("://").substringBefore('#')
    val host = rest.substringBefore('?').trimEnd('/')
    if (host != "play" && host != "title") return null
    val values = HashMap<String, String>()
    for (part in rest.substringAfter('?', "").split('&')) {
      val value = runCatching { URLDecoder.decode(part.substringAfter('=', ""), "UTF-8") }.getOrNull() ?: return null
      if (value.isNotBlank()) values.putIfAbsent(part.substringBefore('='), value)
    }
    val title = values["title"] ?: return null
    return DeepLink(host == "play", title, values["file"].takeIf { host == "play" })
  }
}
