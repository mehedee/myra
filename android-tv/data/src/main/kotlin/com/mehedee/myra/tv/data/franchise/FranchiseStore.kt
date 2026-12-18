package com.mehedee.myra.tv.data.franchise

import androidx.room.withTransaction
import com.mehedee.myra.tv.core.EntertainmentPersonalData
import com.mehedee.myra.tv.core.franchise.CollectionInfo
import com.mehedee.myra.tv.core.franchise.CollectionPart
import com.mehedee.myra.tv.core.franchise.FranchiseCatalogue
import com.mehedee.myra.tv.core.franchise.FranchiseEngine
import com.mehedee.myra.tv.core.franchise.FranchiseMembership
import com.mehedee.myra.tv.core.franchise.FranchiseProgress
import com.mehedee.myra.tv.core.franchise.FranchiseSet
import com.mehedee.myra.tv.core.franchise.FranchiseTitle
import com.mehedee.myra.tv.core.franchise.PlayRow
import com.mehedee.myra.tv.data.db.CollectionEntity
import com.mehedee.myra.tv.data.db.CollectionPartEntity
import com.mehedee.myra.tv.data.db.MyraDatabase
import com.mehedee.myra.tv.data.db.SQL_CHUNK
import com.mehedee.myra.tv.data.tmdb.MetadataService
import com.mehedee.myra.tv.data.tmdb.NotIdleException
import com.mehedee.myra.tv.data.tmdb.TmdbException
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Franchise facts in the database: reads them for the engine, and fills them in the background.
 *
 * The backfill is resumable because the database is its only state: a matched movie with no
 * `franchiseAt` is due, a wanted collection with no row (or an old one) is due. A title or collection that
 * fails waits longer after every failure, so one bad item never blocks the ones behind it. It never sends a
 * request without a token, and asks [idle] before every request.
 *
 * Membership (who is in which franchise) is kept in memory while the titles and the franchise facts stay as
 * they were, so history and personal changes only lay new state over it, and the backfill's search for
 * collections to fetch reads it too.
 */
