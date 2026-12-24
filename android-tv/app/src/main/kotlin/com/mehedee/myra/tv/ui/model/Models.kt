package com.mehedee.myra.tv.ui.model

import com.mehedee.myra.tv.ui.theme.PlaneColour
import androidx.compose.runtime.Immutable
import com.mehedee.myra.tv.core.home.WorldLanguage
import com.mehedee.myra.tv.core.recommend.DiscoverySort
import com.mehedee.myra.tv.core.recommend.Thumb

/** Plain UI models. They carry display-ready values only; no Room, core or network types. */

/**
 * Artwork reference. [url] is loaded by Coil. When it is null (no metadata match, or sample mode)
 * the UI uses an optional pre-sized [drawable] or a generated cover in the two colours (ARGB) of the title.
 */
@Immutable
data class Art(val url: String? = null, val startColor: Long, val endColor: Long, val drawable: Int? = null, val overlayTitle: Boolean = false)

/** The artwork of the title [name]. The generated cover and the plane take their colour from the name. */
fun artOf(name: String, url: String? = null, drawable: Int? = null) =
  Art(url, PlaneColour.fallback(name), PlaneColour.diagonal(name), drawable)

enum class TitleKind { Movie, Series }

/** One title in a row or grid. */
@Immutable
data class TitleCard(
  /** Stable title ID (the grouping key, for example `movie|dune|2021`). */
  val id: String,
  val kind: TitleKind,
  val title: String,
  val poster: Art,
  val backdrop: Art,
  val year: Int? = null,
  /** Already formatted: "2 h 14 min" for a film, "S2 · E5" for a series. */
  val lengthLabel: String? = null,
  /** The running time of a film, or of one episode. */
  val minutes: Int? = null,
  /** Age or audience rating, for example "PG-13". */
  val rating: String? = null,
  /** Best quality token, for example "4K" or "1080p". */
  val quality: String? = null,
  val synopsis: String = "",
  val watchlisted: Boolean = false,
  val watched: Boolean = false,
  /** Set when playback of this title is in progress. */
  val resume: ResumeInfo? = null,
  /** Optional metadata. A score is distinct from an age rating. */
  val language: String? = null,
  val genre: String? = null,
  val score: String? = null,
  val yearRange: String? = null,
  /** A landscape crop for shelves. Defaults to the backdrop for remote sources. */
  val tile: Art? = null,
  /** Audio and subtitle languages of the release that plays; null when nothing is known. */
  val languages: LanguageInfo? = null,
  /** Discovery: how well it suits the viewer, 50 to 99, and why. Set on Discovery rows. */
  val match: Int? = null,
  val reason: String? = null,
)

/** What the hero, a focused card and a detail page say about one title. */
@Immutable
data class TitleInsight(
  val id: String,
  val match: Int? = null,
  val reason: String? = null,
  val tagline: String? = null,
  val overview: String = "",
  val certification: String? = null,
  val tmdbRating: String? = null,
  val year: Int? = null,
  val runtime: String? = null,
  val genres: List<String> = emptyList(),
  val directors: List<String> = emptyList(),
  val cast: List<String> = emptyList(),
  val hasTrailer: Boolean = false,
  /** The viewer's explicit thumb; stars alone leave this null. */
  val thumb: Thumb? = null,
)

/** A title that has just been finished and has no thumb yet. */
@Immutable
data class ThumbPrompt(val titleId: String, val title: String)

/**
 * Display-ready languages of one release. [audio] lists display names, the original language first.
 * Part 2 fills it from the real track list after the first play; until then the file names are the source.
 */
@Immutable
data class LanguageInfo(
  /** Card badge: "English · Hindi", "English + 2" or "Dual audio". Null with one language or none. */
  val badge: String? = null,
  val audio: List<String> = emptyList(),
  val subtitles: List<String> = emptyList(),
  /** Which language starts by itself, by the English rule: "Plays in English". */
  val plays: String? = null,
  /** "Dual audio" or "Multi audio" for the title page badge; null with one language or none. */
  val tag: String? = null,
)

/** The "Now" hero: the best next action. */
@Immutable
data class HeroItem(
  val card: TitleCard,
  /** Short reason shown above the title, for example "Continue watching" or "Tonight's pick". */
  val eyebrow: String,
)

/** In-progress state of a film or of the next episode of a series. */
@Immutable
data class ResumeInfo(
  /** Version (file) to play. */
  val versionId: String,
  /** 0..1. */
  val progress: Float,
  val remainingMinutes: Int,
  /** "S2 · E5" for an episode; null for a film. */
  val episodeLabel: String? = null,
  val episodeTitle: String? = null,
)

enum class RowStyle { Poster, Landscape, Tonight, Franchises, Browse }

