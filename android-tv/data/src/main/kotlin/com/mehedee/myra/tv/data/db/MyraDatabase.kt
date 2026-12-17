package com.mehedee.myra.tv.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * `myra.db`. Every later version adds a [Migration] to [MIGRATIONS]. There is deliberately no
 * destructive fallback: the database holds personal data.
 */
@Database(
  entities = [
    SourceEntity::class, FileEntity::class, FolderEntity::class, TitleEntity::class,
    MetadataEntity::class, HistoryEntity::class, PersonalEntity::class,
  ],
  version = 3,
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
    private val MIGRATION_1_2 =
      object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
          db.execSQL("ALTER TABLE `sources` ADD COLUMN `lastCompleteScan` INTEGER")
          db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_files_sourceId_generation_url` " +
              "ON `files` (`sourceId`, `generation`, `url`)"
          )
        }
      }

    private val MIGRATION_2_3 =
      object : Migration(2, 3) {
        override fun migrate(db: SupportSQLiteDatabase) {
          db.execSQL("ALTER TABLE `sources` ADD COLUMN `library` TEXT")
        }
      }

    val MIGRATIONS = arrayOf<Migration>(MIGRATION_1_2, MIGRATION_2_3)

    fun open(context: Context): MyraDatabase =
      Room.databaseBuilder(context.applicationContext, MyraDatabase::class.java, "myra.db")
        .addMigrations(*MIGRATIONS)
        .build()
  }
}
