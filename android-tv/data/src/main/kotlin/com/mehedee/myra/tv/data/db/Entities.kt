package com.mehedee.myra.tv.data.db

import androidx.room.ColumnInfo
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
@Entity(tableName = "metadata", indices = [Index("collectionId")])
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
  /** TMDB collection of a movie, for franchises. */
  val collectionId: Int? = null,
  val collectionName: String? = null,
  val collectionPoster: String? = null,
  val collectionBackdrop: String? = null,
  /** Production company and keyword ids as "1,2,3"; null when there are none. */
  val companyIds: String? = null,
  val keywordIds: String? = null,
  /** When the franchise facts were stored; null until a lookup or the backfill read them. */
  val franchiseAt: Long? = null,
  /** The backfill failed to read the facts this many times in a row, and waits until [franchiseRetryAt]. */
  @ColumnInfo(defaultValue = "0") val franchiseFailures: Int = 0,
  val franchiseRetryAt: Long? = null,
  val tagline: String? = null,
  val certification: String? = null,
  /** JSON arrays of Discovery v2. All these are null in a row written before them. */
  val keywords: String? = null,
  val directors: String? = null,
  val castMembers: String? = null,
  val trailerKey: String? = null,
  /** TMDB ids as "1,2,3". */
  val recommendationIds: String? = null,
  val similarIds: String? = null,
  /** When the Discovery v2 details were fetched; null asks for them again in the background. */
  val discoveryFetchedAt: Long? = null,
)

/** A TMDB collection and when its part list was fetched. A failed fetch keeps [retryAt] and the old parts. */
@Entity(tableName = "collections")
data class CollectionEntity(
  @PrimaryKey val id: Int,
  val name: String,
  val overview: String? = null,
  val posterPath: String? = null,
  val backdropPath: String? = null,
  val fetchedAt: Long,
  val retryAt: Long? = null,
  /** Fetches that failed in a row; the retry time grows with it. */
  @ColumnInfo(defaultValue = "0") val failures: Int = 0,
)

/** One part of a collection, in TMDB's order. Includes films that are not on the servers. */
@Entity(tableName = "collection_parts", primaryKeys = ["collectionId", "tmdbId"], indices = [Index("tmdbId")])
data class CollectionPartEntity(
  val collectionId: Int,
  val tmdbId: Int,
  val title: String,
  val releaseDate: String? = null,
  val language: String? = null,
  val posterPath: String? = null,
  val position: Int,
)

/** A title with the facts that membership needs and none of the large JSON columns. */
data class FranchiseFactRow(
  val id: String,
  val kind: String,
  val providerId: Int,
  val collectionId: Int?,
  val collectionName: String?,
  val companyIds: String?,
  val keywordIds: String?,
  val releaseDate: String?,
  val runtimeMinutes: Int?,
  val language: String?,
  val title: String?,
  val year: String?,
  val posterPath: String?,
  val backdropPath: String?,
)

/** A matched movie that still lacks franchise facts. */
data class FranchiseDue(val titleId: String, val providerId: Int, val failures: Int = 0)

/** A file with its playback row, for the watched state of franchise titles. */
data class FranchisePlayRow(
  val titleId: String,
  val season: Int?,
  val episode: Int?,
  val seconds: Double?,
  val duration: Double?,
  val updated: Long?,
)

/**
 * One row, id 0. Database triggers add one to [generation] after every change to titles, files or
 * metadata, so a catalogue saved with one generation is known to be current when the number is
 * unchanged. Playback history does not count: the catalogue patches that itself.
 */
@Entity(tableName = "catalogue_state")
data class CatalogueStateEntity(@PrimaryKey val id: Int = 0, val generation: Long)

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

data class TitlePlayed(val titleId: String, val updated: Long)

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

/**
 * The audio or subtitle track that the user last picked for a title, so that other files of it (the next
 * episodes) get the same pick. [kind] 0 is audio, 1 is subtitles; [off] means "no subtitles".
 * Tracks are described, not numbered, because track numbers differ between files. This is personal
 * data on this device: updates keep it and the library scan never touches it.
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

/**
 * The audio and subtitle languages that a player found in one release after it played, as two letter
 * codes joined by commas ("en,hi"). One row for each file URL. This device only: not part of an export.
 */
@Entity(tableName = "release_tracks")
data class ReleaseTracksEntity(
  @PrimaryKey val url: String,
  val titleId: String,
  val audio: String,
  val subtitles: String,
  val updated: Long,
)

/** A title with the TMDB columns the catalogue needs and none of the large JSON ones. */
data class CatalogueRow(
  val id: String,
  val name: String,
  val year: String?,
  val kind: String,
  val sortKey: String,
  val providerId: Int?,
  val metaTitle: String?,
  val overview: String?,
  val posterPath: String?,
  val backdropPath: String?,
  val rating: Double?,
  val voteCount: Int?,
  val releaseDate: String?,
  /** JSON array. */
  val genres: String?,
  val language: String?,
  val runtimeMinutes: Int?,
  /** JSON object; read for series only. */
  val episodeReleaseDates: String?,
  val keywords: String? = null,
  val directors: String? = null,
  val castMembers: String? = null,
  val recommendationIds: String? = null,
  val similarIds: String? = null,
)

/** A file with its playback record, for building a title's versions. */
data class CatalogueFile(
  val titleId: String,
  val sourceId: String,
  val name: String,
  val url: String,
  val relativePath: String,
  val artworkUrl: String?,
  val season: Int?,
  val episode: Int?,
  val size: Long?,
  val modified: Long?,
  val firstDiscovered: Long,
  val seconds: Double?,
  val duration: Double?,
  val updated: Long?,
)
