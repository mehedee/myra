package com.mehedee.myra.tv.data.tmdb

import androidx.room.withTransaction
import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.core.Metadata
import com.mehedee.myra.tv.core.Title
import com.mehedee.myra.tv.data.PersonalStore
import com.mehedee.myra.tv.data.dataJson
import com.mehedee.myra.tv.data.db.LIST_KEY
import com.mehedee.myra.tv.data.db.MetadataEntity
import com.mehedee.myra.tv.data.db.MyraDatabase
import kotlinx.serialization.Serializable

/** What is left of the bulk pass after a step. */
enum class BulkStep {
  /** The pass is done, not due, or cannot run now. */
  NONE,
  /** The most voted films and series are still being read. */
  POPULAR,
  /** Only the lists by language are left. */
  LANGUAGES,
}

/**
 * Makes most titles known in minutes: it reads TMDB's lists of films and series, 20 entries per
 * request, and matches them on the device ([BulkIndex]). A request names a list and a page, never
 * anything of the library.
 *
 * A match is stored as an ordinary metadata row without runtime, cast or franchise facts, marked in its
 * cache key ([isSummary]). The normal lookup fetches the rest later by the known id. Pages are written
 * [FLUSH_PAGES] at a time together with the place reached, so a restart goes on from there.
 */
