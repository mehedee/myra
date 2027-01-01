package com.mehedee.myra.tv.data.db

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/** SQLite's limit of bound values, with room to spare. */
internal const val SQL_CHUNK = 500

@Dao
interface HistoryDao {
  @Upsert suspend fun put(records: List<HistoryEntity>)
  @Query("SELECT * FROM history WHERE fileUrl = :url") suspend fun get(url: String): HistoryEntity?
  @Query("SELECT * FROM history WHERE fileUrl IN (:urls)") suspend fun get(urls: List<String>): List<HistoryEntity>
  @Query("DELETE FROM history WHERE fileUrl IN (:urls)") suspend fun delete(urls: List<String>)
  @Query("SELECT * FROM history ORDER BY updated DESC LIMIT :limit OFFSET :offset")
  suspend fun recent(limit: Int, offset: Int): List<HistoryEntity>
  /** Emits once, then after every change of the table. */
  @Query("SELECT COUNT(*) FROM history") fun changes(): Flow<Int>
}

@Dao
interface PersonalDao {
  @Query("SELECT * FROM personal") suspend fun all(): List<PersonalEntity>
  @Query("SELECT * FROM personal") fun observe(): Flow<List<PersonalEntity>>
  @Query("SELECT value FROM personal WHERE `key` = :key") suspend fun get(key: String): String?
  @Upsert suspend fun put(entry: PersonalEntity)
  @Query("DELETE FROM personal WHERE `key` = :key") suspend fun delete(key: String)
}

@Dao
interface TrackChoiceDao {
  @Query("SELECT * FROM track_choices WHERE titleId = :titleId") suspend fun forTitle(titleId: String): List<TrackChoiceEntity>
  @Upsert suspend fun put(choice: TrackChoiceEntity)
}
