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
    MetadataEntity::class, HistoryEntity::class, PersonalEntity::class, CatalogueStateEntity::class,
    TrackChoiceEntity::class, ReleaseTracksEntity::class, CollectionEntity::class, CollectionPartEntity::class,
  ],
  version = 8,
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
  abstract fun catalogueState(): CatalogueStateDao
  abstract fun trackChoices(): TrackChoiceDao
  abstract fun releaseTracks(): ReleaseTracksDao
  abstract fun franchises(): FranchiseDao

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

    private val MIGRATION_3_4 =
      object : Migration(3, 4) {
        override fun migrate(db: SupportSQLiteDatabase) {
          db.execSQL(
            "CREATE TABLE IF NOT EXISTS `catalogue_state` (`id` INTEGER NOT NULL, `generation` INTEGER NOT NULL, " +
              "PRIMARY KEY(`id`))"
          )
          addGeneration(db)
        }
      }

    /**
     * The year and language rules changed (for example "Blade Runner 2049" is no longer looked up as
     * the year 2049), so failed matches made under the old rules get another try once. Their retry
     * time becomes 0, which is due; the rows and any metadata they carry stay.
     */
    private val MIGRATION_4_5 =
      object : Migration(4, 5) {
        override fun migrate(db: SupportSQLiteDatabase) {
          db.execSQL("UPDATE `metadata` SET `retryAt` = 0 WHERE `retryAt` IS NOT NULL")
        }
      }

    /** The remembered audio and subtitle picks of each title. A new table; nothing else changes. */
    private val MIGRATION_5_6 =
      object : Migration(5, 6) {
        override fun migrate(db: SupportSQLiteDatabase) {
          db.execSQL(
            "CREATE TABLE IF NOT EXISTS `track_choices` (`titleId` TEXT NOT NULL, `kind` INTEGER NOT NULL, " +
              "`off` INTEGER NOT NULL, `language` TEXT, `label` TEXT, `codec` TEXT, `channels` INTEGER, " +
              "`forced` INTEGER NOT NULL, `updated` INTEGER NOT NULL, PRIMARY KEY(`titleId`, `kind`))"
          )
        }
      }

    /**
     * The languages that a player found in each release it played, so that cards show real languages
     * after the first play. A new table; nothing else changes, and the catalogue generation stays.
     */
    private val MIGRATION_6_7 =
      object : Migration(6, 7) {
        override fun migrate(db: SupportSQLiteDatabase) {
          db.execSQL(
            "CREATE TABLE IF NOT EXISTS `release_tracks` (`url` TEXT NOT NULL, `titleId` TEXT NOT NULL, " +
              "`audio` TEXT NOT NULL, `subtitles` TEXT NOT NULL, `updated` INTEGER NOT NULL, PRIMARY KEY(`url`))"
          )
        }
      }

    /**
     * Franchises: the collection, company and keyword facts of each matched title (all null until a lookup
     * or the background backfill reads them), and the collections with their parts. Nothing existing
     * changes, and the catalogue generation stays: these columns do not feed the catalogue.
     */
    private val MIGRATION_7_8 =
      object : Migration(7, 8) {
        override fun migrate(db: SupportSQLiteDatabase) {
          for (column in listOf(
            "collectionId INTEGER", "collectionName TEXT", "collectionPoster TEXT", "collectionBackdrop TEXT",
            "companyIds TEXT", "keywordIds TEXT", "franchiseAt INTEGER",
          )) db.execSQL("ALTER TABLE `metadata` ADD COLUMN $column")
          db.execSQL("CREATE INDEX IF NOT EXISTS `index_metadata_collectionId` ON `metadata` (`collectionId`)")
          db.execSQL(
            "CREATE TABLE IF NOT EXISTS `collections` (`id` INTEGER NOT NULL, `name` TEXT NOT NULL, `overview` TEXT, " +
              "`posterPath` TEXT, `backdropPath` TEXT, `fetchedAt` INTEGER NOT NULL, `retryAt` INTEGER, PRIMARY KEY(`id`))"
          )
          db.execSQL(
            "CREATE TABLE IF NOT EXISTS `collection_parts` (`collectionId` INTEGER NOT NULL, `tmdbId` INTEGER NOT NULL, " +
              "`title` TEXT NOT NULL, `releaseDate` TEXT, `language` TEXT, `posterPath` TEXT, `position` INTEGER NOT NULL, " +
              "PRIMARY KEY(`collectionId`, `tmdbId`))"
          )
          db.execSQL("CREATE INDEX IF NOT EXISTS `index_collection_parts_tmdbId` ON `collection_parts` (`tmdbId`)")
        }
      }

    val MIGRATIONS = arrayOf<Migration>(
      MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8,
    )

    /**
     * The tables whose changes make a saved catalogue out of date, and the columns of each that
     * the catalogue reads. An update that leaves them as they were, such as a scan stamping a new
     * generation on files it found unchanged, does not count.
     */
    private val WATCHED = mapOf(
      "titles" to listOf("name", "year", "kind", "sortKey", "latestAdded"),
      "files" to listOf(
        "sourceId", "titleId", "name", "relativePath", "artworkUrl", "season", "episode", "size", "modified",
        "firstDiscovered",
      ),
      "metadata" to listOf(
        "providerId", "title", "overview", "posterPath", "backdropPath", "rating", "voteCount", "releaseDate",
        "genres", "language", "runtimeMinutes", "episodeReleaseDates",
      ),
    )

    private const val ADVANCE = "UPDATE `catalogue_state` SET `generation` = `generation` + 1;"

    /**
     * The generation row and the triggers that advance it. Room does not know triggers, so a new
     * database and a migrated one both run this.
     */
    internal fun addGeneration(db: SupportSQLiteDatabase) {
      db.execSQL("INSERT OR IGNORE INTO `catalogue_state` (`id`, `generation`) VALUES (0, 1)")
      for ((table, columns) in WATCHED) {
        for (event in listOf("INSERT", "DELETE")) {
          db.execSQL(
            "CREATE TRIGGER IF NOT EXISTS `catalogue_generation_${table}_${event.lowercase()}` " +
              "AFTER $event ON `$table` BEGIN $ADVANCE END"
          )
        }
        val changed = columns.joinToString(" OR ") { "OLD.`$it` IS NOT NEW.`$it`" }
        db.execSQL(
          "CREATE TRIGGER IF NOT EXISTS `catalogue_generation_${table}_update` " +
            "AFTER UPDATE ON `$table` WHEN $changed BEGIN $ADVANCE END"
        )
      }
    }

    /** Adds the generation row and triggers to a new database; add it to any builder of this database. */
    val generationTriggers: Callback =
      object : Callback() {
        override fun onCreate(db: SupportSQLiteDatabase) = addGeneration(db)
      }

    fun open(context: Context): MyraDatabase =
      Room.databaseBuilder(context.applicationContext, MyraDatabase::class.java, "myra.db")
        .addMigrations(*MIGRATIONS)
        .addCallback(generationTriggers)
        .build()
  }
}