internal class BulkPass(
  private val client: TmdbClient,
  private val db: MyraDatabase,
  private val personal: PersonalStore,
  private val clock: () -> Long,
  private val eachTitle: suspend (suspend (List<Title>) -> Unit) -> Unit,
) {
  private class Walk(val kind: Kind, val language: String?)

  /** [page] is the last page read of the list [walk]; [misses] counts the pages in a row without a library name. */
  @Serializable
  private data class Place(
    val walk: Int = 0, val page: Int = 0, val misses: Int = 0, val finishedAt: Long? = null, val titles: Int = 0,
  )

  private var index: BulkIndex? = null
  private var genres: Map<Kind, Map<Int, String>>? = null

  private suspend fun place(): Place =
    personal.extra(PLACE)?.let { runCatching { dataJson.decodeFromString(Place.serializer(), it) }.getOrNull() } ?: Place()

  private suspend fun save(place: Place) = personal.setExtra(PLACE, dataJson.encodeToString(Place.serializer(), place))

  /** A pass is under way, was never made, is a month old, or many titles came since. */
  suspend fun isDue(): Boolean {
    val place = place()
    val finished = place.finishedAt ?: return db.titles().count() > 0
    return clock() - finished >= REPEAT || db.titles().count() - place.titles >= NEW_TITLES
  }

  /** Reads up to [pages] pages. Throws like [TmdbClient.get]; what was not written is read again. */
  suspend fun step(token: String, pages: Int, idle: () -> Boolean): BulkStep {
    var place = place().let { if (it.finishedAt == null) it else Place() }
    var done = false
    try {
      val names = index ?: buildIndex(idle).also { index = it }
      val changes = LinkedHashMap<String, BulkChange>()
      // Nothing to match. Under way it goes on, since a later entry may still take a match back.
      if (place == Place() && names.open == 0) place = place.copy(walk = WALKS.size)
      var read = 0
      while (read < pages && place.walk < WALKS.size) {
        val lists = genres ?: genreLists(token, idle).also { genres = it }
        val walk = WALKS[place.walk]
        val answer = page(walk, place.page + 1, token, idle)
        var known = false
        for (item in answer?.results.orEmpty()) {
          val (found, here) = names.offer(item, walk.kind)
          known = known || here
          for (change in found) changes[change.titleId] = change
        }
        val at = place.page + 1
        val misses = if (known) 0 else place.misses + 1
        val ended = answer == null || at >= minOf(answer.totalPages, LAST_PAGE) || misses >= MISSES
        place = if (ended) Place(place.walk + 1) else place.copy(page = at, misses = misses)
        if (++read % FLUSH_PAGES == 0) names.close(write(changes, place, lists, idle))
      }
      if (place.walk >= WALKS.size) place = Place(finishedAt = clock(), titles = db.titles().count())
      write(changes, place, genres.orEmpty(), idle)
      done = true
    } finally {
      // Names that were matched but not written, and names from before a scan, must not stay.
      if (!done || place.finishedAt != null) index = null
    }
    return when {
      place.finishedAt != null -> BulkStep.NONE
      WALKS[place.walk].language == null -> BulkStep.POPULAR
      else -> BulkStep.LANGUAGES
    }
  }

  private suspend fun buildIndex(idle: () -> Boolean): BulkIndex {
    val result = BulkIndex()
    val rows = db.metadata().stamps().associateBy { it.titleId }
    val corrections = personal.load().matchCorrections
    eachTitle { batch ->
      if (!idle()) throw NotIdleException()
      for (title in batch) {
        val row = rows[title.id]
        val state = when {
          title.versions.any { it.id in corrections } -> BulkIndex.State.CLOSED
          row == null -> BulkIndex.State.OPEN
          row.summary -> BulkIndex.State.MATCHED
          else -> BulkIndex.State.CLOSED
        }
        result.add(title, state, row?.providerId ?: 0, row?.voteCount ?: 0)
      }
    }
    return result
  }

  /** Null when TMDB has no such page: the list ends here. */
  private suspend fun page(walk: Walk, number: Int, token: String, idle: () -> Boolean): ListResponse? {
    val query = LinkedHashMap<String, String>()
    query["sort_by"] = "vote_count.desc"
    query["include_adult"] = "false"
    walk.language?.let { query["with_original_language"] = it }
    query["page"] = "$number"
    return try {
      client.get("discover/${category(walk.kind)}", token, ListResponse.serializer(), query, idle)
    } catch (error: TmdbException) {
      if (error.status in 400..499 && error.status != 401 && error.status != 429) null else throw error
    }
  }

  private suspend fun genreLists(token: String, idle: () -> Boolean) = listOf(Kind.MOVIE, Kind.SERIES).associateWith { kind ->
    client.get("genre/${category(kind)}/list", token, GenreList.serializer(), idle = idle)
      .genres.mapNotNull { genre -> genre.name?.let { genre.id to it } }.toMap()
  }

  private fun category(kind: Kind) = if (kind == Kind.MOVIE) "movie" else "tv"

  /**
   * Writes [changes] and the [place] reached in one transaction, and forgets the changes. Returns the
   * titles that another lookup had already answered.
   */
  private suspend fun write(
    changes: MutableMap<String, BulkChange>, place: Place, genres: Map<Kind, Map<Int, String>>, idle: () -> Boolean,
  ): Set<String> {
    if (!idle()) throw NotIdleException()
    val answered = HashSet<String>()
    db.withTransaction {
      val corrections = personal.load().matchCorrections
      val now = clock()
      for (chunk in changes.values.chunked(ROWS)) {
        val files = db.files().forTitles(chunk.map { it.titleId }).groupBy { it.titleId }
        for (change in chunk) {
          val row = db.metadata().get(change.titleId)
          val own = files[change.titleId] ?: continue
          val mine = row == null || row.isSummary ||
            // The details that a lookup added to the match that is now taken back.
            (change is BulkChange.Ambiguous && row.providerId == change.providerId)
          if (!mine || own.any { it.url in corrections }) {
            answered += change.titleId
            continue
          }
          val key = Title.metadataCacheKey(change.titleId, own.map { it.season to it.episode })
          db.metadata().put(
            when (change) {
              is BulkChange.Match -> MetadataService.entity(change.titleId, LIST_KEY + key, metadata(change, genres[change.kind].orEmpty()), now)
              // What the search for this name would record. It asks again after its usual time.
              is BulkChange.Ambiguous -> MetadataEntity(change.titleId, cacheKey = key, fetchedAt = now, retryAt = now + MetadataService.AMBIGUOUS_RETRY)
            },
          )
        }
      }
      save(place)
    }
    changes.clear()
    return answered
  }

  private fun metadata(match: BulkChange.Match, genres: Map<Int, String>): Metadata {
    val item = match.item
    return Metadata(
      providerId = item.id,
      title = item.title ?: item.name.orEmpty(),
      overview = item.overview.orEmpty(),
      posterUrl = MetadataService.image("w342", item.posterPath),
      rating = item.voteAverage ?: 0.0,
      voteCount = item.voteCount ?: 0,
      releaseDate = item.releaseDate ?: item.firstAirDate,
      genres = item.genreIds.orEmpty().mapNotNull(genres::get),
      language = item.originalLanguage.orEmpty(),
      backdropUrl = MetadataService.image("w1280", item.backdropPath),
    )
  }

  companion object {
    private const val PLACE = "tv.bulk.place"
    /** TMDB serves no page after this one. */
    const val LAST_PAGE = 500
    /** Pages in a row without any name of the library that end a list. */
    const val MISSES = 15
    const val FLUSH_PAGES = 10
    private const val ROWS = 200
    private const val REPEAT = 30 * 86_400_000L
    /** This many more titles than after the last pass start a new one. */
    const val NEW_TITLES = 300
    /** The languages whose films and series have too few votes for the general lists. */
    val LANGUAGES = listOf("hi", "ta", "te", "ml", "bn", "ko", "ja")
    private val WALKS = (listOf(null) + LANGUAGES).flatMap { listOf(Walk(Kind.MOVIE, it), Walk(Kind.SERIES, it)) }
  }
}

/**
 * A match from a TMDB list: the summary is known, the details are not. Its key never equals the key of a
 * lookup, so the next lookup of the title fetches the details, by the id that the row holds.
 */
internal val MetadataEntity.isSummary: Boolean get() = cacheKey.startsWith(LIST_KEY)
