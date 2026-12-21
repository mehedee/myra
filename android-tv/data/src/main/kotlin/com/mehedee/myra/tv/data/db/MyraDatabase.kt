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
  version = 10,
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
          addGeneration(db, METADATA_BEFORE_DISCOVERY)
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

    /**
     * Franchise backfill failures: a title or collection that fails to load waits longer after each failure
     * and no longer blocks the ones behind it. These columns do not feed the catalogue.
     */
    private val MIGRATION_8_9 =
      object : Migration(8, 9) {
        override fun migrate(db: SupportSQLiteDatabase) {
          db.execSQL("ALTER TABLE `metadata` ADD COLUMN `franchiseFailures` INTEGER NOT NULL DEFAULT 0")
          db.execSQL("ALTER TABLE `metadata` ADD COLUMN `franchiseRetryAt` INTEGER")
          db.execSQL("ALTER TABLE `collections` ADD COLUMN `failures` INTEGER NOT NULL DEFAULT 0")
          addFactsGeneration(db)
        }
      }

    /**
     * Discovery v2: new TMDB details, all null until a lookup reads them. Existing rows keep every
     * value. The update trigger of `metadata` is made again, so that the columns the catalogue now
     * reads also advance the generation.
     */
    private val MIGRATION_9_10 =
      object : Migration(9, 10) {
        override fun migrate(db: SupportSQLiteDatabase) {
          for (column in listOf(
            "tagline TEXT", "certification TEXT", "keywords TEXT", "directors TEXT", "castMembers TEXT",
            "trailerKey TEXT", "recommendationIds TEXT", "similarIds TEXT", "discoveryFetchedAt INTEGER",
          )) db.execSQL("ALTER TABLE `metadata` ADD COLUMN $column")
          db.execSQL("DROP TRIGGER IF EXISTS `catalogue_generation_metadata_update`")
          addGeneration(db)
        }
      }

    val MIGRATIONS = arrayOf<Migration>(
      MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8,
      MIGRATION_8_9, MIGRATION_9_10,
    )

    /** The `metadata` columns that the catalogue read up to version 9. */
    private val METADATA_BEFORE_DISCOVERY = listOf(
      "providerId", "title", "overview", "posterPath", "backdropPath", "rating", "voteCount", "releaseDate",
      "genres", "language", "runtimeMinutes", "episodeReleaseDates",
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
      "metadata" to METADATA_BEFORE_DISCOVERY +
        listOf("keywords", "directors", "castMembers", "recommendationIds", "similarIds"),
    )

    private const val ADVANCE = "UPDATE `catalogue_state` SET `generation` = `generation` + 1 WHERE `id` = 0;"
    private const val ADVANCE_FACTS = "UPDATE `catalogue_state` SET `generation` = `generation` + 1 WHERE `id` = 1;"

    /**
     * The franchise facts counter (row 1 of `catalogue_state`) and its triggers: it advances with the
     * collection, company and keyword facts of a title, and with collections and their parts, and with
     * nothing else, so a saved membership stays valid through history and personal changes.
     */
    internal fun addFactsGeneration(db: SupportSQLiteDatabase) {
      db.execSQL("INSERT OR IGNORE INTO `catalogue_state` (`id`, `generation`) VALUES (1, 1)")
      fun trigger(name: String, event: String, table: String, condition: String = "") = db.execSQL(
        "CREATE TRIGGER IF NOT EXISTS `franchise_generation_$name` AFTER $event ON `$table` $condition BEGIN $ADVANCE_FACTS END"
      )
      val facts = listOf("collectionId", "collectionName", "companyIds", "keywordIds")
      trigger("metadata_insert", "INSERT", "metadata")
      trigger("metadata_delete", "DELETE", "metadata")
      trigger("metadata_update", "UPDATE", "metadata", "WHEN " + facts.joinToString(" OR ") { "OLD.`$it` IS NOT NEW.`$it`" })
      trigger("collections_insert", "INSERT", "collections")
      trigger("collections_delete", "DELETE", "collections")
      trigger(
        "collections_update", "UPDATE", "collections",
        "WHEN " + listOf("name", "overview", "posterPath", "backdropPath", "fetchedAt").joinToString(" OR ") { "OLD.`$it` IS NOT NEW.`$it`" },
      )
      trigger("collection_parts_insert", "INSERT", "collection_parts")
      trigger("collection_parts_delete", "DELETE", "collection_parts")
    }

    /**
     * The generation row and the triggers that advance it. Room does not know triggers, so a new
     * database and a migrated one both run this.
     */
    internal fun addGeneration(db: SupportSQLiteDatabase, metadataColumns: List<String>? = null) {
      db.execSQL("INSERT OR IGNORE INTO `catalogue_state` (`id`, `generation`) VALUES (0, 1)")
      for ((table, watched) in WATCHED) {
        // A migration from before a column existed must not name it in a trigger.
        val columns = metadataColumns?.takeIf { table == "metadata" } ?: watched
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
        override fun onCreate(db: SupportSQLiteDatabase) {
          addGeneration(db)
          addFactsGeneration(db)
        }
      }

    fun open(context: Context): MyraDatabase =
      Room.databaseBuilder(context.applicationContext, MyraDatabase::class.java, "myra.db")
        .addMigrations(*MIGRATIONS)
        .addCallback(generationTriggers)
        .build()
  }
}
