package com.mehedee.myra.tv.data.db

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/* Callers keep every `IN (:list)` argument at or below [SQL_CHUNK] items. */
const val SQL_CHUNK = 500

/** The start of the cache key of a match from a TMDB list, whose details are not fetched yet. No lookup writes it. */
internal const val LIST_KEY = "list|"

private const val SUMMARY = "substr(m.cacheKey, 1, 5) = '$LIST_KEY'"

data class MetadataStamp(val titleId: String, val providerId: Int?, val voteCount: Int, val summary: Boolean)

@Dao
interface SourceDao {
  @Query("SELECT * FROM sources ORDER BY position, name") suspend fun all(): List<SourceEntity>
  @Query("SELECT * FROM sources ORDER BY position, name") fun observe(): Flow<List<SourceEntity>>
  @Query("SELECT * FROM sources WHERE id = :id") suspend fun get(id: String): SourceEntity?
  @Query("SELECT COALESCE(MAX(position), -1) + 1 FROM sources") suspend fun nextPosition(): Int
  @Insert suspend fun insert(source: SourceEntity)
  @Update suspend fun update(source: SourceEntity)
  @Query("DELETE FROM sources WHERE id = :id") suspend fun delete(id: String)
}

private const val ROW =
  """SELECT t.id AS id, COALESCE(m.title, t.name) AS name, t.year AS year, t.kind AS kind,
    m.posterPath AS posterPath,
    (SELECT f.artworkUrl FROM files f WHERE f.titleId = t.id AND f.artworkUrl IS NOT NULL LIMIT 1) AS artworkUrl,
    m.rating AS rating, t.latestAdded AS latestAdded, m.backdropPath AS backdropPath,
    m.overview AS overview, m.genres AS genres, m.language AS language, m.runtimeMinutes AS runtimeMinutes
  FROM titles t LEFT JOIN metadata m ON m.titleId = t.id """

/** A title with a TMDB match. */
data class MatchedTitle(val titleId: String, val providerId: Int)

@Dao
interface TitleDao {
  @Query("$ROW WHERE (:kind IS NULL OR t.kind = :kind) ORDER BY t.sortKey, t.id")
  fun byName(kind: String?): PagingSource<Int, TitleRow>

  @Query("$ROW WHERE (:kind IS NULL OR t.kind = :kind) ORDER BY t.latestAdded DESC, t.sortKey, t.id")
  fun byAdded(kind: String?): PagingSource<Int, TitleRow>

  @Query("$ROW WHERE (:kind IS NULL OR t.kind = :kind) ORDER BY t.year IS NULL, t.year DESC, t.sortKey, t.id")
  fun byYear(kind: String?): PagingSource<Int, TitleRow>

  @Query("$ROW WHERE (:kind IS NULL OR t.kind = :kind) ORDER BY COALESCE(m.rating, 0) DESC, t.sortKey, t.id")
  fun byRating(kind: String?): PagingSource<Int, TitleRow>

  @Query("$ROW WHERE (:kind IS NULL OR t.kind = :kind) ORDER BY t.latestAdded DESC, t.sortKey, t.id LIMIT :limit")
  fun recentlyAdded(kind: String?, limit: Int): Flow<List<TitleRow>>

  @Query("$ROW WHERE t.id IN (:ids)") suspend fun rows(ids: List<String>): List<TitleRow>

  @Query("SELECT * FROM titles WHERE id = :id") suspend fun get(id: String): TitleEntity?

  @Query("SELECT * FROM titles WHERE kind = 'series' AND id > :after ORDER BY id LIMIT :limit")
  suspend fun seriesAfter(after: String, limit: Int): List<TitleEntity>

  /** Titles with no metadata yet, with only a summary, or whose failed lookup may be tried again. */
  @Query(
    """SELECT t.id FROM titles t LEFT JOIN metadata m ON m.titleId = t.id
    WHERE m.titleId IS NULL OR (m.retryAt IS NOT NULL AND m.retryAt <= :now) OR $SUMMARY
    ORDER BY t.latestAdded DESC, t.sortKey LIMIT :limit"""
  )
  suspend fun needingMetadata(now: Long, limit: Int): List<String>

  /** Those of [ids] that a lookup is due for. */
  @Query(
    """SELECT t.id FROM titles t LEFT JOIN metadata m ON m.titleId = t.id
    WHERE t.id IN (:ids) AND (m.titleId IS NULL OR (m.retryAt IS NOT NULL AND m.retryAt <= :now)
      OR $SUMMARY)"""
  )
  suspend fun stillNeedingMetadata(ids: List<String>, now: Long): List<String>

