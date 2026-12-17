package com.mehedee.myra.tv.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration

/**
 * `myra.db`. Every later version adds a [Migration] to [MIGRATIONS]. There is deliberately no
 * destructive fallback: the database holds personal data.
 */
@Database(
  entities = [
    SourceEntity::class, FileEntity::class, FolderEntity::class, TitleEntity::class,
    MetadataEntity::class, HistoryEntity::class, PersonalEntity::class,
  ],
  version = 1,
  exportSchema = true,
)
abstract class MyraDatabase : RoomDatabase() {
  abstract fun sources(): SourceDao
  abstract fun titles(): TitleDao
  abstract fun files(): FileDao
  abstract fun folders(): FolderDao
  abstract fun metadata(): MetadataDao
  abstract fun history(): HistoryDao
  abstract fun personal(): PersonalDao

  companion object {
    val MIGRATIONS = arrayOf<Migration>()

    fun open(context: Context): MyraDatabase =
      Room.databaseBuilder(context.applicationContext, MyraDatabase::class.java, "myra.db")
        .addMigrations(*MIGRATIONS)
        .build()
  }
}
