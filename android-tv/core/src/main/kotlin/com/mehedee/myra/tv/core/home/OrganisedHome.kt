package com.mehedee.myra.tv.core.home

import com.mehedee.myra.tv.core.EntertainmentPersonalData
import com.mehedee.myra.tv.core.HomeCategoryPreferences
import com.mehedee.myra.tv.core.recommend.Discovery
import com.mehedee.myra.tv.core.recommend.MyraRecommender
import com.mehedee.myra.tv.core.recommend.MyraViewingContext
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** What Home leaves out. Movies, Series and Search still list it. */
data class HomeFilters(
  val hideBelow720p: Boolean = true,
  val hideBefore2000: Boolean = false,
  /** Genres that suggestions put first, as [HomeGenre] writes them. */
  val favourites: Set<String> = emptySet(),
) {
  /** A title of unknown resolution or year is not hidden. */
  fun hides(record: TitleRecord): Boolean =
    (hideBelow720p && record.height in 1 until 720) ||
      (hideBefore2000 && record.year.let { it != null && it < 2000 })
}

/** The genres that TMDB names differently for films and series. TMDB's joined series genres count for the film genre. */
enum class HomeGenre(val label: String) {
  ACTION("Action"),
  THRILLER("Thriller"),
  COMEDY("Comedy"),
  DRAMA("Drama"),
  SCIENCE_FICTION("Science Fiction"),
  HORROR("Horror"),
  FAMILY("Family");

  companion object {
    /** [genre] and the name that TMDB gives it for series. */
    fun namesOf(genre: String): List<String> = listOf(genre) + JOINED.filter { canonical(it) == genre }

    private val JOINED = listOf("Action & Adventure", "Sci-Fi & Fantasy")

    /** The film name of a genre, so filters do not list "Action" and "Action & Adventure". */
    fun canonical(genre: String): String =
      when (genre) {
        "Action & Adventure" -> ACTION.label
        "Sci-Fi & Fantasy" -> SCIENCE_FICTION.label
        "Kids" -> FAMILY.label
        else -> genre
      }
  }
}

/** A row as Customise Home arranges it. [id] is stored in preferences and names the screen row. */
data class HomeRowSpec(val id: String, val title: String)

object HomeLayout {
  const val CONTINUE = "continueWatching"
  const val BROWSE = "browse"
  const val NEW = "recent"
  const val FRANCHISES = "franchises"
  const val TOP_RATED = "topRated"
  const val LATEST = "latest"
  const val NEW_EPISODES = "newEpisodes"
  const val RECOMMENDED = "recommended"
  const val WATCHLIST = "watchlist"
  const val COLLECTIONS = "collections"

  /** The one server library with a row of its own: it is a list of films, not a place. */
  const val TOP_250 = "lib-imdb-top-250"

  /**
   * Every row that can show, in the Mac's order: what to go on with, the category tiles, then
   * suggestions, lists and a row for each of [categories]. The World ones come last.
   */
  fun defaults(categories: Collection<HomeCategoryKind>, hasTop250: Boolean = false): List<HomeRowSpec> =
    listOfNotNull(
      HomeRowSpec(CONTINUE, "Continue Watching"),
      HomeRowSpec(BROWSE, "Browse"),
      HomeRowSpec(NEW_EPISODES, "New Episodes"),
      HomeRowSpec(RECOMMENDED, "Recommended for You"),
      HomeRowSpec(NEW, "New on your servers"),
      HomeRowSpec(FRANCHISES, "Franchises"),
      HomeRowSpec(WATCHLIST, "Watchlist"),
      HomeRowSpec(TOP_RATED, "Top rated"),
      HomeRowSpec(TOP_250, SourceLibraries.IMDB).takeIf { hasTop250 },
      HomeRowSpec(LATEST, "Latest Releases"),
      HomeRowSpec(COLLECTIONS, "Your Collections"),
    ) + HomeCategoryKind.entries.filter { it in categories }.sortedBy { it.isWorld }.map { HomeRowSpec(it.id, it.displayName) }

  /** A World category shows only when it is pinned: its titles are kept off Home otherwise. */
  private fun needsPin(id: String) = HomeCategoryKind.fromId(id)?.isWorld == true

  fun isShown(preferences: HomeCategoryPreferences, id: String): Boolean =
    id !in preferences.hidden && preferences.hiddenSections?.contains(id) != true &&
      (!needsPin(id) || id in preferences.pinned)

