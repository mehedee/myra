package com.mehedee.myra.tv.core

import java.io.ByteArrayOutputStream
import java.net.IDN
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/**
 * A URL that keeps the server's percent-encoding, as Foundation's `URL` does. `java.net.URI`
 * is not used because it re-resolves and rejects paths differently, which would change title IDs.
 * `path`, `query` and `fragment` are stored encoded.
 */
data class MediaUrl(
  val scheme: String?,
  val userInfo: String?,
  val host: String?,
  val port: Int?,
  val path: String,
  val query: String?,
  val fragment: String?,
  private val hasAuthority: Boolean,
) {
  override fun toString(): String = buildString {
    scheme?.let { append(it).append(':') }
    if (hasAuthority) {
      append("//")
      userInfo?.let { append(it).append('@') }
      append(host.orEmpty())
      port?.let { append(':').append(it) }
    }
    append(path)
    query?.let { append('?').append(it) }
    fragment?.let { append('#').append(it) }
  }

  /** The decoded path. Undecodable escapes leave the path as written. */
  val decodedPath: String get() = percentDecode(path) ?: path

  /** Split on the encoded path, then decoded, so an encoded slash stays part of the name. */
  val lastPathComponent: String
    get() {
      val trimmed = path.trimEnd('/')
      if (trimmed.isEmpty()) return if (path.isEmpty()) "" else "/"
      val component = trimmed.substringAfterLast('/')
      return percentDecode(component) ?: component
    }

  val pathExtension: String get() = pathExtension(lastPathComponent)

  /** The parent folder, with a trailing slash. The query and fragment stay, as in Foundation. */
  fun deletingLastPathComponent(): MediaUrl {
    val trimmed = path.trimEnd('/')
    return copy(path = trimmed.substring(0, trimmed.lastIndexOf('/') + 1))
  }

  /** Swift `standardizedDirectoryURL`: no query or fragment, no dot segments. */
  fun standardizedDirectory(): MediaUrl =
    copy(path = removeDotSegments(path), query = null, fragment = null)

  /** RFC 3986 resolution of [reference] against this URL, like `URL(string:relativeTo:)`. */
  fun resolve(reference: String): MediaUrl? {
    val r = parse(reference) ?: return null
    if (r.scheme != null) return r.copy(path = removeDotSegments(r.path))
    if (r.hasAuthority) return r.copy(scheme = scheme, path = removeDotSegments(r.path))
    val target =
      when {
        r.path.isEmpty() -> path
        r.path.startsWith("/") -> removeDotSegments(r.path)
        hasAuthority && path.isEmpty() -> removeDotSegments("/" + r.path)
        else -> removeDotSegments(path.substring(0, path.lastIndexOf('/') + 1) + r.path)
      }
    val keptQuery = if (r.path.isEmpty() && r.query == null) query else r.query
    return copy(path = target, query = keptQuery, fragment = r.fragment)
  }

  companion object {
    private val schemeExpression = Regex("^[A-Za-z][A-Za-z0-9+.-]*:")

    /** Characters that are not valid in a URL are percent-encoded, as Foundation does. */
    fun parse(text: String): MediaUrl? {
      if (text.isEmpty()) return null
      var rest = text
      var fragment: String? = null
      var query: String? = null
      val hash = rest.indexOf('#')
      if (hash >= 0) {
        fragment = encode(rest.substring(hash + 1), "?/")
        rest = rest.substring(0, hash)
      }
      val mark = rest.indexOf('?')
      if (mark >= 0) {
        query = encode(rest.substring(mark + 1), "?/")
        rest = rest.substring(0, mark)
      }
      var scheme: String? = null
      schemeExpression.find(rest)?.let {
        scheme = it.value.dropLast(1)
        rest = rest.substring(it.value.length)
      }
      var userInfo: String? = null
      var host: String? = null
      var port: Int? = null
      val hasAuthority = rest.startsWith("//")
      if (hasAuthority) {
        rest = rest.substring(2)
        val slash = rest.indexOf('/').let { if (it < 0) rest.length else it }
        var authority = rest.substring(0, slash)
        rest = rest.substring(slash)
        val at = authority.lastIndexOf('@')
        if (at >= 0) {
          userInfo = encode(authority.substring(0, at), "")
          authority = authority.substring(at + 1)
        }
        val colon = authority.lastIndexOf(':')
        if (colon >= 0 && colon > authority.lastIndexOf(']')) {
          val digits = authority.substring(colon + 1)
          if (digits.isNotEmpty()) port = asciiInt(digits) ?: return null
          authority = authority.substring(0, colon)
        }
        host = parseHost(authority) ?: return null
      }
      return MediaUrl(scheme, userInfo, host, port, encode(rest, "/"), query, fragment, hasAuthority)
    }

    private val ipLiteral = Regex("\\[[0-9A-Fa-f:.]+(?:%25[A-Za-z0-9._~-]+)?]")

    /** Null where Foundation rejects the URL: stray brackets or a name with no punycode form. */
    private fun parseHost(authority: String): String? {
      if (authority.startsWith("[")) return authority.takeIf(ipLiteral::matches)
      if (authority.any { it == '[' || it == ']' }) return null
      if (authority.all { it.code < 128 }) return encode(authority, "")
      return try {
        encode(IDN.toASCII(authority, IDN.ALLOW_UNASSIGNED), "")
      } catch (_: IllegalArgumentException) {
        null
      }
    }

    /** A `file://` URL for a local absolute path. */
    fun fromFilePath(path: String): MediaUrl =
      MediaUrl("file", null, "", null, encode(path.replace("%", "%25"), "/"), null, null, true)

    private fun encode(text: String, extra: String): String {
      val allowed = "-._~!$&'()*+,;=:@$extra"
      val result = StringBuilder(text.length)
      var i = 0
      while (i < text.length) {
        val c = text.codePointAt(i)
        val step = Character.charCount(c)
        val plain = c < 128 && (c.toChar().isLetterOrDigit() || allowed.indexOf(c.toChar()) >= 0)
        val escape =
          c == '%'.code && i + 2 < text.length && hex(text[i + 1]) >= 0 && hex(text[i + 2]) >= 0
        if (plain || escape) {
          result.appendCodePoint(c)
        } else {
          for (byte in text.substring(i, i + step).toByteArray()) {
            result.append('%').append("%02X".format(byte.toInt() and 0xFF))
          }
        }
        i += step
      }
      return result.toString()
    }

    internal fun removeDotSegments(path: String): String {
      if (!path.contains('.')) return path
      val parts = path.split('/')
      val result = ArrayList<String>(parts.size)
      val absolute = path.startsWith("/")
      for ((index, part) in parts.withIndex()) {
        if (absolute && index == 0) continue
        if (part == "." || part == "..") {
          if (part == "..") result.removeLastOrNull()
          if (index == parts.lastIndex) result.add("")
        } else {
          result.add(part)
        }
      }
      return (if (absolute) "/" else "") + result.joinToString("/")
    }
  }
}

