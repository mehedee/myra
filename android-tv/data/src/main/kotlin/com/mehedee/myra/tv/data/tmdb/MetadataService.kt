package com.mehedee.myra.tv.data.tmdb

import com.mehedee.myra.tv.core.Credit
import com.mehedee.myra.tv.core.Trailers
import com.mehedee.myra.tv.core.Keyword
import com.mehedee.myra.tv.core.Director
import com.mehedee.myra.tv.core.CastMember
import com.mehedee.myra.tv.core.EntertainmentGrouping
import com.mehedee.myra.tv.core.EpisodeInfo
import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.core.MatchCorrection
import com.mehedee.myra.tv.core.Metadata
import com.mehedee.myra.tv.core.Title
import com.mehedee.myra.tv.core.franchise.CollectionRef
import com.mehedee.myra.tv.core.franchise.FranchiseFacts
import com.mehedee.myra.tv.core.home.TitleYears
import com.mehedee.myra.tv.data.MatchCandidate
import com.mehedee.myra.tv.data.dataJson
import com.mehedee.myra.tv.data.db.DiscoveryDao
import com.mehedee.myra.tv.data.db.DiscoveryEntity
import com.mehedee.myra.tv.data.db.LIST_KEY
import com.mehedee.myra.tv.data.db.MetadataDao
import com.mehedee.myra.tv.data.db.MetadataEntity
import java.io.InterruptedIOException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** More than one TMDB title, or none, fits. Correcting the match settles it. */
class AmbiguousMatchException :
  Exception("No confident metadata match. Correct the match with the title and year.")

/**
 * A background lookup stopped before a TMDB request because playback or indexing started. Nothing was
 * stored, and nothing was sent: the client asks again right before it sends.
 */
internal class NotIdleException : Exception("Playback or indexing started.")

/**
 * Failures that are remembered for this title, which then waits a day: it is missing, its answer
 * cannot be read, or the server failed. Token and quota problems say nothing about a title.
 */
internal val TmdbException.waitsADay: Boolean get() = status == 404 || status in 200..299 || status in 500..599

/**
 * TMDB lookup and matching, ported from Swift `DiscoveryService`. Results live in Room: the
 * Discovery v2 details in [details], everything else in [dao].
 */