internal class FranchiseStore(
  private val db: MyraDatabase,
  private val metadata: MetadataService,
  private val clock: () -> Long,
) {
  private class Cached(
    val catalogue: FranchiseCatalogue,
    val catalogueVersion: Long,
    val factsVersion: Long,
    val membership: FranchiseMembership,
  )

  @Volatile private var cached: Cached? = null
  private val building = Mutex()

  /** How often the membership was built from the database; for tests. */
  @Volatile internal var builds = 0

  /**
   * The membership of [catalogue]: kept while the catalogue generation (titles, files, matches) and the
   * franchise facts generation (collections, companies, keywords, collection parts) are unchanged.
   */
  suspend fun membership(catalogue: FranchiseCatalogue): FranchiseMembership {
    val (catalogueVersion, factsVersion) = versions()
    fun hit() = cached?.takeIf {
      it.catalogue === catalogue && catalogueVersion >= 0 && factsVersion >= 0 &&
        it.catalogueVersion == catalogueVersion && it.factsVersion == factsVersion
    }?.membership
    hit()?.let { return it }
    return building.withLock {
      hit()?.let { return@withLock it }
      val membership = build(catalogue)
      builds++
      cached = Cached(catalogue, catalogueVersion, factsVersion, membership)
      membership
    }
  }

  private suspend fun versions(): Pair<Long, Long> =
    (runCatching { db.catalogueState().generation() }.getOrNull() ?: -1L) to
      (runCatching { db.franchises().factsVersion() }.getOrNull() ?: -1L)

  private suspend fun build(catalogue: FranchiseCatalogue): FranchiseMembership {
    val (movies, series) = FranchiseEngine.explicitIds(catalogue)
    val titles = db.franchises().facts((movies + series).toList()).map { r ->
      FranchiseTitle(
        id = r.id, series = r.kind == "series", providerId = r.providerId, collectionId = r.collectionId,
        collectionName = r.collectionName, companyIds = MetadataService.idList(r.companyIds).toSet(),
        keywordIds = MetadataService.idList(r.keywordIds).toSet(), releaseDate = r.releaseDate,
        runtimeMinutes = r.runtimeMinutes, language = r.language, title = r.title ?: r.id,
        year = r.year?.toIntOrNull(), posterPath = r.posterPath, backdropPath = r.backdropPath,
      )
    }
    val parts = db.franchises().parts().groupBy { it.collectionId }
    val collections = db.franchises().collections().filter { it.fetchedAt > 0 }.associate { c ->
      c.id to CollectionInfo(
        c.id, c.name, c.overview, c.posterPath, c.backdropPath,
        // A collection whose first fetch failed is left out above: it has no parts yet.
        parts[c.id]?.map { CollectionPart(it.tmdbId, it.title, it.releaseDate, it.language, it.posterPath) }
          ?: emptyList(),
      )
    }
    return FranchiseEngine.membership(catalogue, titles, collections)
  }

  /** Reads the personal state of the titles that matter and lays it over the membership. */
  suspend fun derive(catalogue: FranchiseCatalogue, personal: EntertainmentPersonalData): FranchiseSet {
    val membership = membership(catalogue)
    val relevant = membership.relevant
    val played = relevant.keys.chunked(SQL_CHUNK).flatMap { db.franchises().playRows(it) }.groupBy { it.titleId }
    val disliked = personal.recommendationFeedback?.disliked.orEmpty()
    val states = relevant.mapValues { (id, series) ->
      FranchiseProgress.of(
        series = series,
        marked = id in personal.watched,
        rows = played[id].orEmpty().map { PlayRow(it.season, it.episode, it.seconds, it.duration, it.updated) },
        declined = id in disliked,
      )
    }
    val today = java.time.Instant.ofEpochMilli(clock()).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString()
    return membership.apply(states, today)
  }

  /** How many matched movies still wait for their franchise facts. */
  suspend fun remaining(): Int = db.franchises().dueCount()

  /**
   * One background step: up to [limit] requests, collections first (they tell which films are missing),
   * then movies without facts, newest first. Returns the requests that stored something. A title or
   * collection that fails is given a retry time and the step goes on with the next one; it stops, storing
   * nothing more, at the first token, quota or network problem, after [FAILURE_STREAK] failures in a row,
   * and as soon as [idle] says no.
   */
  suspend fun backfill(catalogue: FranchiseCatalogue, token: String, limit: Int, idle: () -> Boolean): Int {
    if (token.isEmpty() || limit <= 0 || !idle()) return 0
    var stored = 0
    var requests = 0
    var streak = 0
    try {
      for (id in dueCollections(catalogue)) {
        if (requests >= limit || !idle()) return stored
        requests++
        if (fetchCollection(id, token, idle)) {
          stored++
          streak = 0
        } else if (++streak >= FAILURE_STREAK) return stored
      }
      for (row in db.franchises().due(clock(), (limit - requests).coerceAtLeast(0))) {
        if (!idle()) return stored
        requests++
        try {
          val facts = metadata.franchiseFacts(row.providerId, false, token, idle)
          // A correction that changed the match meanwhile keeps its own facts: the row must still have this id.
          val changed = db.franchises().setFacts(
            row.titleId, row.providerId, facts.collection?.id, facts.collection?.name, facts.collection?.posterPath,
            facts.collection?.backdropPath, MetadataService.ids(facts.companyIds), MetadataService.ids(facts.keywordIds), clock(),
          )
          if (changed > 0) stored++
          streak = 0
        } catch (error: TmdbException) {
          if (error.stopsTheStep()) throw error
          if (error.status == 404) {
            // A title that TMDB no longer knows stops being due.
            db.franchises().setFacts(row.titleId, row.providerId, null, null, null, null, null, null, clock())
          } else {
            val failures = row.failures + 1
            db.franchises().setFactsFailure(row.titleId, row.providerId, failures, clock() + retryAfter(failures))
            if (++streak >= FAILURE_STREAK) return stored
          }
        }
      }
    } catch (_: NotIdleException) {
    } catch (error: CancellationException) {
      throw error
    } catch (_: TmdbException) {
    } catch (_: IOException) {
    }
    return stored
  }

  /** A token problem or TMDB asking to slow down says nothing about one title: the whole step stops. */
  private fun TmdbException.stopsTheStep() = status == 401 || status == 403 || status == 429

  /** Collections to fetch: wanted and never fetched, or fetched long ago, whose retry time has passed. */
  suspend fun dueCollections(catalogue: FranchiseCatalogue): List<Int> {
    val wanted = membership(catalogue).wantedCollections
    val known = wanted.chunked(SQL_CHUNK).flatMap { db.franchises().collections(it) }.associateBy { it.id }
    val now = clock()
    return wanted.filter { id ->
      val row = known[id]
      row == null || ((row.retryAt == null || row.retryAt <= now) && row.fetchedAt + COLLECTION_TTL <= now)
    }
  }

  /** True when the part list was stored; false when the fetch failed and was given a retry time. */
  private suspend fun fetchCollection(id: Int, token: String, idle: () -> Boolean): Boolean {
    val now = clock()
    val response = try {
      metadata.collection(id, token, idle)
    } catch (error: TmdbException) {
      if (error.stopsTheStep()) throw error
      val old = db.franchises().collections(listOf(id)).firstOrNull()
      val failures = (old?.failures ?: 0) + 1
      val retryAt = now + retryAfter(failures)
      db.franchises().putCollection(
        old?.copy(retryAt = retryAt, failures = failures) ?: CollectionEntity(id, "", fetchedAt = 0, retryAt = retryAt, failures = failures),
      )
      return false
    }
    db.withTransaction {
      db.franchises().putCollection(
        CollectionEntity(
          id, response.name.orEmpty(), response.overview?.takeIf { it.isNotBlank() },
          MetadataService.imagePathOf(MetadataService.image("w342", response.posterPath)),
          MetadataService.imagePathOf(MetadataService.image("w1280", response.backdropPath)), now,
        ),
      )
      db.franchises().clearParts(id)
      db.franchises().putParts(
        response.parts.mapIndexed { index, part ->
          CollectionPartEntity(
            id, part.id, (part.title ?: part.name).orEmpty(), part.releaseDate?.takeIf { it.isNotBlank() },
            part.originalLanguage, MetadataService.imagePathOf(MetadataService.image("w342", part.posterPath)), index,
          )
        },
      )
    }
    return true
  }

  companion object {
    /** A fetched part list is read again after this long, so new films appear. */
    const val COLLECTION_TTL = 30L * 86_400_000

    /** After a failure: 1 hour, then 6 hours, 1 day, and 7 days from the fourth failure on. */
    val RETRY_STEPS = longArrayOf(3_600_000L, 6 * 3_600_000L, 86_400_000L, 7 * 86_400_000L)

    /** Failures in a row that end one step: TMDB is probably down, not one title. */
    const val FAILURE_STREAK = 3

    fun retryAfter(failures: Int): Long = RETRY_STEPS[(failures - 1).coerceIn(0, RETRY_STEPS.lastIndex)]
  }
}
