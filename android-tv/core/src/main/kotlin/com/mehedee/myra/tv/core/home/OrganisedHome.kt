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
data class HomeFilters(val hideBelow720p: Boolean = true, val hideBefore2000: Boolean = false) {
  /** A title of unknown resolution or year is not hidden. */
  fun hides(record: TitleRecord): Boolean =
    (hideBelow720p && record.height in 1 until 720) ||
      (hideBefore2000 && record.year.let { it != null && it < 2000 })
}

/** The genre rows of Home, in order. TMDB's joined series genres count for the film genre. */
enum class HomeGenre(val label: String, private val names: Set<String>) {
  ACTION("Action", setOf("action", "action & adventure")),
  THRILLER("Thriller", setOf("thriller")),
  COMEDY("Comedy", setOf("comedy")),
  DRAMA("Drama", setOf("drama")),
  SCIENCE_FICTION("Science Fiction", setOf("science fiction", "sci-fi & fantasy")),
  HORROR("Horror", setOf("horror")),
  FAMILY("Family", setOf("family", "kids"));

  val id: String get() = "genre-" + label.lowercase().replace(' ', '-')

  /** [genres] are lowercased TMDB names. */
  fun holds(genres: List<String>): Boolean = genres.any { it in names }

  companion object {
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
  const val NEW = "recent"
  const val FRANCHISES = "franchises"
  const val TOP_RATED = "topRated"
  const val NEW_EPISODES = "newEpisodes"
  const val RECOMMENDED = "recommended"
  const val WATCHLIST = "watchlist"
  const val COLLECTIONS = "collections"

  /**
   * The row id of a library. A name with anything besides letters, digits and single spaces gets a
   * suffix from the whole name, so "Archive A" and "Archive-A" stay apart whatever else exists.
   */
  fun libraryId(library: String): String {
    val slug = library.lowercase().map { if (it.isLetterOrDigit()) it else '-' }.joinToString("")
    val plain = library.split(' ').all { word -> word.isNotEmpty() && word.all(Char::isLetterOrDigit) }
    return "lib-" + if (plain) slug else "$slug-${suffix(library)}"
  }

  private fun suffix(name: String) = Integer.toHexString(name.hashCode())

  /** Library by row id, in row order. Names that differ only in case get a suffix too. */
  fun libraryRows(libraries: Collection<String>): Map<String, String> {
    val rows = LinkedHashMap<String, String>()
    for (library in SourceLibraries.sorted(libraries)) {
      var id = libraryId(library)
      while (id in rows) id += "-" + suffix(library)
      rows[id] = library
    }
    return rows
  }

  /**
   * Every row that can show for these libraries, in the default order. The Hindi, South Indian,
   * Bangla and Korean libraries have no row: those titles have the World page.
   */
  fun defaults(libraries: Collection<String>): List<HomeRowSpec> =
    listOf(
      HomeRowSpec(CONTINUE, "Continue Watching"),
      HomeRowSpec(NEW, "New on your servers"),
      HomeRowSpec(FRANCHISES, "Franchises"),
      HomeRowSpec(TOP_RATED, "Top rated"),
    ) +
      libraryRows(libraries.filterNot { it in WorldLanguage.libraries }).map { (id, library) -> HomeRowSpec(id, library) } +
      HomeGenre.entries.map { HomeRowSpec(it.id, it.label) } +
      listOf(
        HomeRowSpec(NEW_EPISODES, "New Episodes"),
        HomeRowSpec(RECOMMENDED, "Recommended for You"),
        HomeRowSpec(WATCHLIST, "Watchlist"),
        HomeRowSpec(COLLECTIONS, "Your Collections"),
      )

  fun isShown(preferences: HomeCategoryPreferences, id: String): Boolean =
    id !in preferences.hidden && preferences.hiddenSections?.contains(id) != true

  /**
   * A row the Mac has as a section is hidden in [HomeCategoryPreferences.hiddenSections], every
   * other row in [HomeCategoryPreferences.hidden]: that is where each is read.
   */
  fun settingShown(preferences: HomeCategoryPreferences, id: String, shown: Boolean): HomeCategoryPreferences {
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

  private class Shelved(val libraries: Map<String, List<String>>, val genres: Map<HomeGenre, List<String>>)

  /** Every library and genre row, from one pass over the ranked titles. Only 3D's own row has 3D. */
  private val shelved: Shelved by lazy {
    val libraries = HashMap<String, ArrayList<String>>()
    val genres = HashMap<HomeGenre, ArrayList<String>>()
    for (record in ranked) {
      for (library in record.libraries) {
        if (record.isOnly3D && library != SourceLibraries.THREE_D) continue
        val row = libraries.getOrPut(library) { ArrayList(ROW) }
        if (row.size < ROW) row.add(record.id)
      }
      if (record.isOnly3D) continue
      for (genre in HomeGenre.entries) {
        if (!genre.holds(record.genres)) continue
        val row = genres.getOrPut(genre) { ArrayList(ROW) }
        if (row.size < ROW) row.add(record.id)
      }
    }
    Shelved(libraries, genres)
  }

  fun library(library: String): List<String> = shelved.libraries[library].orEmpty()

  fun genre(genre: HomeGenre): List<String> = shelved.genres[genre].orEmpty()

  /** The libraries that have a Home title, in row order. World libraries never show. */
  val libraries: List<String> get() = SourceLibraries.sorted(homeTitles.flatMapTo(HashSet()) { it.libraries })

  /** Keeps only titles Home may show, in the given order, one release each. */
  fun visibleOf(ids: List<String>): List<String> {
    val shown = visible.mapTo(HashSet()) { it.id }
    return ids.filter { it in shown }
  }

  /** The least a hero needs, with or without TMDB details. */
  private fun playable(record: TitleRecord): Boolean =
    !record.isOnly3D && record.height >= 720 && record.id !in personal.watched

  /** What may headline the evening. */
  fun suitsHero(record: TitleRecord): Boolean =
    playable(record) && record.hasBackdrop && record.shelfRating >= HERO_RATING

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
  fun hero(context: MyraViewingContext): String? {
    val excluded = excludedFilms(context)
    fun pick(context: MyraViewingContext) =
      MyraRecommender.recommend(unique, personal, context, 1) {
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