  /** Matches from a TMDB list that wait for their details, the most voted first. */
  @Query(
    """SELECT t.id FROM titles t JOIN metadata m ON m.titleId = t.id
    WHERE $SUMMARY ORDER BY m.voteCount DESC, t.sortKey LIMIT :limit"""
  )
  suspend fun votedSummaries(limit: Int): List<String>

  /** Matched titles with no failed lookup pending, newest first: those whose details can go stale. */
  @Query(
    """SELECT t.id AS titleId, m.providerId AS providerId FROM titles t JOIN metadata m ON m.titleId = t.id
    WHERE m.providerId IS NOT NULL AND m.retryAt IS NULL AND NOT $SUMMARY ORDER BY t.latestAdded DESC, t.sortKey"""
  )
  suspend fun matched(): List<MatchedTitle>

  @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertNew(titles: List<TitleEntity>)
  @Upsert suspend fun upsert(titles: List<TitleEntity>)

  @Query(
    """UPDATE titles SET latestAdded =
    COALESCE((SELECT MAX(firstDiscovered) FROM files WHERE titleId = titles.id), 0) WHERE id IN (:ids)"""
  )
  suspend fun refreshAdded(ids: List<String>)

  @Query("DELETE FROM titles WHERE id IN (:ids) AND NOT EXISTS (SELECT 1 FROM files WHERE titleId = titles.id)")
  suspend fun deleteEmpty(ids: List<String>)

  @Query("SELECT COUNT(*) FROM titles") suspend fun count(): Int

  /**
   * The next [limit] titles after ([sortKey], [id]) in catalogue order. A keyset, not an OFFSET,
   * so every page costs the same however deep it is.
   */
  @Query(
    """SELECT t.id AS id, t.name AS name, t.year AS year, t.kind AS kind, t.sortKey AS sortKey,
    m.providerId AS providerId, m.title AS metaTitle, m.overview AS overview,
    m.posterPath AS posterPath, m.backdropPath AS backdropPath, m.rating AS rating,
    m.voteCount AS voteCount, m.releaseDate AS releaseDate, m.genres AS genres,
    m.language AS language, m.runtimeMinutes AS runtimeMinutes,
    CASE WHEN t.kind = 'series' THEN m.episodeReleaseDates END AS episodeReleaseDates
    FROM titles t LEFT JOIN metadata m ON m.titleId = t.id
    WHERE (t.sortKey, t.id) > (:sortKey, :id)
    ORDER BY t.sortKey, t.id LIMIT :limit"""
  )
  suspend fun catalogueAfter(sortKey: String, id: String, limit: Int): List<CatalogueRow>
}

@Dao
interface FileDao {
  @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(files: List<FileEntity>)

  @Query("SELECT url, firstDiscovered, titleId FROM files WHERE url IN (:urls)")
  suspend fun discovered(urls: List<String>): List<FileDiscovered>

  @Query("SELECT * FROM files WHERE url IN (:urls)") suspend fun get(urls: List<String>): List<FileEntity>
  @Query("SELECT * FROM files WHERE titleId = :titleId") suspend fun forTitle(titleId: String): List<FileEntity>

  /** The files of many titles at once, each with its playback record. */
  @Query(
    """SELECT f.titleId AS titleId, f.sourceId AS sourceId, f.name AS name, f.url AS url,
    f.relativePath AS relativePath, f.artworkUrl AS artworkUrl, f.season AS season, f.episode AS episode,
    f.size AS size, f.modified AS modified, f.firstDiscovered AS firstDiscovered,
    h.seconds AS seconds, h.duration AS duration, h.updated AS updated
    FROM files f LEFT JOIN history h ON h.fileUrl = f.url WHERE f.titleId IN (:titleIds)"""
  )
  suspend fun forTitles(titleIds: List<String>): List<CatalogueFile>

  /**
   * Keeps the files of a folder's last listing, read at generation [from] or later. Older rows had
   * already left that listing and stay stale, also when the scan that saw them go did not finish.
   */
  @Query(
    """UPDATE files SET generation = :generation
    WHERE sourceId = :sourceId AND folderUrl = :folderUrl AND generation >= :from"""
  )
  suspend fun keepFolder(sourceId: String, folderUrl: String, from: Long, generation: Long)

  @Query(
    """SELECT * FROM files WHERE sourceId = :sourceId AND generation != :generation AND url > :after
    ORDER BY url LIMIT :limit"""
  )
  suspend fun stale(sourceId: String, generation: Long, after: String, limit: Int): List<FileEntity>

  @Query("DELETE FROM files WHERE url IN (:urls)") suspend fun delete(urls: List<String>)

  @Query("SELECT titleId FROM files WHERE sourceId = :sourceId GROUP BY titleId")
  suspend fun titleIds(sourceId: String): List<String>

