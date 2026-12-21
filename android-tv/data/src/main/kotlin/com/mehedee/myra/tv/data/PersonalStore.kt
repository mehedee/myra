package com.mehedee.myra.tv.data

import androidx.room.withTransaction
import com.mehedee.myra.tv.core.EntertainmentPersonalData
import com.mehedee.myra.tv.core.PlaybackRecord
import com.mehedee.myra.tv.core.AppleDate
import com.mehedee.myra.tv.data.db.HistoryEntity
import com.mehedee.myra.tv.data.db.MyraDatabase
import com.mehedee.myra.tv.data.db.PersonalEntity
import com.mehedee.myra.tv.data.db.SQL_CHUNK
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject

/**
 * Personal data as one row per member of [EntertainmentPersonalData]; history has its own table.
 * A row that cannot be decoded makes every read and write fail, so it is never overwritten.
 *
 * Members added after the first release, so far `thumbs`, are stored under the [EXTRA] prefix. A
 * build that does not know them rewrites the plain rows and deletes those it does not write, but
 * leaves prefixed rows alone, so a rollback keeps them.
 */
internal class PersonalStore(private val db: MyraDatabase) {
  /**
   * Runs inside the transaction of a write that carries a field of a later version, so far `thumbs`,
   * before it changes anything. It must not throw: no write is ever refused for it.
   */
  var beforeVersionTwoWrite: suspend () -> Unit = {}

  /** Everything but history, which is large and keyed by file. */
  suspend fun load(): EntertainmentPersonalData = decode(db.personal().all())

  fun observe(): Flow<EntertainmentPersonalData> = db.personal().observe().map(::decode)

  suspend fun loadWithHistory(): EntertainmentPersonalData =
    db.withTransaction { load().copy(history = history()) }

  suspend fun history(): Map<String, PlaybackRecord> =
    db.history().all().associate {
      it.fileUrl to PlaybackRecord(it.seconds, it.duration, AppleDate.ofEpochMillis(it.updated))
    }

  private fun decode(rows: List<PersonalEntity>): EntertainmentPersonalData {
    val members = rows.filter { !it.key.startsWith(EXTRA) } +
      rows.filter { it.key == THUMBS_ROW }.map { PersonalEntity(THUMBS, it.value) }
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
      if (data.thumbs != null) beforeVersionTwoWrite()
      val encoded: JsonObject =
        dataJson.encodeToJsonElement(data.copy(history = emptyMap())).jsonObject
      val old = db.personal().all().filter { !it.key.startsWith(EXTRA) }.associate { it.key to it.value }
      val thumbs = encoded[THUMBS]?.toString()
      if (thumbs == null) db.personal().delete(THUMBS_ROW)
      else if (db.personal().get(THUMBS_ROW) != thumbs) db.personal().put(PersonalEntity(THUMBS_ROW, thumbs))
      for ((key, value) in encoded) {
        if (key == "history" || key == THUMBS) continue
        val text = value.toString()
        if (old[key] != text) db.personal().put(PersonalEntity(key, text))
      }
      for (key in old.keys - (encoded.keys - THUMBS)) db.personal().delete(key)
    }
  }

  suspend fun replaceHistory(history: Map<String, PlaybackRecord>) {
    db.withTransaction {
      db.history().clear()
      putHistory(history)
    }
  }

  suspend fun putHistory(history: Map<String, PlaybackRecord>) {
    db.withTransaction {
      for (chunk in history.entries.chunked(SQL_CHUNK)) {
        db.history().put(
          chunk.map { (url, record) ->
            HistoryEntity(url, record.seconds, record.duration, record.updated.epochMillis)
          }
        )
      }
    }
  }

  /** Values that travel with the archive but are not personal data (player and app settings). */
  suspend fun extra(name: String): String? = db.personal().get(EXTRA + name)

  suspend fun setExtra(name: String, value: String?) {
    if (value == null) db.personal().delete(EXTRA + name)
    else db.personal().put(PersonalEntity(EXTRA + name, value))
  }

  private companion object {
    const val EXTRA = "extra:"
    const val THUMBS = "thumbs"
    const val THUMBS_ROW = EXTRA + THUMBS
  }
}