  /**
   * A row the Mac has as a section is hidden in [HomeCategoryPreferences.hiddenSections], every
   * other row in [HomeCategoryPreferences.hidden]: that is where each is read.
   */
  fun settingShown(preferences: HomeCategoryPreferences, id: String, shown: Boolean): HomeCategoryPreferences {
    if (needsPin(id)) {
      return if (shown) preferences.copy(pinned = preferences.pinned + id, hidden = preferences.hidden - id)
      else preferences.copy(pinned = preferences.pinned - id)
    }
    if (!shown) {
      return if (HomeSection.fromId(id) == null) preferences.copy(hidden = preferences.hidden + id)
      else preferences.copy(hiddenSections = preferences.hiddenSections.orEmpty() + id)
    }
    val sections = preferences.hiddenSections?.minus(id)?.ifEmpty { null }
    return preferences.copy(hidden = preferences.hidden - id, hiddenSections = sections)
  }

  /**
   * Moves a row within [ids], the current arrangement. Ids of the stored order that have no row
   * here, such as the Mac's categories, stay behind the id they followed.
   */
  fun moving(preferences: HomeCategoryPreferences, id: String, destination: Int, ids: List<String>): HomeCategoryPreferences {
    val order = preferences.moving(id, destination, ids).order.toMutableList()
    var at = 0
    for (kept in preferences.order.distinct()) {
      val found = order.indexOf(kept)
      if (found >= 0) {
        at = found + 1
      } else {
        order.add(at++, kept)
      }
    }
    return preferences.withOrder(order)
  }

  /**
   * Pinned rows first, then the user's order. A row the user never ordered, such as that of a new
   * source, keeps its place after its default neighbour.
   */
  fun arrange(rows: List<HomeRowSpec>, preferences: HomeCategoryPreferences): List<HomeRowSpec> {
    val byId = rows.associateBy { it.id }
    val order = preferences.order.filterTo(ArrayList()) { it in byId }.distinct().toMutableList()
    rows.forEachIndexed { index, row ->
      if (row.id !in order) {
        val before = (index - 1 downTo 0).firstOrNull { rows[it].id in order }
        order.add(if (before == null) 0 else order.indexOf(rows[before].id) + 1, row.id)
      }
    }
    return order.sortedBy { it !in preferences.pinned }.map(byId::getValue)
  }
}

/** A row of titles on Home. */
data class OrganisedRow(val id: String, val title: String, val titleIds: List<String>)

/**
 * The library as Home sees it: each title once, however many releases or spellings it has, in its
 * best version. Build one per catalogue and personal data change.
 */