  @Query("DELETE FROM files WHERE sourceId = :sourceId") suspend fun deleteSource(sourceId: String)

  /** Hands the files under [prefix] to [to]; its next scan refreshes or removes them. */
  @Query(
    """UPDATE files SET sourceId = :to, generation = 0
    WHERE sourceId = :from AND substr(url, 1, length(:prefix)) = :prefix"""
  )
  suspend fun reassign(from: String, to: String, prefix: String)

  @Query("DELETE FROM files WHERE sourceId = :sourceId AND substr(url, 1, length(:prefix)) != :prefix")
  suspend fun deleteOutside(sourceId: String, prefix: String)

  @Query("SELECT COUNT(*) FROM files WHERE sourceId = :sourceId") suspend fun count(sourceId: String): Int
  @Query("SELECT COUNT(*) FROM files") suspend fun count(): Int
}

@Dao
interface FolderDao {
  @Query("SELECT * FROM folders WHERE sourceId = :sourceId AND url = :url")
  suspend fun get(sourceId: String, url: String): FolderEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(folders: List<FolderEntity>)

  @Query("SELECT url FROM folders WHERE sourceId = :sourceId AND generation != :generation")
  suspend fun stale(sourceId: String, generation: Long): List<String>

  @Query("DELETE FROM folders WHERE sourceId = :sourceId AND url IN (:urls)")
  suspend fun delete(sourceId: String, urls: List<String>)

  @Query("DELETE FROM folders WHERE sourceId = :sourceId") suspend fun deleteSource(sourceId: String)
}

@Dao
interface MetadataDao {
  @Query("SELECT * FROM metadata WHERE titleId = :titleId") suspend fun get(titleId: String): MetadataEntity?
  @Upsert suspend fun put(metadata: MetadataEntity)

  @Query("SELECT titleId FROM metadata WHERE providerId IS NULL") suspend fun unmatched(): List<String>

  /** What the bulk pass needs to know of every row, without its texts. */
  @Query("SELECT m.titleId AS titleId, m.providerId AS providerId, m.voteCount AS voteCount, $SUMMARY AS summary FROM metadata m")
  suspend fun stamps(): List<MetadataStamp>
}

data class UnfinishedRow(val fileUrl: String, val titleId: String?)

@Dao
interface HistoryDao {
  @Upsert suspend fun put(records: List<HistoryEntity>)
  @Query("SELECT * FROM history WHERE fileUrl = :url") suspend fun get(url: String): HistoryEntity?
  @Query("SELECT * FROM history WHERE fileUrl IN (:urls)") suspend fun get(urls: List<String>): List<HistoryEntity>
  @Query("SELECT * FROM history") suspend fun all(): List<HistoryEntity>
  @Query("SELECT * FROM history WHERE fileUrl > :after ORDER BY fileUrl LIMIT :limit")
  suspend fun after(after: String, limit: Int): List<HistoryEntity>
  @Query("DELETE FROM history WHERE fileUrl IN (:urls)") suspend fun delete(urls: List<String>)
  @Query("DELETE FROM history") suspend fun clear()
  @Query("SELECT COUNT(*) FROM history") suspend fun count(): Int

  @Query(
    """SELECT h.fileUrl AS fileUrl, h.seconds AS seconds, h.duration AS duration, h.updated AS updated,
    f.titleId AS titleId, f.name AS name, f.season AS season, f.episode AS episode
    FROM history h JOIN files f ON f.url = h.fileUrl ORDER BY h.updated DESC LIMIT :limit"""
  )
  suspend fun recent(limit: Int): List<HistoryFileRow>

  /** Every file stopped part way, with its title; no title when the file is on no server now. */
  @Query(
    """SELECT h.fileUrl AS fileUrl, f.titleId AS titleId FROM history h LEFT JOIN files f ON f.url = h.fileUrl
    WHERE h.seconds >= 5 AND (h.duration = 0 OR h.duration > h.seconds + 10)"""
  )
  suspend fun unfinished(): List<UnfinishedRow>

  /** The latest playback time of each title that has history, for catching edits made while the app was closed. */
  @Query(
    """SELECT f.titleId AS titleId, MAX(h.updated) AS updated
    FROM history h JOIN files f ON f.url = h.fileUrl GROUP BY f.titleId"""
  )
  suspend fun lastPlayedByTitle(): List<TitlePlayed>
}

@Dao
interface CatalogueStateDao {
  @Query("SELECT generation FROM catalogue_state WHERE id = 0") suspend fun generation(): Long?

  /** For a change that the triggers cannot see: Discovery details live in another database. */
  @Query("UPDATE catalogue_state SET generation = generation + 1 WHERE id = 0") suspend fun advance()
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
  @Query("DELETE FROM track_choices WHERE titleId = :titleId") suspend fun clear(titleId: String)
}