internal class MetadataService(
  private val client: TmdbClient,
  private val dao: MetadataDao,
  private val details: DiscoveryDao,
  /** Marks the saved catalogue out of date. */
  private val advanceCatalogue: suspend () -> Unit,
  /**
   * Runs a write in one transaction, if the title still has files and its correction is still the one
   * given; false when not.
   */
  private val whileCurrent: suspend (String, MatchCorrection?, suspend () -> Unit) -> Boolean = { _, _, write -> write(); true },
  private val clock: () -> Long = System::currentTimeMillis,
) {
  /** The stored metadata of a row, with its Discovery details. */
  suspend fun read(row: MetadataEntity?): Metadata? = row?.toMetadata(row.providerId?.let { details.get(row.titleId) })

  /**
   * The cached answer, or a new lookup. Returns null when a recent failure says to wait.
   * [refresh] asks again even for a cached title. [idle] is asked before every TMDB request, a
   * search and each season of a series included; when it says no, this throws [NotIdleException]
   * and stores nothing, not even a failure time.
   */
  suspend fun lookup(
    title: Title,
    correction: MatchCorrection?,
    token: String,
    refresh: Boolean = false,
    idle: () -> Boolean = { true },
  ): Metadata? {
    val key = title.metadataCacheKey(correction?.providerID)
    val row = dao.get(title.id)
    val now = clock()
    if (row != null && !refresh) {
      if (row.cacheKey == key) {
        if (row.retryAt != null && row.retryAt > now) return read(row)
        if (row.retryAt == null) return read(row)
      }
      // The details of a match from a list could not be read: they wait like any failed lookup.
      if (row.isSummary && row.cacheKey == LIST_KEY + key && row.retryAt != null && row.retryAt > now) return read(row)
    }
    if (token.isEmpty()) return read(row)
    return try {
      val metadata = fetch(title, correction, token, row?.providerId, idle)
      val stored = put(title.id, correction, row) {
        // The details go first, so that whoever sees the new row finds them.
        store(discovery(title.id, metadata, now))
        dao.put(entity(title.id, key, metadata, now))
      }
      if (stored) metadata else read(dao.get(title.id))
    } catch (error: AmbiguousMatchException) {
      put(title.id, correction, row) { dao.put(failure(row, title.id, key, now, now + AMBIGUOUS_RETRY)) }
      throw error
    } catch (error: TmdbException) {
      if (error.waitsADay) put(title.id, correction, row) { dao.put(failure(row, title.id, key, now, now + FAILURE_RETRY)) }
      throw error
    } catch (error: InterruptedIOException) {
      // A timeout. Being offline is another IOException, and marks nothing.
      put(title.id, correction, row) { dao.put(failure(row, title.id, key, now, now + FAILURE_RETRY)) }
      throw error
    }
  }

  /**
   * Stores an answer unless something newer came while TMDB was asked: another answer in the row, or a
   * correction of the match. That stays, and the title is looked up again when it still needs it.
   */
  private suspend fun put(titleId: String, correction: MatchCorrection?, from: MetadataEntity?, write: suspend () -> Unit): Boolean {
    var same = false
    val current = whileCurrent(titleId, correction) {
      same = dao.get(titleId) == from
      if (same) write()
    }
    return current && same
  }

  /** Stores the details, and advances the catalogue when what it reads of them changed. */
  private suspend fun store(next: DiscoveryEntity) {
    fun DiscoveryEntity.read() = listOf(providerId, keywords, directors, castMembers, recommendationIds, similarIds)
    val old = details.get(next.titleId)
    details.put(next)
    if (old?.read() != next.read()) advanceCatalogue()
  }

  private fun failure(row: MetadataEntity?, id: String, key: String, now: Long, retryAt: Long) =
    // A match from a list stays marked, so that its details are asked for again.
    row?.copy(cacheKey = if (row.isSummary) LIST_KEY + key else key, fetchedAt = now, retryAt = retryAt)
      ?: MetadataEntity(id, cacheKey = key, fetchedAt = now, retryAt = retryAt)

  private suspend fun fetch(
    title: Title,
    correction: MatchCorrection?,
    token: String,
    known: Int?,
    idle: () -> Boolean,
  ): Metadata {
    val category = if (title.kind == Kind.MOVIE) "movie" else "tv"
    val id = correction?.providerID ?: known ?: search(title, category, token, idle)
    if (!idle()) throw NotIdleException()
    val append = if (title.kind == Kind.MOVIE) APPEND_MOVIE else APPEND_SERIES
    val item = client.get("$category/$id", token, Item.serializer(), mapOf("append_to_response" to append), idle, automatic = true)
    val trailerKey = trailerKey(item.videos?.results.orEmpty())
    var result = Metadata(
      providerId = item.id,
      title = item.title ?: item.name ?: title.name,
      overview = item.overview.orEmpty(),
      posterUrl = image("w342", item.posterPath),
      rating = item.voteAverage ?: 0.0,
      voteCount = item.voteCount ?: 0,
      releaseDate = item.releaseDate ?: item.firstAirDate,
      genres = item.genres.orEmpty().map { it.name },
      language = item.originalLanguage.orEmpty(),
      runtimeMinutes = item.runtime ?: item.episodeRunTime?.firstOrNull(),
      backdropUrl = image("w1280", item.backdropPath),
      credits = people(item.credits),
      trailerUrl = trailerKey?.let(Trailers::webUrl),
      franchise = facts(item),
      tagline = item.tagline?.takeIf { it.isNotBlank() },
      certification = certification(item, title.kind),
      keywords = item.keywords?.let { it.keywords ?: it.results }.orEmpty()
        .distinctBy { it.id }.take(KEYWORDS).map { Keyword(it.id, it.name.orEmpty()) },
      directors = directors(item, title.kind),
      cast = item.credits?.cast.orEmpty().sortedBy { it.order ?: Int.MAX_VALUE }
        .mapNotNull { person -> person.id?.let { CastMember(it, person.name.orEmpty(), person.character.orEmpty()) } }
        .take(CAST),
      trailerKey = trailerKey,
      tmdbRecommendationIds = item.recommendations?.results.orEmpty().map { it.id }.take(RELATED),
      tmdbSimilarIds = item.similar?.results.orEmpty().map { it.id }.take(RELATED),
    )
    if (title.kind != Kind.SERIES) return result
    val dates = LinkedHashMap<String, String>()
    val details = LinkedHashMap<String, EpisodeInfo>()
    val counts = item.seasons.orEmpty().mapNotNull {
      val number = it.seasonNumber
      val count = it.episodeCount
      if (number != null && count != null && count > 0) "$number" to count else null
    }.toMap()
    for (season in title.versions.mapNotNull { it.season }.toSortedSet().take(50)) {
      if (!idle()) throw NotIdleException()
      val payload = try {
        client.get("tv/$id/season/$season", token, SeasonResponse.serializer(), idle = idle, automatic = true)
      } catch (error: TmdbException) {
        // A season in the library that TMDB does not list keeps its file names.
        if (error.status == 404) continue else throw error
      }
      val available = title.versions.filter { it.season == season }.mapNotNull { it.episode }.toSet()
      for (episode in payload.episodes) {
        val key = "$season|${episode.episodeNumber}"
        details[key] = EpisodeInfo(episode.name, episode.runtime, episode.stillPath, episode.airDate)
        if (episode.episodeNumber in available && !episode.airDate.isNullOrEmpty()) dates[key] = episode.airDate
      }
    }
    result = result.copy(episodeReleaseDates = dates, episodes = details.ifEmpty { null }, seasonCounts = counts)
    return result
  }

  /**
   * The franchise facts of a matched title without the rest of its details: one request. [idle] is asked
   * first; when it says no, this throws [NotIdleException] and nothing was sent.
   */
  suspend fun franchiseFacts(providerId: Int, series: Boolean, token: String, idle: () -> Boolean): FranchiseFacts {
    if (!idle()) throw NotIdleException()
    val category = if (series) "tv" else "movie"
    return facts(client.get("$category/$providerId", token, Item.serializer(), mapOf("append_to_response" to "keywords"), idle, automatic = true))
  }

  /** A collection with its parts: one request. Throws [NotIdleException] before it when not idle. */
  suspend fun collection(id: Int, token: String, idle: () -> Boolean): CollectionResponse {
    if (!idle()) throw NotIdleException()
    return client.get("collection/$id", token, CollectionResponse.serializer(), idle = idle, automatic = true)
  }

  /** What TMDB lists for a name, for the user to choose from. Nothing is cached. */
  suspend fun candidates(name: String, year: String?, kind: Kind, limit: Int, token: String): List<MatchCandidate> {
    val category = if (kind == Kind.MOVIE) "movie" else "tv"
    return client.get("search/$category", token, SearchResponse.serializer(), searchQuery(name, year, kind))
      .results.asSequence().mapNotNull { item ->
        val title = (item.title ?: item.name)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val date = item.releaseDate ?: item.firstAirDate
        MatchCandidate(
          item.id, title, date?.take(4)?.takeIf { it.length == 4 }, kind, image("w92", item.posterPath),
        )
      }.take(limit).toList()
  }

  private fun searchQuery(name: String, year: String?, kind: Kind): Map<String, String> {
    val query = LinkedHashMap<String, String>()
    query["query"] = name
    query["include_adult"] = "false"
    year?.let { query[if (kind == Kind.MOVIE) "primary_release_year" else "first_air_date_year"] = it }
    return query
  }

  private suspend fun search(title: Title, category: String, token: String, idle: () -> Boolean): Int {
    // A number in the title ("Blade Runner 2049") is not the release year.
    val (name, year) = TitleYears.lookup(title)
    val query = searchQuery(name, year, title.kind)
    val wanted = comparable(name)
    if (!idle()) throw NotIdleException()
    val exact = client.get("search/$category", token, SearchResponse.serializer(), query, idle, automatic = true).results.filter {
      comparable(it.title ?: it.name ?: "") == wanted &&
        (year == null || (it.releaseDate ?: it.firstAirDate ?: "").startsWith(year))
    }
    return exact.singleOrNull()?.id ?: throw AmbiguousMatchException()
  }

  companion object {
    const val AMBIGUOUS_RETRY = 7 * 86_400_000L
    private const val FAILURE_RETRY = 86_400_000L
    /** Details older than this are stale: still used, and asked for again by the background queue. */
    const val FRESHNESS = 7 * 86_400_000L
    private const val APPEND_MOVIE = "videos,credits,keywords,release_dates,recommendations,similar"
    private const val APPEND_SERIES = "videos,credits,keywords,content_ratings,recommendations,similar,external_ids"
    private const val KEYWORDS = 20
    private const val DIRECTORS = 3
    private const val CAST = 8
    private const val RELATED = 20
    private val imagePath = Regex("/[A-Za-z0-9._-]+")

    /** Names compare without case, accents or punctuation. */
    fun comparable(name: String): String {
      val text = EntertainmentGrouping.normalized(name).replace("&", " and ")
      val words = ArrayList<String>()
      val word = StringBuilder()
      var i = 0
      while (i < text.length) {
        val c = text.codePointAt(i)
        i += Character.charCount(c)
        val type = Character.getType(c).toByte()
        val mark = type == Character.NON_SPACING_MARK || type == Character.COMBINING_SPACING_MARK
        if (Character.isLetterOrDigit(c) || type == Character.LETTER_NUMBER || type == Character.OTHER_NUMBER ||
          (mark && word.isNotEmpty())
        ) {
          word.appendCodePoint(c)
        } else if (word.isNotEmpty()) {
          words.add(word.toString())
          word.clear()
        }
      }
      if (word.isNotEmpty()) words.add(word.toString())
      return words.joinToString(" ")
    }

    fun image(size: String, path: String?): String? =
      path?.takeIf(imagePath::matches)?.let { "https://image.tmdb.org/t/p/$size$it" }

    fun imagePathOf(url: String?): String? = url?.let { it.substring(it.lastIndexOf('/')) }

    /** An official Trailer, then any Trailer, then a Teaser. */
    private fun trailerKey(videos: List<Video>): String? {
      val usable = videos.filter { it.site == "YouTube" && Trailers.validKey(it.key) != null }
      val chosen = usable.firstOrNull { it.type == "Trailer" && it.official == true }
        ?: usable.firstOrNull { it.type == "Trailer" }
        ?: usable.firstOrNull { it.type == "Teaser" }
      return chosen?.key
    }

    /** The US rating only: a theatrical one first for a film, else none. */
    private fun certification(item: Item, kind: Kind): String? {
      if (kind == Kind.SERIES) {
        return item.contentRatings?.results.orEmpty()
          .firstOrNull { it.country == "US" && !it.rating.isNullOrEmpty() }?.rating
      }
      val releases = item.releaseDates?.results.orEmpty()
        .filter { it.country == "US" }.flatMap { it.releases.orEmpty() }
      // Theatrical (3) first, then digital (4), then the rest; each group keeps TMDB's order.
      return releases.sortedBy { when (it.type) { 3 -> 0; 4 -> 1; else -> 2 } }
        .firstNotNullOfOrNull { it.certification?.takeIf(String::isNotEmpty) }
    }

    private fun directors(item: Item, kind: Kind): List<Director> {
      val people: List<Pair<Int?, String?>> =
        if (kind == Kind.SERIES) item.createdBy.orEmpty().map { it.id to it.name }
        else item.credits?.crew.orEmpty().filter { it.job == "Director" }.map { it.id to it.name }
      return people.mapNotNull { (id, name) -> id?.let { Director(it, name.orEmpty()) } }
        .distinctBy { it.id }.take(DIRECTORS)
    }

    /** Directors first, then the leading cast, at most eight people. */
    private fun people(credits: Credits?): List<Credit>? {
      if (credits == null) return null
      val result = credits.crew.orEmpty().filter { it.job == "Director" }
        .mapNotNull { person -> person.name?.let { Credit(it, "Director") } }.take(2).toMutableList()
      for (person in credits.cast.orEmpty()) {
        if (result.size >= 8) break
        person.name?.let { result.add(Credit(it, person.character ?: "Cast")) }
      }
      return result
    }

    private val strings = ListSerializer(String.serializer())
    private val keywordList = ListSerializer(Keyword.serializer())
    private val directorList = ListSerializer(Director.serializer())
    private val castList = ListSerializer(CastMember.serializer())

    fun keywords(text: String?): List<Keyword> = text?.let { dataJson.decodeFromString(keywordList, it) }.orEmpty()
    fun directors(text: String?): List<Director> = text?.let { dataJson.decodeFromString(directorList, it) }.orEmpty()
    fun cast(text: String?): List<CastMember> = text?.let { dataJson.decodeFromString(castList, it) }.orEmpty()
    private val counts = MapSerializer(String.serializer(), Int.serializer())
    private val texts = MapSerializer(String.serializer(), String.serializer())

    private fun facts(item: Item) = FranchiseFacts(
      collection = item.collection?.let { CollectionRef(it.id, it.name.orEmpty(), imagePathOf(image("w342", it.posterPath)), imagePathOf(image("w1280", it.backdropPath))) },
      companyIds = item.companies.orEmpty().map { it.id }.distinct(),
      keywordIds = item.keywords?.let { (it.keywords ?: it.results).orEmpty() }.orEmpty().map { it.id }.distinct(),
    )

    fun ids(list: List<Int>): String? = list.takeIf { it.isNotEmpty() }?.joinToString(",")

    fun idList(text: String?): List<Int> = text.orEmpty().split(',').mapNotNull { it.trim().toIntOrNull() }

    private fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull

    fun entity(titleId: String, key: String, metadata: Metadata, now: Long) = MetadataEntity(
      titleId = titleId,
      providerId = metadata.providerId,
      title = metadata.title,
      overview = metadata.overview,
      posterPath = imagePathOf(metadata.posterUrl),
      backdropPath = imagePathOf(metadata.backdropUrl),
      rating = metadata.rating,
      voteCount = metadata.voteCount,
      releaseDate = metadata.releaseDate,
      genres = dataJson.encodeToString(strings, metadata.genres),
      language = metadata.language,
      runtimeMinutes = metadata.runtimeMinutes,
      cast = metadata.credits?.let { credits ->
        buildJsonArray {
          for (c in credits) add(buildJsonObject { put("name", c.name); put("role", c.role) })
        }.toString()
      },
      trailerUrl = metadata.trailerUrl,
      seasonCounts = metadata.seasonCounts?.let { dataJson.encodeToString(counts, it) },
      episodes = metadata.episodes?.let { episodes ->
        buildJsonObject {
          for ((number, e) in episodes) {
            put(number, buildJsonObject {
              e.name?.let { put("name", it) }
              e.minutes?.let { put("minutes", it) }
              e.still?.let { put("still", it) }
              e.airDate?.let { put("airDate", it) }
            })
          }
        }.toString()
      },
      episodeReleaseDates = metadata.episodeReleaseDates?.let { dataJson.encodeToString(texts, it) },
      cacheKey = key,
      fetchedAt = now,
      collectionId = metadata.franchise?.collection?.id,
      collectionName = metadata.franchise?.collection?.name,
      collectionPoster = metadata.franchise?.collection?.posterPath,
      collectionBackdrop = metadata.franchise?.collection?.backdropPath,
      companyIds = metadata.franchise?.let { ids(it.companyIds) },
      keywordIds = metadata.franchise?.let { ids(it.keywordIds) },
      franchiseAt = if (metadata.franchise != null) now else null,
    )

    fun discovery(titleId: String, metadata: Metadata, now: Long) = DiscoveryEntity(
      titleId = titleId,
      providerId = metadata.providerId,
      tagline = metadata.tagline,
      certification = metadata.certification,
      keywords = dataJson.encodeToString(keywordList, metadata.keywords),
      directors = dataJson.encodeToString(directorList, metadata.directors),
      castMembers = dataJson.encodeToString(castList, metadata.cast),
      trailerKey = metadata.trailerKey,
      recommendationIds = ids(metadata.tmdbRecommendationIds),
      similarIds = ids(metadata.tmdbSimilarIds),
      fetchedAt = now,
    )
  }
}

