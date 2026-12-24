package com.mehedee.myra.tv.core.home

import com.mehedee.myra.tv.core.HomeCategoryPreferences
import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.core.Title
import com.mehedee.myra.tv.core.swiftCompare

/** Built-in automatic Home shelves. [id] is the stable category id stored in preferences. */
enum class HomeCategoryKind(val id: String, val displayName: String, val rule: String) {
  ENGLISH_MOVIES(
    "english-movies", "English Movies",
    "Movies whose TMDB or OMDb original language is English. Folder or file names are used only when neither has a language.",
  ),
  HINDI_MOVIES(
    "hindi-movies", "Hindi Movies",
    "Movies whose TMDB or OMDb language is Hindi, or that sit in a Hindi or Bollywood folder, or carry a Hindi tag in the file name.",
  ),
  ANIME(
    "anime", "Anime",
    "Japanese animation by TMDB or OMDb, any title inside an Anime folder, or an Anime tag in the file name when nothing else is known.",
  ),
  OTHER_LANGUAGES(
    "other-languages", "Other Languages",
    "Movies in a known language other than English or Hindi, by TMDB, OMDb or their folder. Movies with no known language are listed under Language unknown instead.",
  ),
  TV_SERIES("tv-series", "TV Series", "Series that do not belong to Korean Series or Anime."),
  KOREAN_SERIES(
    "korean-series", "Korean Series",
    "Series whose TMDB or OMDb language is Korean, or that sit in a Korean or K-Drama folder, or carry a Korean or K-Drama tag.",
  ),
  DOCUMENTARIES(
    "documentaries", "Documentaries",
    "Titles with the Documentary genre by TMDB or OMDb, or in a Documentaries folder or tagged Documentary when no genre is known.",
  ),
  KIDS_AND_FAMILY(
    "kids-and-family", "Kids and Family",
    "Titles with the Kids or Family genre by TMDB or OMDb, or in a Kids or Family folder when no genre is known.",
  );

  /** Language shelves are mutually exclusive; the two genre shelves may overlap with them. */
  val isPrimaryShelf: Boolean get() = this != DOCUMENTARIES && this != KIDS_AND_FAMILY

  companion object {
    /** The id of the Movies chip for titles that no evidence gives a language. */
    const val LANGUAGE_UNKNOWN = "language-unknown"

    fun fromId(id: String): HomeCategoryKind? = entries.firstOrNull { it.id == id }
  }
}

object HomeCategoryRules {
  /** A category appears on Home only once it has at least this many titles. */
  const val MINIMUM_TITLE_COUNT = 8
  /** A category gets a Browse tile and its own page from the first title. */
  const val MINIMUM_BROWSE_COUNT = 1
}

/**
 * A category of titles that have the World page. Home leaves it out until the viewer pins it, while
 * Movies and Series always offer it.
 */
val HomeCategoryKind.isWorld: Boolean
  get() = this == HomeCategoryKind.HINDI_MOVIES || this == HomeCategoryKind.KOREAN_SERIES

/** All the shelves a title is on: its language or type shelf and its genre shelves. */
operator fun HomeCategoryAssignment.contains(kind: HomeCategoryKind): Boolean = primary == kind || kind in genreShelves

/** An automatic shelf. [titleIds] are ordered rating first, then name, then id. */
data class HomeCategory(val kind: HomeCategoryKind, val titleIds: List<String>) {
  val id: String get() = kind.id
  val displayName: String get() = kind.displayName
  val count: Int get() = titleIds.size
}

data class ArrangedHomeCategory(val category: HomeCategory, val isPinned: Boolean, val isHidden: Boolean) {
  val id: String get() = category.id
}

/** The evidence that decided a title's primary shelf, in the order the classifier trusts it. */
enum class HomeCategorySource { TMDB, OMDB, FOLDER, FILE_NAME, TYPE }

data class HomeCategoryAssignment(
  /** At most one language or type shelf. */
  val primary: HomeCategoryKind?,
  val primarySource: HomeCategorySource?,
  /** Documentaries and Kids and Family. */
  val genreShelves: Set<HomeCategoryKind>,
)

/** OMDb fields as the service sends them; "N/A" and blank values count as missing. */
data class OmdbEvidence(val language: String? = null, val country: String? = null, val genre: String? = null)

/**
 * Classifies titles from evidence in this order: TMDB, then OMDb, then folder names, then
 * file-name tags. The Anime folder rule comes before metadata, because the user filed it there.
 */