class HomeShelves(
  records: List<TitleRecord>,
  private val personal: EntertainmentPersonalData,
  private val filters: HomeFilters,
  private val currentYear: Int,
) {
  /** Every title once, World ones too; only Continue Watching and Watchlist show those. */
  private val unique = deduplicate(records)
  private val releases = records
  /** Titles Home may show: no World-language title, and nothing the filters hide. */
  private val homeTitles = unique.filterNot { it.isWorld }
  private val visible = homeTitles.filterNot(filters::hides)
  /** Titles Home may suggest: nothing that exists only in 3D. */
  val suggestible: List<TitleRecord> = visible.filterNot { it.isOnly3D }

  private val suggestibleById: Map<String, TitleRecord> by lazy { suggestible.associateBy { it.id } }

  /** Unwatched first, then by quality score. */
  private val ranked: List<TitleRecord> by lazy {
    val scores = HashMap<String, Double>(visible.size * 2)
    for (record in visible) scores[record.id] = score(record, currentYear)
    visible.sortedWith(
      compareBy<TitleRecord> { it.id in personal.watched }
        .thenByDescending { scores.getValue(it.id) }
        .thenBy { it.id }
    )
  }

  fun newOnServers(limit: Int = ROW): List<String> =
    suggestible.sortedWith(compareByDescending<TitleRecord> { it.firstDiscovered }
      .thenByDescending { it.year ?: 0 }.thenByDescending { it.shelfRating }.thenBy { it.id })
      .take(limit).map { it.id }

  fun topRated(limit: Int = ROW): List<String> =
    suggestible.filter { it.shelfRating >= TOP_RATING && it.voteCount >= TOP_VOTES }
      .sortedWith(compareByDescending<TitleRecord> { it.shelfRating }.thenByDescending { it.voteCount }.thenBy { it.id })
      .take(limit).map { it.id }

  /** The newest release dates first. */
  fun latest(limit: Int = ROW): List<String> =
    suggestible.filter { it.latestReleaseDate != null }
      .sortedWith(compareByDescending<TitleRecord> { it.latestReleaseDate }.thenByDescending { it.shelfRating }.thenBy { it.id })
      .take(limit).map { it.id }

  private val shelved: Map<HomeCategoryKind, List<TitleRecord>> by lazy {
    val rows = HashMap<HomeCategoryKind, ArrayList<TitleRecord>>()
    for (record in ranked) {
      if (record.isOnly3D) continue
      record.categories.primary?.let { rows.getOrPut(it) { ArrayList() }.add(record) }
      for (kind in record.categories.genreShelves) rows.getOrPut(kind) { ArrayList() }.add(record)
    }
    rows
  }

  /** The titles of a category that Home may show. A World category has its World titles. */
  private fun members(kind: HomeCategoryKind): List<TitleRecord> =
    if (!kind.isWorld) shelved[kind].orEmpty()
    else unique.filter { kind in it.categories && !filters.hides(it) && !it.isOnly3D }
      .sortedWith(compareBy<TitleRecord> { it.id in personal.watched }
        .thenByDescending { score(it, currentYear) }.thenBy { it.id })

  /** A category's row, unwatched and best first. As on the Mac, one that is not [pinned] needs 8 titles. */
  fun category(kind: HomeCategoryKind, pinned: Boolean = false): List<String> =
    members(kind).takeIf { it.size >= if (pinned) 1 else HomeCategoryRules.MINIMUM_TITLE_COUNT }.orEmpty()
      .take(ROW).map { it.id }

  /** The title whose artwork stands for each of [kinds]; tiles share one only when they must. */
  fun leads(kinds: List<HomeCategoryKind>): Map<HomeCategoryKind, String> {
    val used = HashSet<String>()
    val result = LinkedHashMap<HomeCategoryKind, String>()
    for (kind in kinds) {
      val members = members(kind)
      val lead = members.firstOrNull { it.hasPoster && it.id !in used } ?: members.firstOrNull { it.hasPoster } ?: members.firstOrNull()
      if (lead != null) result[kind] = lead.id.also(used::add)
    }
    return result
  }

  /** The films of the IMDb Top 250 library. */
  fun top250(): List<String> =
    ranked.filter { !it.isOnly3D && SourceLibraries.IMDB in it.libraries }.take(ROW).map { it.id }

  /** Keeps only titles Home may show, in the given order, one release each. */
  fun visibleOf(ids: List<String>): List<String> {
    val shown = visible.mapTo(HashSet()) { it.id }
    return ids.filter { it in shown }
  }

  private fun playable(record: TitleRecord): Boolean = mayHeadline(record, personal, needsDetails = false)

  /** What may headline the evening. */
  fun suitsHero(record: TitleRecord): Boolean = mayHeadline(record, personal, needsDetails = true)

  private var excluded: Pair<MyraViewingContext, Set<String>>? = null

  /** Films watched, thumbed down or dismissed in any of their releases, not only in the best one. */
  private fun excludedFilms(context: MyraViewingContext): Set<String> =
    excluded?.takeIf { it.first === context }?.second
      ?: Discovery(releases, personal, context.now, zone = context.zone).excludedFilms()
        .also { excluded = context to it }

  private fun allowed(record: TitleRecord, context: MyraViewingContext) =
    record.id !in context.dismissed && record.id !in context.disliked &&
      Discovery.filmKey(record) !in excludedFilms(context)

  /** Whether an earlier pick may still headline; [needsDetails] is false without a TMDB token. */
  fun stillSuitsHero(id: String, context: MyraViewingContext, needsDetails: Boolean): Boolean {
    val record = suggestibleById[id] ?: return false
    return allowed(record, context) && if (needsDetails) suitsHero(record) else playable(record)
  }

  /** Without a token there are no ratings or backdrops, so the newest title stands in. */
  fun heroWithoutDetails(context: MyraViewingContext): String? =
    newOnServers(Int.MAX_VALUE).firstOrNull { stillSuitsHero(it, context, needsDetails = false) }

  /** Tonight's pick for the hero, or null when nothing qualifies. */
  fun hero(context: MyraViewingContext, checkCancelled: () -> Unit = {}): String? {
    val excluded = excludedFilms(context)
    fun pick(context: MyraViewingContext) =
      MyraRecommender.recommend(unique, personal, context, 1, checkCancelled) {
        it.id in suggestibleById && suitsHero(it) && Discovery.filmKey(it) !in excluded
      }.firstOrNull()?.id
    // A short evening must not leave the hero empty.
    return pick(context) ?: pick(context.copy(availableMinutes = TitleRecord.MAXIMUM_MINUTES))
  }

  /**
   * Titles without TMDB details, the ones that could appear on Home first: those in [shown] rows,
   * then likely hero and row titles, newest first.
   */
  fun needingDetails(shown: List<String>, limit: Int): List<String> {
    val missing = suggestible.filter { it.metadataRating == null }.associateBy { it.id }
    if (missing.isEmpty()) return emptyList()
    val rest = missing.values.asSequence()
      .filter { it.id !in personal.watched }
      .sortedWith(compareByDescending<TitleRecord> { it.height >= 720 }.thenByDescending { it.year ?: 0 }
        .thenByDescending { it.latestDiscovered }.thenBy { it.id })
      .take(limit).map { it.id }
    return (shown.asSequence().filter { it in missing } + rest).distinct().take(limit).toList()
  }

  companion object {
    const val ROW = 20
    const val TOP_RATING = 7.5
    const val TOP_VOTES = 500
    const val HERO_RATING = 7.0

    /** The least a hero needs, with or without TMDB details. It looks at the title alone, so it takes no time. */
    fun mayHeadline(record: TitleRecord, personal: EntertainmentPersonalData, needsDetails: Boolean): Boolean =
      !record.isOnly3D && record.height >= 720 && record.id !in personal.watched &&
        (!needsDetails || record.hasBackdrop && record.shelfRating >= HERO_RATING)

    private val ROLLOVER: LocalTime = LocalTime.of(5, 0)

    private fun eveningDate(now: Long, zone: ZoneId): LocalDate {
      val local = Instant.ofEpochMilli(now).atZone(zone)
      return if (local.toLocalTime() < ROLLOVER) local.toLocalDate().minusDays(1) else local.toLocalDate()
    }

    /** The day an evening belongs to: it ends at 5 in the morning, by the wall clock. */
    fun evening(now: Long, zone: ZoneId): String = eveningDate(now, zone).toString()

    /** The next 5 in the morning after [now], in epoch milliseconds. */
    fun nextRollover(now: Long, zone: ZoneId): Long =
      eveningDate(now, zone).plusDays(1).atTime(ROLLOVER).atZone(zone).toInstant().toEpochMilli()

    /** TMDB rating weighted by votes, times how recent and how sharp the title is. */
    fun score(record: TitleRecord, currentYear: Int): Double {
      val rating = record.metadataRating
      // Unmatched titles sit below ordinary matched ones.
      val weighted = if (rating == null || rating <= 0) 5.0
      else (record.voteCount * rating + 50 * 6.5) / (record.voteCount + 50)
      val age = record.year?.let { (currentYear - it).coerceIn(0, 40) } ?: 20
      val recency = 1.0 - 0.4 * age / 40.0
      val resolution = when {
        record.height >= 1080 -> 1.0
        record.height >= 720 -> 0.92
        record.height == 0 -> 0.88
        else -> 0.75
      }
      return weighted * recency * resolution
    }

    /**
     * One record per TMDB film or show: the sharpest, which then counts for every library of the
     * rest. Titles without a match stay apart, as equal names and years can be different works.
     */
    fun deduplicate(records: List<TitleRecord>): List<TitleRecord> {
      val kept = LinkedHashMap<String, TitleRecord>(records.size * 2)
      for (record in records) {
        val key = if (record.providerId > 0) "tmdb|${record.kind.id}|${record.providerId}" else record.id
        val other = kept[key]
        if (other == null) {
          kept[key] = record
          continue
        }
        val best = if (better(record, other)) record else other
        val libraries = (other.libraries + record.libraries).distinct()
        val first = minOf(other.firstDiscovered, record.firstDiscovered)
        // What was played counts for the title, whichever release it was.
        val played = if ((other.playedAt ?: Long.MIN_VALUE) >= (record.playedAt ?: Long.MIN_VALUE)) other else record
        kept[key] =
          if (libraries == best.libraries && first == best.firstDiscovered && played.playedAt == best.playedAt) best
          else best.copy(
            libraries = libraries, firstDiscovered = first,
            playedAt = played.playedAt, completed = played.completed,
          )
      }
      return kept.values.toList()
    }

    private fun better(a: TitleRecord, b: TitleRecord): Boolean {
      if (a.isOnly3D != b.isOnly3D) return b.isOnly3D
      if (a.height != b.height) return a.height > b.height
      if ((a.metadataRating == null) != (b.metadataRating == null)) return b.metadataRating == null
      return a.id < b.id
    }
  }
}
