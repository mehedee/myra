package com.mehedee.myra.tv.data

import com.mehedee.myra.tv.core.MediaUrl
import com.mehedee.myra.tv.core.UrlBoundary

internal object SourceAddress {
  /**
   * The stored form of a source address: HTTP(S), no credentials, query or fragment, and a
   * trailing slash. Throws for anything else.
   */
  fun normalize(text: String): String {
    val parsed = MediaUrl.parse(text.trim())
    require(parsed != null) { "Enter an address that starts with http:// or https://." }
    require(parsed.userInfo == null) { "Source addresses cannot contain a user name or password." }
    val root = UrlBoundary.of(parsed.toString()).root
    return (if (root.path.endsWith("/")) root else root.copy(path = root.path + "/")).toString()
  }
}
