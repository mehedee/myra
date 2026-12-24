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
import java.io.File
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
 * A match is stored only when it is settled: the lists run by votes, so once every list left has passed
 * below a tenth of an entry's votes, no rival of it can come. The language lists hold a part of the same
 * catalogue, so they can add only entries below the votes that the popular list reached.
 *
 * It is an ordinary metadata row without runtime, cast or franchise facts, marked in its cache key
 * ([isSummary]). The normal lookup fetches the rest later by the known id. Every [FLUSH_PAGES] pages
 * the settled matches are written, then the entries that fit a library title and the places reached go to
 * [journal]. A restart reads them again and goes on from there; a page that is read twice does no harm.
 */
internal class BulkPass(
  private val client: TmdbClient,
  private val db: MyraDatabase,
  private val personal: PersonalStore,
  private val journal: File,
  private val clock: () -> Long,
  private val eachTitle: suspend (suspend (List<Title>) -> Unit) -> Unit,
) {
  private class Walk(val kind: Kind, val language: String?)

  /**
   * How far a list was read. [misses] counts the pages in a row without a library name. [votes] is the most
   * that an entry not read yet can have, -1 when there is none.
   */
  @Serializable
  private data class Cursor(val page: Int = 0, val misses: Int = 0, val votes: Int = Int.MAX_VALUE, val ended: Boolean = false)

  /** The last complete pass; [finishedAt] is null before the first and while one is under way. */
  @Serializable private data class Finished(val finishedAt: Long? = null, val titles: Int = 0)

  @Serializable private data class Seen(val series: Boolean, val item: ListItem)

  /** One line of the journal. [cursors] follow [WALKS]. */
  @Serializable private data class Batch(val cursors: List<Cursor>, val seen: List<Seen>)

  private class Run(val index: BulkIndex, var cursors: List<Cursor>)

  private var run: Run? = null
  private var genres: Map<Kind, Map<Int, String>>? = null

  private suspend fun finished(): Finished =
    personal.extra(PLACE)?.let { runCatching { dataJson.decodeFromString(Finished.serializer(), it) }.getOrNull() } ?: Finished()

  private suspend fun save(finished: Finished) =
    personal.setExtra(PLACE, dataJson.encodeToString(Finished.serializer(), finished))

  /** A pass is under way, was never made, is a month old, or many titles came since. */
  suspend fun isDue(): Boolean {
    val last = finished()
    val time = last.finishedAt ?: return db.titles().count() > 0
    return clock() - time >= REPEAT || db.titles().count() - last.titles >= NEW_TITLES
  }

  /** Reads up to [pages] pages. Throws like [TmdbClient.get]; what was not written is read again. */
  suspend fun step(token: String, pages: Int, idle: () -> Boolean): BulkStep {
    if (finished().finishedAt != null) {
      // A new pass. The journal goes first: without it, a pass that is under way starts at the first page.
      journal.delete()
      run = null
      save(Finished())
    }
    var done = false
    try {
      val current = run ?: start(idle).also { run = it }
      if (current.cursors.all { it == Cursor() } && current.index.open == 0) {
        current.cursors = current.cursors.map { it.copy(ended = true) }
      }
      val seen = ArrayList<Seen>()
      suspend fun flush() {
        val settled = listOf(Kind.MOVIE, Kind.SERIES).flatMap { current.index.settle(it, unseen(it, current.cursors)) }
        if (settled.isNotEmpty()) write(settled, genres ?: genreLists(token, idle).also { genres = it }, idle)
        journal.append(Batch(current.cursors, seen))
        seen.clear()
      }
      var read = 0
      while (read < pages) {
        val at = next(current.cursors) ?: break
        if (genres == null) genres = genreLists(token, idle)
        val walk = WALKS[at]
        val cursor = current.cursors[at]
        val page = cursor.page + 1
        val answer = page(walk, page, token, idle)
        val items = answer?.results.orEmpty()
        var known = false
        for (item in items) {
          val hit = current.index.offer(item, walk.kind)
          if (hit != BulkIndex.Hit.NONE) known = true
          if (hit == BulkIndex.Hit.OPEN) seen += Seen(walk.kind == Kind.SERIES, item)
        }
        val misses = if (known) 0 else cursor.misses + 1
        val complete = answer != null && page >= answer.totalPages
        val votes = if (complete) -1 else minOf(cursor.votes, items.minOfOrNull { it.voteCount ?: 0 } ?: Int.MAX_VALUE)
        val ended = answer == null || complete || page >= LAST_PAGE || misses >= MISSES
        current.cursors = current.cursors.toMutableList().also { it[at] = Cursor(page, misses, votes, ended) }
        if (++read % FLUSH_PAGES == 0) flush()
      }
      flush()
      done = true
      val left = next(current.cursors)
      if (left == null) {
        save(Finished(clock(), db.titles().count()))
        journal.delete()
        run = null
        return BulkStep.NONE
      }
      return if (WALKS[left].language == null) BulkStep.POPULAR else BulkStep.LANGUAGES
    } finally {
      // Titles that were settled but not written must not stay settled.
      if (!done) run = null
    }
  }

  /**
   * The list to read next: the popular ones, then always the language list with the most votes left, since
   * that one keeps the most matches open. Null when all are read.
   */
  private fun next(cursors: List<Cursor>): Int? {
    val left = WALKS.indices.filter { !cursors[it].ended }
    return left.firstOrNull { WALKS[it].language == null } ?: left.maxByOrNull { cursors[it].votes }
  }

  /** The most votes that an entry of [kind] not seen yet can have in the lists left; -1 for none. */
  private fun unseen(kind: Kind, cursors: List<Cursor>): Int {
    val popular = cursors[WALKS.indexOfFirst { it.kind == kind && it.language == null }].votes
    return WALKS.indices.filter { WALKS[it].kind == kind && !cursors[it].ended }.maxOfOrNull { minOf(popular, cursors[it].votes) } ?: -1
  }

  /** The names of the library, with what the journal of this pass holds. */
  private suspend fun start(idle: () -> Boolean): Run {
    val index = BulkIndex()
    val known = db.metadata().titleIds().toHashSet()
    val corrections = personal.load().matchCorrections
    eachTitle { batch ->
      if (!idle()) throw NotIdleException()
      for (title in batch) index.add(title, open = title.id !in known && title.versions.none { it.id in corrections })
    }
    var cursors = List(WALKS.size) { Cursor() }
    if (journal.exists()) journal.useLines { lines ->
      for (line in lines) {
        // A line that was cut off counts for nothing: its pages are read again.
        val batch = runCatching { dataJson.decodeFromString(Batch.serializer(), line) }.getOrNull() ?: continue
        if (batch.cursors.size != WALKS.size) continue
        batch.seen.forEach { index.offer(it.item, if (it.series) Kind.SERIES else Kind.MOVIE) }
        cursors = batch.cursors
      }
    }
    return Run(index, cursors)
  }

  /** The line break in front parts it from a line that was cut off. */
  private fun File.append(batch: Batch) = appendText("\n" + dataJson.encodeToString(Batch.serializer(), batch) + "\n")

  /** Null when TMDB has no such page: the list ends here. */
  private suspend fun page(walk: Walk, number: Int, token: String, idle: () -> Boolean): ListResponse? {
    val query = LinkedHashMap<String, String>()
    query["sort_by"] = "vote_count.desc"
    query["include_adult"] = "false"
    walk.language?.let { query["with_original_language"] = it }
    query["page"] = "$number"
    return try {
      client.get("discover/${category(walk.kind)}", token, ListResponse.serializer(), query, idle, automatic = true)
    } catch (error: TmdbException) {
      if (error.status in 400..499 && error.status != 401 && error.status != 429) null else throw error
    }
  }

  private suspend fun genreLists(token: String, idle: () -> Boolean) = listOf(Kind.MOVIE, Kind.SERIES).associateWith { kind ->
    client.get("genre/${category(kind)}/list", token, GenreList.serializer(), idle = idle, automatic = true)
      .genres.mapNotNull { genre -> genre.name?.let { genre.id to it } }.toMap()
  }

  private fun category(kind: Kind) = if (kind == Kind.MOVIE) "movie" else "tv"

  /** Writes settled titles. A title that has a row or a correction by now keeps it. */
  private suspend fun write(changes: List<BulkChange>, genres: Map<Kind, Map<Int, String>>, idle: () -> Boolean) {
    for (chunk in changes.chunked(ROWS)) {
      if (!idle()) throw NotIdleException()
      db.withTransaction {
        val corrections = personal.load().matchCorrections
        val now = clock()
        val files = db.files().forTitles(chunk.map { it.titleId }).groupBy { it.titleId }
        for (change in chunk) {
          val own = files[change.titleId] ?: continue
          if (db.metadata().get(change.titleId) != null || own.any { it.url in corrections }) continue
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
    }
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
