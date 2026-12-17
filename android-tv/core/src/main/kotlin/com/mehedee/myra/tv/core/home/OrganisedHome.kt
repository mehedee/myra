package com.mehedee.myra.tv.core.home

import com.mehedee.myra.tv.core.EntertainmentPersonalData
import com.mehedee.myra.tv.core.HomeCategoryPreferences
import com.mehedee.myra.tv.core.recommend.MyraRecommender
import com.mehedee.myra.tv.core.recommend.MyraViewingContext
import java.time.Instant
import java.time.ZoneId

/** What Home leaves out. Movies, Series and Search still list it. */
data class HomeFilters(val hideBelow720p: Boolean = true, val hideBefore2000: Boolean = true) {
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
  const val TOP_RATED = "topRated"
  const val NEW_EPISODES = "newEpisodes"
  const val RECOMMENDED = "recommended"
  const val WATCHLIST = "watchlist"
  const val COLLECTIONS = "collections"

  fun libraryId(library: String): String =
    "lib-" + library.lowercase().map { if (it.isLetterOrDigit()) it else '-' }.joinToString("")

  /** Every row that can show for these libraries, in the default order. */
  fun defaults(libraries: Collection<String>): List<HomeRowSpec> =
    listOf(
      HomeRowSpec(CONTINUE, "Continue Watching"),
      HomeRowSpec(NEW, "New on your servers"),
      HomeRowSpec(TOP_RATED, "Top rated"),
    ) +
      SourceLibraries.sorted(libraries).map { HomeRowSpec(libraryId(it), it) } +
      HomeGenre.entries.map { HomeRowSpec(it.id, it.label) } +
      listOf(
        HomeRowSpec(NEW_EPISODES, "New Episodes"),
        HomeRowSpec(RECOMMENDED, "Recommended for You"),
        HomeRowSpec(WATCHLIST, "Watchlist"),
        HomeRowSpec(COLLECTIONS, "Your Collections"),
      )

  fun isShown(preferences: HomeCategoryPreferences, id: String): Boolean =
    id !in preferences.hidden && preferences.hiddenSections?.contains(id) != true

  fun settingShown(preferences: HomeCategoryPreferences, id: String, shown: Boolean): HomeCategoryPreferences {
    if (!shown) return preferences.copy(hidden = preferences.hidden + id)
    val sections = preferences.hiddenSections?.minus(id)?.ifEmpty { null }
    return preferences.copy(hidden = preferences.hidden - id, hiddenSections = sections)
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
  private val unique = deduplicate(records)
  /** Titles Home may show. */
  private val visible = unique.filterNot(filters::hides)
  /** Titles Home may suggest: nothing that exists only in 3D. */
  val suggestible: List<TitleRecord> = visible.filterNot { it.isOnly3D }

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
    visible.sortedWith(compareByDescending<TitleRecord> { it.latestDiscovered }
      .thenByDescending { it.year ?: 0 }.thenByDescending { it.shelfRating }.thenBy { it.id })
      .take(limit).map { it.id }

  fun topRated(limit: Int = ROW): List<String> =
    suggestible.filter { it.shelfRating >= TOP_RATING && it.voteCount >= TOP_VOTES }
      .sortedWith(compareByDescending<TitleRecord> { it.shelfRating }.thenByDescending { it.voteCount }.thenBy { it.id })
      .take(limit).map { it.id }

  fun library(library: String, limit: Int = ROW): List<String> =
    ranked.asSequence().filter { library in it.libraries }.take(limit).map { it.id }.toList()

  fun genre(genre: HomeGenre, limit: Int = ROW): List<String> =
    ranked.asSequence().filter { !it.isOnly3D && genre.holds(it.genres) }.take(limit).map { it.id }.toList()

  /** The libraries that have a title, in row order. */
  val libraries: List<String> get() = SourceLibraries.sorted(unique.flatMapTo(HashSet()) { it.libraries })

  /** Keeps only titles Home may show, in the given order, one release each. */
  fun visibleOf(ids: List<String>): List<String> {
    val shown = visible.mapTo(HashSet()) { it.id }
    return ids.filter { it in shown }
  }

  /** What may headline the evening. */
  fun suitsHero(record: TitleRecord): Boolean =
    record.hasBackdrop && record.shelfRating >= HERO_RATING && (record.year ?: 0) >= 2000 &&
      record.height >= 720 && record.id !in personal.watched

  /** Tonight's pick for the hero, or null when nothing qualifies. */
  fun hero(context: MyraViewingContext): String? {
    fun pick(context: MyraViewingContext) =
      MyraRecommender.recommend(suggestible, personal, context, 1, ::suitsHero).firstOrNull()?.id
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

    /** The day an evening belongs to: it ends at 5 in the morning. */
    fun evening(now: Long, zone: ZoneId): String =
      Instant.ofEpochMilli(now).atZone(zone).minusHours(5).toLocalDate().toString()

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

    /** One record per film or show: the sharpest, which then counts for every library of the rest. */
    fun deduplicate(records: List<TitleRecord>): List<TitleRecord> {
      val kept = LinkedHashMap<String, TitleRecord>(records.size * 2)
      for (record in records) {
        // Without a year two equal names may well be different works.
        val year = record.year
        val key = if (year == null) record.id
        else "${record.kind.id}|${TitleFacetDerivation.fold(record.displayName)}|$year"
        val other = kept[key]
        if (other == null) {
          kept[key] = record
          continue
        }
        val best = if (better(record, other)) record else other
        val libraries = (other.libraries + record.libraries).distinct()
        kept[key] = if (libraries == best.libraries) best else best.copy(libraries = libraries)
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