private fun hex(c: Char): Int = Character.digit(c, 16).takeIf { c.code < 128 } ?: -1

/** `String.removingPercentEncoding`: null for a broken escape or bytes that are not UTF-8. */
internal fun percentDecode(text: String): String? {
  if (!text.contains('%')) return text
  val bytes = ByteArrayOutputStream()
  var i = 0
  var start = 0
  while (i < text.length) {
    if (text[i] != '%') {
      i++
      continue
    }
    if (i + 2 >= text.length || hex(text[i + 1]) < 0 || hex(text[i + 2]) < 0) return null
    bytes.write(text.substring(start, i).toByteArray())
    bytes.write(hex(text[i + 1]) * 16 + hex(text[i + 2]))
    i += 3
    start = i
  }
  bytes.write(text.substring(start).toByteArray())
  return try {
    Charsets.UTF_8.newDecoder()
      .onMalformedInput(CodingErrorAction.REPORT)
      .onUnmappableCharacter(CodingErrorAction.REPORT)
      .decode(ByteBuffer.wrap(bytes.toByteArray()))
      .toString()
  } catch (_: CharacterCodingException) {
    null
  }
}

/** Keeps browsing and downloads inside a source's root folder. */
class UrlBoundary private constructor(val root: MediaUrl, val sourceId: String?) {
  fun contains(candidate: String): Boolean = MediaUrl.parse(candidate)?.let(::contains) ?: false

  fun contains(url: MediaUrl): Boolean {
    val candidate = url.standardizedDirectory()
    if (!candidate.scheme.equals(root.scheme, ignoreCase = true) ||
      !candidate.host.equals(root.host, ignoreCase = true) ||
      candidate.port != root.port
    ) return false
    val encodedRoot = safeEncodedPath(root) ?: return false
    val path = safeEncodedPath(candidate) ?: return false
    val rootPath = if (encodedRoot.endsWith("/")) encodedRoot else "$encodedRoot/"
    return path == rootPath.dropLast(1) || path.startsWith(rootPath)
  }

  private fun safeEncodedPath(url: MediaUrl): String? {
    for (segment in url.path.split('/')) {
      var decoded = segment
      repeat(2) { decoded = percentDecode(decoded) ?: decoded }
      if (decoded == "." || decoded == ".." || decoded.contains('/') || decoded.contains('\\')) return null
    }
    return url.path
  }

  companion object {
    /** Throws [DirectoryException.InvalidUrl] unless [root] is an HTTP(S) URL with a host. */
    fun of(root: String, sourceId: String? = null): UrlBoundary {
      val url = MediaUrl.parse(root)
      if (url == null || url.scheme?.lowercase() !in listOf("http", "https") || url.host.isNullOrEmpty()) {
        throw DirectoryException.InvalidUrl()
      }
      return UrlBoundary(url.standardizedDirectory(), sourceId)
    }
  }
}