object HomeCategoryClassifier {
  private const val ENGLISH = "en"
  private const val HINDI = "hi"
  private const val KOREAN = "ko"
  private const val JAPANESE = "ja"
  private const val ANIMATION = "animation"
  private const val DOCUMENTARY = "documentary"
  private val kidsGenres = listOf("kids", "family")
  private val noLanguage = setOf("xx", "und", "zxx", "none", "unknown")

  private val animeFolder = listOf("anime", "animes")
  private val animeFile = listOf("anime")
  private val tvFolder = listOf("tvshows", "tvshow", "tvseries", "series", "shows", "tv")
  private val hindiFolder = listOf("hindi", "bollywood")
  private val koreanFolder = listOf("korean", "koreanseries", "korea", "kdrama", "kdramas")
  private val englishFolder = listOf("english", "hollywood")
  private val hindiFile = listOf("hindi", "bollywood")
  private val koreanFile = listOf("korean", "kdrama", "kdramas")
  private val documentaryFolder = listOf("documentary", "documentaries", "docs")
  private val documentaryFile = listOf("documentary", "documentaries")
  private val kidsFolder = listOf("kids", "kid", "family")
  private val kidsFile = listOf("kids")

  private fun Set<String>.hasAny(tags: List<String>) = tags.any { it in this }

  /**
   * [memo] may be shared across titles: it remembers the folder keys of each folder path and source
   * name, which a library repeats for every file.
   */
  fun classify(
    title: Title,
    movie: OmdbEvidence? = null,
    folder: FolderFacts? = null,
    memo: MutableMap<String, List<String>> = HashMap(),
  ): HomeCategoryAssignment {
    val facts = folder ?: TitleFacetDerivation.folderFacts(title)
    val folders = HashSet<String>()
    for (version in title.versions) {
      val path = version.media.relativePath
      if (path.endsWith('/')) {
        val parts = path.split('/').filter { it.isNotEmpty() }
        for (i in 0 until parts.size - 1) folderKey(parts[i])?.let(folders::add)
      } else {
        // The folders of a file are its path without the file name.
        val slash = path.lastIndexOf('/')
        if (slash > 0) folders.addAll(memo.getOrPut("d" + path.substring(0, slash)) { keysOf(path.substring(0, slash)) })
      }
      folders.addAll(memo.getOrPut("s" + version.media.sourceName) { keysOf(version.media.sourceName) })
    }
    // File names are tokenised only when a rule reaches the file-name tier.
    val fileTokens by lazy {
      val tokens = HashSet<String>()
      for (version in title.versions) {
        val words = lettersAndNumbers(version.media.entry.name)
        tokens.addAll(words)
        // Adjacent pairs, so "K.Drama" also matches "kdrama".
        for (i in 0 until words.size - 1) tokens.add(words[i] + words[i + 1])
      }
      tokens as Set<String>
    }

    val tmdbLanguage = known(normalized(title.metadata?.language))
    val tmdbGenres = genreSet(title.metadata?.genres.orEmpty())
    val languages = list(available(movie?.language))
    val countries = list(available(movie?.country))
    val omdbLanguage =
      languages.firstOrNull()?.let(::known)?.let(::languageCode)
        ?: countries.firstOrNull()?.let(::countryLanguage)
    val omdbGenres = genreSet(list(available(movie?.genre)))
    val omdbIsJapan = "japan" in countries || "japanese" in languages
    val kind = title.kind

    fun primary(): Pair<HomeCategoryKind?, HomeCategorySource?> {
      if (facts.isAnime || folders.hasAny(animeFolder)) return HomeCategoryKind.ANIME to HomeCategorySource.FOLDER
      if (tmdbLanguage == JAPANESE && tmdbGenres?.contains(ANIMATION) == true) {
        return HomeCategoryKind.ANIME to HomeCategorySource.TMDB
      }
      if (omdbIsJapan && omdbGenres?.contains(ANIMATION) == true) {
        return HomeCategoryKind.ANIME to HomeCategorySource.OMDB
      }
      if (tmdbLanguage != null) return shelf(tmdbLanguage, kind) to HomeCategorySource.TMDB
      if (omdbLanguage != null) return shelf(omdbLanguage, kind) to HomeCategorySource.OMDB
      if (kind == Kind.SERIES && folders.hasAny(tvFolder)) {
        return HomeCategoryKind.TV_SERIES to HomeCategorySource.FOLDER
      }
      val folderLanguage =
        when {
          folders.hasAny(hindiFolder) -> HINDI
          folders.hasAny(koreanFolder) -> KOREAN
          folders.hasAny(englishFolder) -> ENGLISH
          else -> facts.language
        }
      if (folderLanguage != null) return shelf(folderLanguage, kind) to HomeCategorySource.FOLDER
      if (fileTokens.hasAny(animeFile)) return HomeCategoryKind.ANIME to HomeCategorySource.FILE_NAME
      if (fileTokens.hasAny(hindiFile)) return shelf(HINDI, kind) to HomeCategorySource.FILE_NAME
      if (fileTokens.hasAny(koreanFile)) return shelf(KOREAN, kind) to HomeCategorySource.FILE_NAME
      if (kind == Kind.SERIES) return HomeCategoryKind.TV_SERIES to HomeCategorySource.TYPE
      return null to null
    }

    val shelf = primary()
    val genres = LinkedHashSet<HomeCategoryKind>()
    val documentary =
      tmdbGenres?.contains(DOCUMENTARY)
        ?: omdbGenres?.contains(DOCUMENTARY)
        ?: (folders.hasAny(documentaryFolder) || fileTokens.hasAny(documentaryFile))
    if (documentary) genres.add(HomeCategoryKind.DOCUMENTARIES)
    val kids =
      tmdbGenres?.hasAny(kidsGenres)
        ?: omdbGenres?.hasAny(kidsGenres)
        ?: (folders.hasAny(kidsFolder) || fileTokens.hasAny(kidsFile))
    if (kids) genres.add(HomeCategoryKind.KIDS_AND_FAMILY)
    return HomeCategoryAssignment(shelf.first, shelf.second, genres)
  }

