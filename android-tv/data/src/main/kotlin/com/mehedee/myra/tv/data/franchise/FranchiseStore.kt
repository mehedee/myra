package com.mehedee.myra.tv.data.franchise

import androidx.room.withTransaction
import com.mehedee.myra.tv.core.EntertainmentPersonalData
import com.mehedee.myra.tv.core.franchise.CollectionInfo
import com.mehedee.myra.tv.core.franchise.CollectionPart
import com.mehedee.myra.tv.core.franchise.FranchiseCatalogue
import com.mehedee.myra.tv.core.franchise.FranchiseEngine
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

/**
 * Franchise facts in the database: reads them for the engine, and fills them in the background.
 *
 * The backfill is resumable because the database is its only state: a matched movie with no
 * `franchiseAt` is due, a wanted collection with no row (or an old one) is due. It never sends a request
 * without a token, and asks [idle] before every request.
 */
internal class FranchiseStore(
  private val db: MyraDatabase,
  private val metadata: MetadataService,
  private val clock: () -> Long,
) {
  /** Reads the titles, collections and personal state and derives the franchises. */
  suspend fun derive(catalogue: FranchiseCatalogue, personal: EntertainmentPersonalData): FranchiseSet {
    val (movies, series) = FranchiseEngine.explicitIds(catalogue)
    val rows = db.franchises().facts((movies + series).toList())
    val titles = rows.map { r ->
      FranchiseTitle(
        id = r.id, series = r.kind == "series", providerId = r.providerId, collectionId = r.collectionId,
        collectionName = r.collectionName, companyIds = MetadataService.idList(r.companyIds).toSet(),
        keywordIds = MetadataService.idList(r.keywordIds).toSet(), releaseDate = r.releaseDate,
        runtimeMinutes = r.runtimeMinutes, language = r.language, title = r.title ?: r.id,
        year = r.year?.toIntOrNull(), posterPath = r.posterPath, backdropPath = r.backdropPath,
      )
    }
    val relevant = FranchiseEngine.relevant(catalogue, titles).toList()
    val played = relevant.chunked(SQL_CHUNK).flatMap { db.franchises().playRows(it) }.groupBy { it.titleId }
    val disliked = personal.recommendationFeedback?.disliked.orEmpty()
    val kinds = titles.associate { it.id to it.series }
    val states = relevant.associateWith { id ->
      FranchiseProgress.of(
        series = kinds[id] == true,
        marked = id in personal.watched,
        rows = played[id].orEmpty().map { PlayRow(it.season, it.episode, it.seconds, it.duration, it.updated) },
        declined = id in disliked,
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
    val today = java.time.Instant.ofEpochMilli(clock()).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString()
    return FranchiseEngine.derive(catalogue, titles, collections, states, today)
  }

  /** How many matched movies still wait for their franchise facts. */
  suspend fun remaining(): Int = db.franchises().dueCount()

  /**
   * One background step: up to [limit] requests, collections first (they tell which films are missing),
   * then movies without facts, newest first. Returns the requests that stored something. Stops, storing
   * nothing more, at the first token, quota or network problem and as soon as [idle] says no.
   */
  suspend fun backfill(catalogue: FranchiseCatalogue, token: String, limit: Int, idle: () -> Boolean): Int {
    if (token.isEmpty() || limit <= 0 || !idle()) return 0
    var done = 0
    try {
      for (id in dueCollections(catalogue)) {
        if (done >= limit) return done
        if (!fetchCollection(id, token, idle)) return done
        done++
      }
      for (row in db.franchises().due(limit - done)) {
        if (!idle()) return done
        val facts = try {
          metadata.franchiseFacts(row.providerId, false, token, idle)
        } catch (error: TmdbException) {
          // A title that TMDB no longer knows stops being due; anything else says nothing about it.
          if (error.status != 404) return done
          db.franchises().setFacts(row.titleId, null, null, null, null, null, null, clock())
          continue
        }
        db.franchises().setFacts(
          row.titleId, facts.collection?.id, facts.collection?.name, facts.collection?.posterPath,
          facts.collection?.backdropPath, MetadataService.ids(facts.companyIds), MetadataService.ids(facts.keywordIds), clock(),
        )
        done++
      }
    } catch (_: NotIdleException) {
    } catch (error: CancellationException) {
      throw error
    } catch (_: TmdbException) {
    } catch (_: IOException) {
    }
    return done
  }

  /** Collections to fetch: wanted and never fetched, or fetched long ago, whose retry time has passed. */
  suspend fun dueCollections(catalogue: FranchiseCatalogue): List<Int> {
    val (movies, series) = FranchiseEngine.explicitIds(catalogue)
    val titles = db.franchises().facts((movies + series).toList()).map {
      FranchiseTitle(
        it.id, it.kind == "series", it.providerId, it.collectionId, it.collectionName,
        MetadataService.idList(it.companyIds).toSet(), MetadataService.idList(it.keywordIds).toSet(),
        runtimeMinutes = it.runtimeMinutes,
      )
    }
    val wanted = FranchiseEngine.wantedCollections(catalogue, titles)
    val known = wanted.chunked(SQL_CHUNK).flatMap { db.franchises().collections(it) }.associateBy { it.id }
    val now = clock()
    return wanted.filter { id ->
      val row = known[id]
      row == null || ((row.retryAt == null || row.retryAt <= now) && row.fetchedAt + COLLECTION_TTL <= now)
    }
  }

  private suspend fun fetchCollection(id: Int, token: String, idle: () -> Boolean): Boolean {
    val now = clock()
    val response = try {
      metadata.collection(id, token, idle)
    } catch (error: TmdbException) {
      if (error.status != 404) return false
      val old = db.franchises().collections(listOf(id)).firstOrNull()
      db.franchises().putCollection(old?.copy(retryAt = now + FAILURE_RETRY) ?: CollectionEntity(id, "", fetchedAt = 0, retryAt = now + FAILURE_RETRY))
      return true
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
    const val FAILURE_RETRY = 86_400_000L
  }
}
