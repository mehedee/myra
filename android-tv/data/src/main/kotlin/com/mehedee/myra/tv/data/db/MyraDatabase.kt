package com.mehedee.myra.tv.data.db

import androidx.room.Database
import androidx.room.RoomDatabase

/**
 * `myra.db`: personal data and settings of this TV. The library is another file, so that a new library
 * never touches this one. There is deliberately no destructive fallback.
 */
@Database(
  entities = [HistoryEntity::class, PersonalEntity::class, TrackChoiceEntity::class],
  version = 1,
  exportSchema = true,
)
abstract class MyraDatabase : RoomDatabase() {
  abstract fun history(): HistoryDao
  abstract fun personal(): PersonalDao
  abstract fun trackChoices(): TrackChoiceDao
}
