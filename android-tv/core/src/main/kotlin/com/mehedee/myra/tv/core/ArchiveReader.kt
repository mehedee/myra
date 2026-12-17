package com.mehedee.myra.tv.core

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

class ArchiveException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Reads and writes Myra's export JSON, with the same limits as the Mac import. */
object ArchiveReader {
  const val MAXIMUM_BYTES = 20_000_000
  private const val MAXIMUM_NOTE = 5_000

  @OptIn(ExperimentalSerializationApi::class)
  private val json = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
  }

  fun read(bytes: ByteArray): EntertainmentArchive {
    if (bytes.size > MAXIMUM_BYTES) throw ArchiveException("Backup exceeds 20 MB.")
    val archive =
      try {
        json.decodeFromString<EntertainmentArchive>(bytes.decodeToString().removePrefix("\uFEFF"))
      } catch (error: SerializationException) {
        throw ArchiveException("This file is not a Myra backup.", error)
      } catch (error: IllegalArgumentException) {
        throw ArchiveException("This file is not a Myra backup.", error)
      } catch (error: ClassCastException) {
        throw ArchiveException("This file is not a Myra backup.", error)
      }
    validate(archive)
    return archive
  }

  fun write(archive: EntertainmentArchive): ByteArray =
    json.encodeToString(EntertainmentArchive.serializer(), archive).toByteArray()

  private fun check(valid: Boolean, message: String) {
    if (!valid) throw ArchiveException(message)
  }

  private val grapheme = Regex("\\X")

  /** Swift's `String.count`: extended grapheme clusters, so one emoji sequence is one character. */
  private fun fits(text: String, limit: Int) =
    text.length <= limit || grapheme.findAll(text).take(limit + 1).count() <= limit

  private fun validate(archive: EntertainmentArchive) {
    check(archive.schemaVersion == 1, "Unsupported backup version.")
    val data = archive.personal
    check(
      data.schemaVersion == 1 && data.collections.size <= 5000 && data.history.size <= 100_000 &&
        data.matchCorrections.size <= 100_000 &&
        data.collections.map { it.id.lowercase() }.toSet().size == data.collections.size &&
        data.collections.all { it.name.isNotEmpty() && fits(it.name, 200) } &&
        data.history.values.all {
          it.seconds.isFinite() && it.duration.isFinite() && it.seconds >= 0 && it.duration >= 0
        } &&
        data.matchCorrections.values.all {
          it.title.isNotEmpty() && fits(it.title, 300) && (it.providerID == null || it.providerID > 0)
        } &&
        data.ratings.orEmpty().size <= 100_000 && data.ratings.orEmpty().values.all { it in 1..5 } &&
        data.notes.orEmpty().size <= 100_000 && data.notes.orEmpty().values.all { fits(it, MAXIMUM_NOTE) } &&
        data.smartCollections.orEmpty().all { it.isValid } && data.smartCollections.orEmpty().size <= 200,
      "Invalid personal library data.",
    )
    check(
      archive.sources.size <= 1000 &&
        archive.sources.map { it.id.lowercase() }.toSet().size == archive.sources.size,
      "Invalid or duplicate sources.",
    )
    for (source in archive.sources) {
      val url = MediaUrl.parse(source.url)
      check(
        source.name.trimSpaces().isNotEmpty() && fits(source.name, 300) && url != null &&
          url.scheme in listOf("http", "https") && !url.host.isNullOrEmpty() && url.userInfo == null,
        "Sources must use HTTP(S) URLs without embedded credentials.",
      )
    }
    archive.playerState?.let { state ->
      check(
        state.speed.isFinite() && state.speed >= 0.25f && state.speed <= 4f && state.markers.size <= 100_000,
        "Invalid player preferences.",
      )
      val ranges = state.markers.values.flatMap { listOfNotNull(it.intro, it.outro) }
      check(
        ranges.all { it.start.isFinite() && it.end.isFinite() && it.start >= 0 && it.end > it.start },
        "Invalid skip ranges.",
      )
    }
  }
}

/**
 * Removes URL credentials, queries and fragments from identities, so a title ID or file URL made
 * on the TV matches the one in a Mac export.
 */
object PortableIds {
  private val urls = Icu.regex("https?://[^|\\t\\n\\x0B\\f\\r\\x85\\p{Z}]+", ignoreCase = true)

  fun portableId(value: String): String =
    urls.replace(value) { match ->
      val url = MediaUrl.parse(match.value)
        ?: throw ArchiveException("A library URL could not be prepared for export.")
      url.copy(userInfo = null, query = null, fragment = null).toString()
    }

  /** Throws when two values differ only by credentials or query tokens. */
  fun portableIds(values: Set<String>): Set<String> {
    val result = values.mapTo(LinkedHashSet(), ::portableId)
    if (result.size != values.size) throw collision()
    return result
  }

  fun <V> portableMap(values: Map<String, V>): Map<String, V> {
    val result = LinkedHashMap<String, V>()
    for ((key, value) in values) {
      val portable = portableId(key)
      if (portable in result) throw collision()
      result[portable] = value
    }
    return result
  }

  private fun collision() =
    ArchiveException("Two library references differ only by credentials or query tokens.")
}
