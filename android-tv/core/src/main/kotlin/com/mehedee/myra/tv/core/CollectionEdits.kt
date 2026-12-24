package com.mehedee.myra.tv.core

import com.mehedee.myra.tv.core.home.SmartCollections
import java.util.UUID

/** A collection name is trimmed and at most this long, as on the Mac. */
const val COLLECTION_NAME = 200
/** An archive with more collections than this cannot be read back. */
const val MAXIMUM_COLLECTIONS = 5_000

/** Ids are upper-case UUIDs: the Mac reads nothing else. */
fun newCollectionId(): String = UUID.randomUUID().toString().uppercase()

fun collectionName(text: String): String {
  val trimmed = text.trimSpaces()
  if (trimmed.codePointCount(0, trimmed.length) <= COLLECTION_NAME) return trimmed
  return trimmed.substring(0, trimmed.offsetByCodePoints(0, COLLECTION_NAME))
}

/** A new collection, with [titleId] in it when given. A blank name changes nothing. */
fun EntertainmentPersonalData.creatingCollection(id: String, name: String, titleId: String? = null): EntertainmentPersonalData {
  val cleaned = collectionName(name)
  if (cleaned.isEmpty() || collections.size >= MAXIMUM_COLLECTIONS || collections.any { it.id == id }) return this
  return copy(collections = collections + EntertainmentCollection(id, cleaned, setOfNotNull(titleId)))
}

fun EntertainmentPersonalData.renamingCollection(id: String, name: String): EntertainmentPersonalData {
  val cleaned = collectionName(name)
  if (cleaned.isEmpty()) return this
  return copy(collections = collections.map { if (it.id == id) it.copy(name = cleaned) else it })
}

/** Only the collection goes; its titles and files stay. */
fun EntertainmentPersonalData.deletingCollection(id: String) = copy(collections = collections.filter { it.id != id })

/** Puts a title in a collection, or takes it out. */
fun EntertainmentPersonalData.settingInCollection(id: String, titleId: String, member: Boolean) = copy(
  collections = collections.map {
    if (it.id != id) it else it.copy(titleIDs = if (member) it.titleIDs + titleId else it.titleIDs - titleId)
  },
)

/** Replaces the smart collection with the same id, or adds it. An invalid one changes nothing. */
fun EntertainmentPersonalData.savingSmartCollection(collection: SmartCollection): EntertainmentPersonalData {
  val cleaned = collection.copy(
    name = collectionName(collection.name), rules = collection.rules.map { it.copy(value = it.value.trimSpaces()) },
  )
  if (!cleaned.isValid) return this
  val saved = SmartCollections.of(this)
  val next = when {
    saved.any { it.id == cleaned.id } -> saved.map { if (it.id == cleaned.id) cleaned else it }
    saved.size < SmartCollections.MAXIMUM_COLLECTIONS -> saved + cleaned
    else -> return this
  }
  return copy(smartCollections = next)
}

fun EntertainmentPersonalData.deletingSmartCollection(id: String) =
  copy(smartCollections = SmartCollections.of(this).filter { it.id != id })

fun EntertainmentPersonalData.pinningSmartCollection(id: String, pinned: Boolean) =
  copy(smartCollections = SmartCollections.of(this).map { if (it.id == id) it.copy(pinnedToHome = pinned) else it })