  private fun shelf(language: String, kind: Kind): HomeCategoryKind =
    if (kind == Kind.SERIES) {
      if (language == KOREAN) HomeCategoryKind.KOREAN_SERIES else HomeCategoryKind.TV_SERIES
    } else {
      when (language) {
        HINDI -> HomeCategoryKind.HINDI_MOVIES
        ENGLISH -> HomeCategoryKind.ENGLISH_MOVIES
        else -> HomeCategoryKind.OTHER_LANGUAGES
      }
    }

  private fun normalized(value: String?): String? = value?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }

  private fun known(value: String?): String? = value?.takeUnless { it in noLanguage }

  private fun available(value: String?): String? = value?.takeUnless { it.isEmpty() || it == "N/A" }

  private fun list(value: String?): List<String> = value?.split(',')?.mapNotNull(::normalized).orEmpty()

  private fun genreSet(names: List<String>): Set<String>? =
    names.mapNotNull(::normalized).toSet().takeIf { it.isNotEmpty() }

  private fun languageCode(name: String): String =
    when (name) {
      "english" -> ENGLISH
      "hindi" -> HINDI
      "korean" -> KOREAN
      "japanese" -> JAPANESE
      else -> name
    }

  private fun countryLanguage(name: String): String? =
    when (name) {
      "japan" -> JAPANESE
      "south korea", "korea" -> KOREAN
      else -> null
    }

  private fun keysOf(path: String): List<String> = path.split('/').mapNotNull(::folderKey)

  /** A whole folder name reduced to letters and numbers: "K-Drama" becomes "kdrama". */
  private fun folderKey(component: String): String? =
    lettersAndNumbers(component).joinToString("").takeIf { it.isNotEmpty() }
}

/** One title as a shelf sorts it. */
data class CategoryCandidate(
  val id: String,
  val name: String,
  val rating: Double,
  val assignment: HomeCategoryAssignment,
)

object HomeCategoryBuilder {
  private class Keyed(val id: String, val name: String, val folded: String, val rating: Double)

  private val order = Comparator<Keyed> { a, b ->
    var result = b.rating.compareTo(a.rating)
    if (result == 0) result = swiftCompare(a.folded, b.folded)
    if (result == 0) result = swiftCompare(a.name, b.name)
    if (result == 0) result = swiftCompare(a.id, b.id)
    result
  }

  /** Shelves with at least [minimum] titles, in the default order. */
  fun categories(
    candidates: Iterable<CategoryCandidate>,
    minimum: Int = HomeCategoryRules.MINIMUM_TITLE_COUNT,
  ): List<HomeCategory> {
    val buckets = HashMap<HomeCategoryKind, ArrayList<Keyed>>()
    for (candidate in candidates) {
      val assignment = candidate.assignment
      if (assignment.primary == null && assignment.genreShelves.isEmpty()) continue
      val keyed = Keyed(candidate.id, candidate.name, candidate.name.lowercase(), candidate.rating)
      assignment.primary?.let { buckets.getOrPut(it) { ArrayList() }.add(keyed) }
      for (shelf in assignment.genreShelves) buckets.getOrPut(shelf) { ArrayList() }.add(keyed)
    }
    return HomeCategoryKind.entries.mapNotNull { kind ->
      val members = buckets[kind] ?: return@mapNotNull null
      if (members.size < maxOf(1, minimum)) return@mapNotNull null
      members.sortWith(order)
      HomeCategory(kind, members.map { it.id })
    }
  }