@Dao
interface ReleaseTracksDao {
  @Query("SELECT * FROM release_tracks") suspend fun all(): List<ReleaseTracksEntity>
  @Upsert suspend fun put(tracks: ReleaseTracksEntity)
}

@Dao
interface FranchiseDao {
  /**
   * Matched titles that a franchise could claim: those with a collection or keywords, and those whose TMDB
   * id the catalogue names. Not the whole library.
   */
  @Query(
    """SELECT t.id AS id, t.kind AS kind, m.providerId AS providerId, m.collectionId AS collectionId,
    m.collectionName AS collectionName, m.companyIds AS companyIds, m.keywordIds AS keywordIds,
    m.releaseDate AS releaseDate, m.runtimeMinutes AS runtimeMinutes, m.language AS language,
    m.title AS title, t.year AS year, m.posterPath AS posterPath, m.backdropPath AS backdropPath
    FROM titles t JOIN metadata m ON m.titleId = t.id
    WHERE m.providerId IS NOT NULL AND
      (m.collectionId IS NOT NULL OR m.keywordIds IS NOT NULL OR m.providerId IN (:explicit))"""
  )
  suspend fun facts(explicit: List<Int>): List<FranchiseFactRow>

  @Query(
    """SELECT f.titleId AS titleId, f.season AS season, f.episode AS episode, h.seconds AS seconds,
    h.duration AS duration, h.updated AS updated
    FROM files f LEFT JOIN history h ON h.fileUrl = f.url WHERE f.titleId IN (:titleIds)"""
  )
  suspend fun playRows(titleIds: List<String>): List<FranchisePlayRow>

  /**
   * A number that grows with every change to the franchise facts of a title (collection, companies, keywords)
   * and to the collections and their parts. Null when the database has no such counter.
   */
  @Query("SELECT generation FROM catalogue_state WHERE id = 1") suspend fun factsVersion(): Long?

  @Query("SELECT * FROM collections") suspend fun collections(): List<CollectionEntity>
  @Query("SELECT * FROM collections WHERE id IN (:ids)") suspend fun collections(ids: List<Int>): List<CollectionEntity>
  @Query("SELECT * FROM collection_parts ORDER BY collectionId, position") suspend fun parts(): List<CollectionPartEntity>

  @Upsert suspend fun putCollection(collection: CollectionEntity)
  @Query("DELETE FROM collection_parts WHERE collectionId = :id") suspend fun clearParts(id: Int)
  @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putParts(parts: List<CollectionPartEntity>)

  /** Matched movies without franchise facts whose retry time has passed, newest first. */
  @Query(
    """SELECT t.id AS titleId, m.providerId AS providerId, m.franchiseFailures AS failures
    FROM titles t JOIN metadata m ON m.titleId = t.id
    WHERE t.kind = 'movie' AND m.providerId IS NOT NULL AND m.franchiseAt IS NULL AND NOT $SUMMARY
      AND (m.franchiseRetryAt IS NULL OR m.franchiseRetryAt <= :now)
    ORDER BY t.latestAdded DESC, t.id LIMIT :limit"""
  )
  suspend fun due(now: Long, limit: Int): List<FranchiseDue>

  @Query(
    "SELECT COUNT(*) FROM titles t JOIN metadata m ON m.titleId = t.id " +
      "WHERE t.kind = 'movie' AND m.providerId IS NOT NULL AND m.franchiseAt IS NULL AND NOT $SUMMARY"
  )
  suspend fun dueCount(): Int

  /**
   * Stores the facts read for TMDB id [providerId], only while the row still has that id: a correction
   * that changed the match in the meantime keeps its own facts. Returns the rows changed.
   */
  @Query(
    """UPDATE metadata SET collectionId = :collectionId, collectionName = :collectionName,
    collectionPoster = :poster, collectionBackdrop = :backdrop, companyIds = :companies,
    keywordIds = :keywords, franchiseAt = :now, franchiseFailures = 0, franchiseRetryAt = NULL
    WHERE titleId = :titleId AND providerId = :providerId"""
  )
  suspend fun setFacts(
    titleId: String, providerId: Int, collectionId: Int?, collectionName: String?, poster: String?, backdrop: String?,
    companies: String?, keywords: String?, now: Long,
  ): Int

  /** Records a failed read of the facts of TMDB id [providerId]: the title is due again at [retryAt]. */
  @Query(
    """UPDATE metadata SET franchiseFailures = :failures, franchiseRetryAt = :retryAt
    WHERE titleId = :titleId AND providerId = :providerId"""
  )
  suspend fun setFactsFailure(titleId: String, providerId: Int, failures: Int, retryAt: Long): Int
}
