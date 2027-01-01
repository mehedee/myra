package com.mehedee.myra.tv.data

import androidx.room.withTransaction
import com.mehedee.myra.tv.core.EntertainmentPersonalData
import com.mehedee.myra.tv.data.db.MyraDatabase
import com.mehedee.myra.tv.data.db.PersonalEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject

/**
 * Personal data as one row per member of [EntertainmentPersonalData]; history has its own table.
 * A row that cannot be decoded makes every read and write fail, so it is never overwritten.
 * Settings are rows with the [EXTRA] prefix.
 */
internal class PersonalStore(private val db: MyraDatabase) {
  /** Everything but history, which is large and keyed by file. */
  suspend fun load(): EntertainmentPersonalData = decode(db.personal().all())

  fun observe(): Flow<EntertainmentPersonalData> = db.personal().observe().map(::decode)

  private fun decode(rows: List<PersonalEntity>): EntertainmentPersonalData {
    val members = rows.filter { !it.key.startsWith(EXTRA) }
    if (members.isEmpty()) return EntertainmentPersonalData()
    return dataJson.decodeFromString(
      EntertainmentPersonalData.serializer(),
      // Keys are fixed field names, values are JSON as written.
      members.joinToString(",", "{\"history\":{},", "}") { "\"${it.key}\":${it.value}" },
    )
  }

  suspend fun update(
    change: (EntertainmentPersonalData) -> EntertainmentPersonalData,
  ): EntertainmentPersonalData =
    db.withTransaction {
      val next = change(load())
      save(next)
      next
    }

  /** Writes changed members only. History is ignored here. */
  suspend fun save(data: EntertainmentPersonalData) {
    db.withTransaction {
      val encoded: JsonObject =
        dataJson.encodeToJsonElement(data.copy(history = emptyMap())).jsonObject
      val old = db.personal().all().filter { !it.key.startsWith(EXTRA) }.associate { it.key to it.value }
      for ((key, value) in encoded) {
        if (key == "history") continue
        val text = value.toString()
        if (old[key] != text) db.personal().put(PersonalEntity(key, text))
      }
      for (key in old.keys - encoded.keys) db.personal().delete(key)
    }
  }

  /** Settings of the player and the app. */
  suspend fun extra(name: String): String? = db.personal().get(EXTRA + name)

  suspend fun setExtra(name: String, value: String?) {
    if (value == null) db.personal().delete(EXTRA + name)
    else db.personal().put(PersonalEntity(EXTRA + name, value))
  }

  companion object {
    const val EXTRA = "extra:"
  }
}