/** One category of the library, such as "English Movies", as a Home tile. */
@Immutable
data class CategoryCard(
  val id: String,
  val name: String,
  /** How titles join it, in one or two plain sentences. */
  val rule: String,
  val count: Int,
  /** The poster and backdrop of its leading title. */
  val art: Art,
  val backdrop: Art,
  /** What it opens; null for the page of the Home category [id]. */
  val page: BrowseRequest? = null,
) {
  companion object {
    /** The [id] of the tile that lists every title. */
    const val ALL = "all"
  }
}

/** A category chip of the Movies or Series page. */
@Immutable
data class CategoryChip(val id: String, val name: String, val count: Int)

@Immutable
data class Mood(val id: String, val label: String)

/** One Home row. [items] is used by Poster and Landscape rows, [tonight] by the Tonight row, [franchises] by the Franchises row, [categories] by the Browse row. */
@Immutable
data class HomeRow(
  val id: String,
  val title: String,
  val style: RowStyle,
  val items: List<TitleCard> = emptyList(),
  /** Null until the evening is planned. */
  val tonight: TonightFeed? = null,
  val franchises: List<FranchiseCard> = emptyList(),
  val categories: List<CategoryCard> = emptyList(),
  /** What the "See All" tile at the end of the row opens; null for a row without one. */
  val seeAll: BrowseRequest? = null,
)

/** A browse page opened on one row's titles. A null [kind] lists films and series together. */
@Immutable
data class BrowseRequest(
  val title: String, val kind: TitleKind?, val filter: BrowseFilter,
  /** The order the viewer chose last on the page of [kind] replaces that of [filter], and a new one is saved. */
  val keepsSort: Boolean = false,
)

/** Home content: hero (null when the library is empty) and rows in Customise Home order. */
@Immutable
data class HomeFeed(val hero: HeroItem?, val rows: List<HomeRow>)

/** A library build under way: [done] of [total] titles read. [total] is 0 when it is not known. */
@Immutable
data class LibraryBuild(val done: Int, val total: Int) {
  /** 0 to 1, or null when [total] is unknown. */
  val fraction: Float? get() = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else null
}

/** One release (file) of a title or episode. */
@Immutable
data class VersionInfo(
  /** File URL string; the playback history key. */
  val id: String,
  /** "4K · HDR · WEB-DL". */
  val label: String,
  /** "14.2 GB · Living room server". */
  val detail: String,
)

@Immutable
data class TitleDetail(
  val card: TitleCard,
  val genres: List<String>,
  val cast: List<String>,
  /** The user's own rating, 0 (none) to 5. */
  val userStars: Int,
  val hasNote: Boolean,
  val hasTrailer: Boolean,
  /** Best release first. For a series this is empty; releases belong to episodes. */
  val versions: List<VersionInfo>,
  val moreLikeThis: List<TitleCard>,
  /** Series only: files that did not map to an episode. */
  val otherFiles: List<VersionInfo> = emptyList(),
  /** Series only: the in-progress or next unwatched episode. */
  val nextEpisode: EpisodeItem? = null,
  /** Optional longer description, private note and series artwork for the detail page. */
  val description: String? = null,
  val note: String? = null,
  val seriesBackdrop: Art? = null,
  /** Series only: new episodes show on Home. */
  val followed: Boolean = false,
  /** The resolutions of its releases, best first, such as "2160p". */
  val qualities: List<String> = emptyList(),
  /** The one of [qualities] the viewer asked to play always; null for the best. */
  val savedQuality: String? = null,
)

/** [episodeCount] includes known gaps. Available episodes exclude missing entries. */
@Immutable
data class SeasonInfo(val number: Int, val episodeCount: Int, val watchedCount: Int)

@Immutable
data class EpisodeItem(
  val id: String,
  val season: Int,
  val number: Int,
  val title: String,
  val runtimeMinutes: Int? = null,
  val synopsis: String = "",
  val still: Art? = null,
  /** 0..1; 0 when not started. */
  val progress: Float = 0f,
  val watched: Boolean = false,
  /** A gap in the numbering: shown dim, cannot be played. [versionId] is null. */
  val missing: Boolean = false,
  val versionId: String? = null,
)

/**
 * Player wiring: pass the ordered, unfiltered season from [LibraryUiSource.episodes].
 * Only the immediate successor can autoplay. A missing placeholder, a numbering gap,
 * or the end of the season stops playback until the viewer makes a choice.
 */
fun List<EpisodeItem>.nextForAutoplay(currentId: String): EpisodeItem? {
  val index = indexOfFirst { it.id == currentId }
  val current = getOrNull(index) ?: return null
  if (current.missing) return null
  return getOrNull(index + 1)?.takeIf {
    !it.missing && it.versionId != null && it.season == current.season && it.number == current.number + 1
  }
}

