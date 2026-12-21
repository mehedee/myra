package com.mehedee.myra.tv.data.db

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert

/**
 * The Discovery v2 TMDB details of one title, next to its `metadata` row in `myra.db`. It applies
 * only while that row still has the same [providerId].
 */
@Entity(tableName = "discovery")
data class DiscoveryEntity(
  @PrimaryKey val titleId: String,
  val providerId: Int,
  val tagline: String? = null,
  val certification: String? = null,
  /** JSON arrays. */
  val keywords: String? = null,
  val directors: String? = null,
  val castMembers: String? = null,
  val trailerKey: String? = null,
  /** TMDB ids as "1,2,3". */
  val recommendationIds: String? = null,
  val similarIds: String? = null,
  /** When these details were fetched, for their freshness. */
  val fetchedAt: Long,
)

/** What says whether the details of a title are due again. */
data class DiscoveryStamp(val titleId: String, val providerId: Int, val fetchedAt: Long)

@Dao
interface DiscoveryDao {
  @Query("SELECT * FROM discovery WHERE titleId = :titleId") suspend fun get(titleId: String): DiscoveryEntity?
  @Query("SELECT * FROM discovery WHERE titleId IN (:titleIds)") suspend fun get(titleIds: List<String>): List<DiscoveryEntity>
  @Query("SELECT titleId, providerId, fetchedAt FROM discovery") suspend fun stamps(): List<DiscoveryStamp>
  @Upsert suspend fun put(details: DiscoveryEntity)
}

/**
 * `myra-discovery.db`. It is apart from `myra.db` so that the schema of `myra.db` does not change:
 * an older build can be installed over this one, and it never opens this file. Everything here can
 * be fetched again, so a downgrade of this file itself may drop it.
 */
@Database(entities = [DiscoveryEntity::class], version = 1, exportSchema = true)
abstract class DiscoveryDatabase : RoomDatabase() {
  abstract fun discovery(): DiscoveryDao

  companion object {
    fun open(context: Context): DiscoveryDatabase =
      Room.databaseBuilder(context.applicationContext, DiscoveryDatabase::class.java, "myra-discovery.db")
        .fallbackToDestructiveMigrationOnDowngrade()
        .build()
  }
}