/** Null for a row that only records a failed lookup. */
internal fun MetadataEntity.toMetadata(details: DiscoveryEntity? = null): Metadata? {
  val id = providerId ?: return null
  // Details of another match, for example from before a correction, do not count.
  val extra = details?.takeIf { it.providerId == id }
  return Metadata(
    providerId = id,
    title = title.orEmpty(),
    overview = overview.orEmpty(),
    posterUrl = MetadataService.image("w342", posterPath),
    rating = rating,
    voteCount = voteCount,
    releaseDate = releaseDate,
    genres = genres?.let { dataJson.decodeFromString(ListSerializer(String.serializer()), it) }.orEmpty(),
    language = language.orEmpty(),
    runtimeMinutes = runtimeMinutes,
    episodeReleaseDates = episodeReleaseDates?.let {
      dataJson.decodeFromString(MapSerializer(String.serializer(), String.serializer()), it)
    },
    backdropUrl = MetadataService.image("w1280", backdropPath),
    franchise = if (franchiseAt == null) null else FranchiseFacts(
      collection = collectionId?.let { CollectionRef(it, collectionName.orEmpty(), collectionPoster, collectionBackdrop) },
      companyIds = MetadataService.idList(companyIds),
      keywordIds = MetadataService.idList(keywordIds),
    ),
    credits = cast?.let { text ->
      (dataJson.parseToJsonElement(text) as JsonArray).map {
        val o = it.jsonObject
        Credit(o.getValue("name").jsonPrimitive.content, o.getValue("role").jsonPrimitive.content)
      }
    },
    trailerUrl = trailerUrl,
    tagline = extra?.tagline,
    certification = extra?.certification,
    keywords = MetadataService.keywords(extra?.keywords),
    directors = MetadataService.directors(extra?.directors),
    cast = MetadataService.cast(extra?.castMembers),
    trailerKey = extra?.trailerKey,
    tmdbRecommendationIds = MetadataService.idList(extra?.recommendationIds),
    tmdbSimilarIds = MetadataService.idList(extra?.similarIds),
    seasonCounts = seasonCounts?.let {
      dataJson.decodeFromString(MapSerializer(String.serializer(), Int.serializer()), it)
    },
    episodes = episodes?.let { text ->
      dataJson.parseToJsonElement(text).jsonObject.mapValues { (_, value) ->
        val o = value.jsonObject
        EpisodeInfo(
          (o["name"] as? JsonPrimitive)?.contentOrNull,
          (o["minutes"] as? JsonPrimitive)?.intOrNull,
          (o["still"] as? JsonPrimitive)?.contentOrNull,
          (o["airDate"] as? JsonPrimitive)?.contentOrNull,
        )
      }
    },
  )
}