val pickMoods = listOf(
  Mood("any", "Any mood"), Mood("cosy", "Cosy"), Mood("thrilling", "Thrilling"),
  Mood("funny", "Funny"), Mood("mindBending", "Mind-bending"), Mood("feelGood", "Feel-good"),
  Mood("short", "Something short"), Mood("background", "Background"), Mood("learn", "Learn something"),
)

data class Pick(val card: TitleCard, val reason: String, val minutes: Int?)

/** What a grid page can be narrowed by, in the order its panel lists them. */
enum class Facet(
  val label: String,
  /** Only one value at a time. */
  val single: Boolean = false,
) {
  Kind("Movies or series", single = true),
  Category("Category"),
  Genre("Genre"),
  Language("Language"),
  Year("Year"),
  Quality("Quality"),
  Library("Library"),
  Source("Source"),
  Runtime("Runtime"),
  Rating("Minimum rating", single = true),
}

/** The order of a browse page, as Discovery v2 names them. The names are what is saved. */
enum class BrowseSort(val label: String, val key: DiscoverySort) {
  RECOMMENDED("Recommended", DiscoverySort.RECOMMENDED),
  MATCH("Match", DiscoverySort.MATCH),
  YOUR_RATING("Your rating", DiscoverySort.YOUR_RATING),
  TMDB_RATING("TMDB rating", DiscoverySort.TMDB_RATING),
  RECENT("Recently added", DiscoverySort.RECENTLY_ADDED),
  RELEASE_DATE("Release date", DiscoverySort.RELEASE_DATE),
  RUNTIME("Runtime", DiscoverySort.RUNTIME),
  NAME("A–Z", DiscoverySort.TITLE);

  companion object {
    /** A saved value: a name, ":reverse" after it when turned round. Older names map to their successors. */
    fun saved(value: String?): Pair<BrowseSort, Boolean> {
      val name = value?.substringBefore(':')
      val sort = when (name) {
        "RATING" -> TMDB_RATING
        "YEAR" -> RELEASE_DATE
        else -> entries.firstOrNull { it.name == name } ?: RECENT
      }
      return sort to (value?.endsWith(":reverse") == true)
    }
  }
}

/** The running times to filter by, as the panel names them. */
enum class RuntimeRange(val label: String, val minutes: IntRange) {
  SHORT("Under 90 min", 0..89),
  FEATURE("90–120 min", 90..120),
  LONG("Over 2 hours", 121..Int.MAX_VALUE);

  companion object {
    fun of(minutes: Int): RuntimeRange = entries.firstOrNull { minutes in it.minutes } ?: SHORT
  }
}

/** The ratings to filter by. A title of 8.2 has all three. */
enum class RatingStep(val label: String, val least: Double) {
  SIX("Rated 6+", 6.0), SEVEN("Rated 7+", 7.0), EIGHT("Rated 8+", 8.0)
}

/** What a page is about, beyond its films or series: the rule of a row or a genre. The viewer cannot take it off. */
@Immutable
data class PageRule(
  val genre: String? = null,
  val library: String? = null,
  /** Only titles known to be no longer than this. */
  val maxMinutes: Int? = null,
  val minRating: Double? = null,
  val votes: IntRange? = null,
)

/** The set of titles of a grid page, its order, and what the viewer narrowed it by. */
data class BrowseFilter(
  /** The viewer's choice. Facets combine with AND, the values within one with OR. */
  val values: Map<Facet, Set<String>> = emptyMap(),
  /** The viewer's choice too. */
  val unwatchedOnly: Boolean = false,
  val sort: BrowseSort = BrowseSort.RECENT,
  val reverse: Boolean = false,
  // The page.
  /** Only titles of this World language, films and series together. */
  val world: WorldLanguage? = null,
  /** Films and series together. */
  val allKinds: Boolean = false,
  /** Only titles like this one, the closest first while the sort stays Recommended. */
  val similarTo: String? = null,
  /** A suggestion row's list: what Home would never suggest (watched, turned down) stays out. */
  val suggested: Boolean = false,
  /** Only titles of this Home category, by its id. */
  val shelf: String? = null,
  /** Leaves out the titles of the World page, as Home does. */
  val withoutWorld: Boolean = false,
  val rule: PageRule = PageRule(),
) {
  /** The number on the button: every chosen value and "Hide watched". */
  val activeCount: Int get() = values.values.sumOf { it.size } + if (unwatchedOnly) 1 else 0

  /** Everything the viewer chose off, in the same order and on the same set of titles. */
  fun cleared() = copy(values = emptyMap(), unwatchedOnly = false)

  /** What is on, in plain words: "Hindi, 2024". Empty when nothing is. */
  val summary: String
    get() = (Facet.entries.flatMap { values[it].orEmpty() } + listOfNotNull("not watched".takeIf { unwatchedOnly })).joinToString(", ")
}