  fun categoriesOf(
    titles: Iterable<Title>,
    movies: Map<String, OmdbEvidence> = emptyMap(),
  ): List<HomeCategory> =
    categories(
      titles.map {
        CategoryCandidate(
          it.id, it.displayName, it.metadata?.rating ?: 0.0,
          HomeCategoryClassifier.classify(it, movies[it.id]),
        )
      }
    )
}

/** Home sections the user can hide or move. [id] is the Swift raw value kept in preferences. */
enum class HomeSection(val id: String, val title: String) {
  TONIGHT("tonight", "Tonight"),
  CONTINUE_WATCHING("continueWatching", "Continue Watching"),
  BROWSE("browse", "Browse"),
  PINNED("pinned", "Pinned Categories"),
  NEW_EPISODES("newEpisodes", "New Episodes"),
  RECOMMENDED("recommended", "Recommended for You"),
  RECENT("recent", "Recently Added"),
  WATCHLIST("watchlist", "Watchlist"),
  TOP_RATED("topRated", "Top Rated Movies"),
  LATEST("latest", "Latest Releases"),
  COLLECTIONS("collections", "Your Collections"),
  CATEGORIES("categories", "Other Categories");

  companion object {
    fun fromId(id: String): HomeSection? = entries.firstOrNull { it.id == id }
  }
}

/** The sections under the Tonight line in the user's order; new sections keep their default place. */
fun HomeCategoryPreferences.arrangedSections(): List<HomeSection> {
  val movable = HomeSection.entries.filter { it != HomeSection.TONIGHT }
  val stored = sectionOrder ?: return movable
  val chosen = stored.mapNotNull(HomeSection::fromId).filter { it != HomeSection.TONIGHT }
  return chosen + movable.filter { it !in chosen }
}

fun HomeCategoryPreferences.isShown(section: HomeSection): Boolean = hiddenSections?.contains(section.id) != true

fun HomeCategoryPreferences.movingSection(section: HomeSection, offset: Int): HomeCategoryPreferences {
  val sections = arrangedSections().toMutableList()
  val index = sections.indexOf(section)
  if (index < 0 || index + offset !in sections.indices) return this
  sections[index] = sections[index + offset].also { sections[index + offset] = sections[index] }
  return copy(sectionOrder = sections.map { it.id })
}

fun HomeCategoryPreferences.settingSectionHidden(section: HomeSection, isHidden: Boolean): HomeCategoryPreferences {
  val result = hiddenSections.orEmpty().let { if (isHidden) it + section.id else it - section.id }
  return copy(hiddenSections = result.ifEmpty { null })
}

fun HomeCategoryPreferences.settingHidden(id: String, isHidden: Boolean): HomeCategoryPreferences =
  copy(hidden = if (isHidden) hidden + id else hidden - id)

fun HomeCategoryPreferences.settingPinned(id: String, isPinned: Boolean): HomeCategoryPreferences =
  copy(pinned = if (isPinned) pinned + id else pinned - id)

/** Stores a full order, typically the ids from the arranged list after a move. */
fun HomeCategoryPreferences.withOrder(ids: List<String>): HomeCategoryPreferences = copy(order = ids.distinct())

/** Moves one category to [destination] within [currentIds], the ids in their current arrangement. */
fun HomeCategoryPreferences.moving(id: String, destination: Int, currentIds: List<String>): HomeCategoryPreferences {
  val ids = currentIds.filter { it != id }.toMutableList()
  ids.add(destination.coerceIn(0, ids.size), id)
  return withOrder(ids)
}

/** Pinned categories come first, then the user's order. Hidden ones are kept for settings. */
fun HomeCategoryPreferences.arrange(categories: List<HomeCategory>): List<ArrangedHomeCategory> {
  val rank = HashMap<String, Int>()
  order.forEachIndexed { index, id -> rank.putIfAbsent(id, index) }
  return categories.withIndex()
    .sortedWith(
      compareBy<IndexedValue<HomeCategory>> { it.value.id !in pinned }
        .thenBy { rank[it.value.id] ?: (order.size + it.index) }
        .thenBy { it.index }
    )
    .map { (_, category) -> ArrangedHomeCategory(category, category.id in pinned, category.id in hidden) }
}
