package com.mehedee.myra.tv.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * A directory source and its health. [scanGeneration] and [scanStarted] are set while a scan is
 * unfinished, so an interrupted scan can continue where it stopped.
 */
@Entity(tableName = "sources")
data class SourceEntity(
  @PrimaryKey val id: String,
  val name: String,
  val url: String,
  val position: Int,
  val lastScan: Long? = null,
  val lastProblem: Long? = null,
  val lastError: String? = null,
  val failedFolders: Int = 0,
  val consecutiveFailures: Int = 0,
  val scanGeneration: Long? = null,
  val scanStarted: Long? = null,
  /** When every folder was last read. [lastScan] also counts scans with failed folders. */
  val lastCompleteScan: Long? = null,
  /** The Home library this source belongs to; null takes it from the name and address. */
  val library: String? = null,
)

/** One video file. Times are epoch milliseconds. */
@Entity(
  tableName = "files",
  indices = [
    Index("sourceId", "folderUrl"), Index("titleId"), Index("firstDiscovered"),
    Index("sourceId", "generation", "url"),
  ],
)
data class FileEntity(
  @PrimaryKey val url: String,
  val sourceId: String,
  val titleId: String,
  val name: String,
  val relativePath: String,
  val folderUrl: String,
  val artworkUrl: String?,
  val season: Int?,
  val episode: Int?,
  val size: Long?,
  val modified: Long?,
  val firstDiscovered: Long,
  val generation: Long,
)

/** What a listing looked like last time, so an unchanged folder is not parsed again. */
@Entity(tableName = "folders", primaryKeys = ["sourceId", "url"])
data class FolderEntity(
  val sourceId: String,
  val url: String,
  val etag: String?,
  val lastModified: String?,
  val hash: String,
  /** JSON array of [name, url] pairs. */
  val subfolders: String,
  val generation: Long,
)

@Entity(tableName = "titles", indices = [Index("sortKey"), Index("latestAdded"), Index("kind", "sortKey")])
data class TitleEntity(
  @PrimaryKey val id: String,
  val name: String,
  val year: String?,
  /** "movie" or "series". */
  val kind: String,
  val sortKey: String,
  val latestAdded: Long,
)

/**
 * TMDB data for one title. A failed lookup is a row with [retryAt]; it keeps the data of an
 * earlier success, if there is one. Structured fields are JSON.
 */
@Entity(tableName = "metadata")
data class MetadataEntity(
  @PrimaryKey val titleId: String,
  val providerId: Int? = null,
  val title: String? = null,
  val overview: String? = null,
  val posterPath: String? = null,
  val backdropPath: String? = null,
  val rating: Double = 0.0,
  val voteCount: Int = 0,
  val releaseDate: String? = null,
  val genres: String? = null,
  val language: String? = null,
  val runtimeMinutes: Int? = null,
  val cast: String? = null,
  val trailerUrl: String? = null,
  val seasonCounts: String? = null,
  val episodes: String? = null,
  val episodeReleaseDates: String? = null,
  val cacheKey: String,
  val fetchedAt: Long,
  val retryAt: Long? = null,
)

/** Playback position, keyed by the file URL. */
@Entity(tableName = "history", indices = [Index("updated")])
data class HistoryEntity(
  @PrimaryKey val fileUrl: String,
  val seconds: Double,
  val duration: Double,
  val updated: Long,
)

/** One member of the personal data (watchlist, ratings, ...) as JSON. */
@Entity(tableName = "personal")
data class PersonalEntity(@PrimaryKey val key: String, val value: String)

/** A title as shown in a list. */
data class TitleRow(
  val id: String,
  val name: String,
  val year: String?,
  val kind: String,
  val posterPath: String?,
  val artworkUrl: String?,
  val rating: Double?,
  val latestAdded: Long,
  val backdropPath: String?,
  val overview: String?,
  /** JSON array, as stored in metadata. */
  val genres: String?,
  val language: String?,
  val runtimeMinutes: Int?,
)

data class HistoryFileRow(
  val fileUrl: String,
  val seconds: Double,
  val duration: Double,
  val updated: Long,
  val titleId: String,
  val name: String,
  val season: Int?,
  val episode: Int?,
)

data class FileDiscovered(val url: String, val firstDiscovered: Long, val titleId: String)
