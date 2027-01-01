package com.mehedee.myra.tv.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** Playback position, keyed by the file URL. */
@Entity(tableName = "history", indices = [Index("updated")])
data class HistoryEntity(
  @PrimaryKey val fileUrl: String,
  val seconds: Double,
  val duration: Double,
  val updated: Long,
)

/** One member of the personal data (watchlist, watched, ...) or one setting, as text. */
@Entity(tableName = "personal")
data class PersonalEntity(@PrimaryKey val key: String, val value: String)

/**
 * The audio or subtitle track that the user last picked for a title, so that other files of it (the next
 * episodes) get the same pick. [kind] 0 is audio, 1 is subtitles; [off] means "no subtitles".
 * Tracks are described, not numbered, because track numbers differ between files.
 */
@Entity(tableName = "track_choices", primaryKeys = ["titleId", "kind"])
data class TrackChoiceEntity(
  val titleId: String,
  val kind: Int,
  val off: Boolean,
  val language: String?,
  val label: String?,
  val codec: String?,
  val channels: Int?,
  val forced: Boolean,
  val updated: Long,
)
