package com.mehedee.myra.tv.core

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.time.DateTimeException
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.format.ResolverStyle
import java.util.Locale
import org.jsoup.Jsoup

/** Parses h5ai, Apache and nginx directory pages. Fetching is the caller's job. */
object DirectoryListingParser {
  /** Page bytes as text: UTF-8, else Latin-1. */
  fun decode(bytes: ByteArray): String =
    try {
      Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(bytes))
        .toString()
        .removePrefix("\uFEFF")
    } catch (_: CharacterCodingException) {
      String(bytes, Charsets.ISO_8859_1)
    }

  /**
   * The visible listing of a fetched page: folders and videos, plus the first image as artwork.
   * The caller must first check that both [url] and the final (redirected) URL are inside [boundary].
   */
  fun listing(
    html: String,
    url: String,
    boundary: UrlBoundary,
    zone: ZoneId = ZoneId.systemDefault(),
  ): DirectoryListing {
    val parsed = parse(html, url, boundary, zone)
    if (parsed.isEmpty() && !html.contains("Parent Directory", ignoreCase = true)) {
      throw DirectoryException.UnsupportedListing()
    }
    return DirectoryListing(
      url,
      parsed.filter { it.kind == EntryKind.FOLDER || MediaFileType.isVideo(it) },
      parsed.firstOrNull(MediaFileType::isArtwork)?.url,
    )
  }

  /** Every usable link, folders first. */
  fun parse(
    html: String,
    baseUrl: String,
    boundary: UrlBoundary,
    zone: ZoneId = ZoneId.systemDefault(),
  ): List<DirectoryEntry> {
    val base = MediaUrl.parse(baseUrl) ?: throw DirectoryException.InvalidUrl()
    val baseDirectory = base.standardizedDirectory().toString()
    val document = Jsoup.parse(html, baseUrl)
    val entries = ArrayList<DirectoryEntry>()
    val seen = HashSet<String>()

    fun usable(href: String): MediaUrl? {
      val url = base.resolve(href)?.standardizedDirectory() ?: return null
      val lower = href.lowercase()
      if (href == ".." || href == "../" || href == "." || href == "./" || href.startsWith("#") ||
        lower.startsWith("javascript:") || lower.startsWith("mailto:") ||
        !boundary.contains(url) || url.toString() == baseDirectory
      ) return null
      return url
    }

    for (row in document.select("tr")) {
      val anchor = row.selectFirst("a[href]") ?: continue
      val href = anchor.attr("href")
      val url = usable(href) ?: continue
      val imageAlt = row.selectFirst("img")?.attr("alt").orEmpty()
      val folder = imageAlt.contains("folder", ignoreCase = true) || href.endsWith("/")
      val name = cleanName(anchor.text(), url)
      if (name.isEmpty() || !seen.add(url.toString())) continue
      val texts = row.select("td").map { it.text() }
      val size = if (folder) null else texts.asReversed().firstNotNullOfOrNull(::parseByteSize)
      val date = texts.firstNotNullOfOrNull { parseDate(it, zone) }
      entries.add(
        DirectoryEntry(name, url.toString(), if (folder) EntryKind.FOLDER else EntryKind.FILE, size, date)
      )
    }

    if (entries.isEmpty()) {
      for (anchor in document.select("a[href]")) {
        val href = anchor.attr("href")
        val url = usable(href) ?: continue
        val name = cleanName(anchor.text(), url)
        if (name.isEmpty() || !seen.add(url.toString())) continue
        val kind = if (href.endsWith("/")) EntryKind.FOLDER else EntryKind.FILE
        entries.add(DirectoryEntry(name, url.toString(), kind))
      }
    }

    return entries
      .map { it to NaturalOrder.key(it.name) }
      .sortedWith(
        compareBy<Pair<DirectoryEntry, NaturalOrder.Key>> { it.first.kind != EntryKind.FOLDER }
          .thenBy { it.second }
      )
      .map { it.first }
  }

  private fun cleanName(text: String, url: MediaUrl): String {
    val trimmed = text.trimSpaces()
    if (trimmed.isNotEmpty() && !trimmed.equals("Parent Directory", ignoreCase = true)) {
      return trimmed.trim('/')
    }
    val last = url.lastPathComponent
    return percentDecode(last) ?: last
  }

  private val byteSize = Regex("^([0-9]+(?:\\.[0-9]+)?)[\\t\\n\\f\\r\\p{Z}]*([KMGTPE]?B)$")
  private val units = listOf("B", "KB", "MB", "GB", "TB", "PB", "EB")

  private fun parseByteSize(text: String): Long? {
    val compact = text.trimSpaces().uppercase().replace("IB", "B")
    val match = byteSize.matchEntire(compact) ?: return null
    val power = units.indexOf(match.groupValues[2])
    if (power < 0) return null
    return (match.groupValues[1].toDouble() * Math.pow(1024.0, power.toDouble())).toLong()
  }

  private val dateFormats: List<DateTimeFormatter> =
    listOf("uuuu-M-d H:m", "d-MMM-uuuu H:m", "uuuu-M-d H:m:s").map {
      DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern(it)
        .toFormatter(Locale.US).withResolverStyle(ResolverStyle.STRICT)
    }

  private fun parseDate(text: String, zone: ZoneId): Long? {
    val value = text.trimSpaces()
    if (value.length < 16 || !value.contains(':')) return null
    for (format in dateFormats) {
      try {
        return LocalDateTime.parse(value, format).atZone(zone).toInstant().toEpochMilli()
      } catch (_: DateTimeException) {
        // Not this format, or a date outside the supported range.
        continue
      } catch (_: ArithmeticException) {
        // A year too large for epoch milliseconds: the date is unknown.
        continue
      }
    }
    return null
  }
}
