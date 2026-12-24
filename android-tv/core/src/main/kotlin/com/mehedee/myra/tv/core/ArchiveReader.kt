package com.mehedee.myra.tv.core

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerializationException
import java.util.UUID
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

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
    return archive.copy(personal = CollectionIds.repair(archive.personal))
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
        data.thumbs.orEmpty().size <= 100_000 &&
        data.smartCollections.orEmpty().let { list -> list.map { it.id.lowercase() }.toSet().size == list.size } &&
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
 * The Mac decodes collection ids as UUIDs and rejects the whole backup otherwise. Any other value
 * gets a UUID derived from its credential-free form, so importing a file again finds the same one.
 */
object CollectionIds {
  private val uuid = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")

  fun repair(data: EntertainmentPersonalData): EntertainmentPersonalData {
    val collections = repair(data.collections, { it.id }) { item, id -> item.copy(id = id) }
    val smart = data.smartCollections?.let { list -> repair(list, { it.id }) { item, id -> item.copy(id = id) } }
    return data.copy(collections = collections, smartCollections = smart)
  }

  private fun <T> repair(items: List<T>, id: (T) -> String, withId: (T, String) -> T): List<T> {
    val taken = items.map(id).filter(uuid::matches).mapTo(HashSet()) { it.lowercase() }
    val seen = HashSet<String>()
    return items.map { item ->
      val old = id(item)
      // The same UUID in other letters is the same id: the later one gets its own.
      if (uuid.matches(old) && seen.add(old.lowercase())) return@map item
      val seed = PortableIds.portableText(old)
      var attempt = 0
      var next: String
      do {
        next = UUID.nameUUIDFromBytes("$seed#${attempt++}".toByteArray()).toString().uppercase()
      } while (!taken.add(next.lowercase()))
      withId(item, next)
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

  /**
   * The safety pass for free text such as names and notes: only URL credentials are removed, so a
   * link the user wrote keeps its query and fragment (the Mac exports notes unchanged). Identities
   * go through [portableId] in their typed fields before this pass. A URL that cannot be read is
   * removed only when it may hold credentials.
   */
  fun portableText(value: String): String =
    urls.replace(value) { match ->
      val url = MediaUrl.parse(match.value)
      when {
        url == null -> if (match.value.substringAfter("://").substringBefore('/').contains('@')) "[link removed]" else match.value
        url.userInfo == null -> match.value
        else -> url.copy(userInfo = null).toString()
      }
    }

  /** Every key and string value of a JSON tree through [portableText]. */
  fun portableTree(element: JsonElement): JsonElement = when (element) {
    is JsonObject -> {
      val result = LinkedHashMap<String, JsonElement>()
      for ((key, value) in element) {
        if (result.put(portableText(key), portableTree(value)) != null) throw collision()
      }
      JsonObject(result)
    }
    is JsonArray -> JsonArray(element.map(::portableTree))
    is JsonPrimitive -> if (element.isString) JsonPrimitive(portableText(element.content)) else element
  }

  /** The last pass over an export, so that no field is forgotten. */
  fun clean(bytes: ByteArray): ByteArray =
    portableTree(Json.parseToJsonElement(bytes.decodeToString())).toString().toByteArray()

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
