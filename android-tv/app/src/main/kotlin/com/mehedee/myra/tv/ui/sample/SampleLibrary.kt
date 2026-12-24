package com.mehedee.myra.tv.ui.sample

import com.mehedee.myra.tv.ui.model.TitleChoices
import androidx.paging.*
import com.mehedee.myra.tv.R
import com.mehedee.myra.tv.core.home.HomeCategoryKind
import com.mehedee.myra.tv.core.home.HomeCategoryRules
import com.mehedee.myra.tv.core.home.WorldLanguage
import com.mehedee.myra.tv.core.home.isWorld
import com.mehedee.myra.tv.core.home.FacetTally
import com.mehedee.myra.tv.core.recommend.KindDiscovery
import com.mehedee.myra.tv.library.MOVIES
import com.mehedee.myra.tv.library.SERIES
import com.mehedee.myra.tv.library.allTitlesTile
import com.mehedee.myra.tv.library.decadeOf
import com.mehedee.myra.tv.library.genreTiles
import com.mehedee.myra.tv.library.newestYearFirst
import com.mehedee.myra.tv.library.seeAll
import com.mehedee.myra.tv.library.withTiles
import com.mehedee.myra.tv.ui.model.KindFeed
import com.mehedee.myra.tv.ui.model.RatingStep
import com.mehedee.myra.tv.ui.model.RuntimeRange
import com.mehedee.myra.tv.library.categoryPage
import com.mehedee.myra.tv.ui.model.BrowseOptions
import com.mehedee.myra.tv.ui.model.FacetValue
import com.mehedee.myra.tv.ui.model.CategoryCard
import com.mehedee.myra.tv.ui.model.CategoryChip
import com.mehedee.myra.tv.ui.model.Art
import com.mehedee.myra.tv.ui.model.artOf
import com.mehedee.myra.tv.ui.model.BrowseFilter
import com.mehedee.myra.tv.ui.model.EpisodeItem
import com.mehedee.myra.tv.ui.franchise.nextEntry
import com.mehedee.myra.tv.ui.model.Facet
import com.mehedee.myra.tv.ui.model.FranchiseCard
import com.mehedee.myra.tv.ui.model.FranchiseDetail
import com.mehedee.myra.tv.ui.model.FranchiseEntry
import com.mehedee.myra.tv.ui.model.FranchiseKind
import com.mehedee.myra.tv.ui.model.FranchiseLink
import com.mehedee.myra.tv.ui.model.FranchiseStatus
import com.mehedee.myra.tv.ui.model.HeroItem
import com.mehedee.myra.tv.ui.model.HomeFeed
import com.mehedee.myra.tv.ui.model.HomeRow
import com.mehedee.myra.tv.ui.model.LibraryPages
import com.mehedee.myra.tv.ui.model.LibraryUiSource
import com.mehedee.myra.tv.ui.model.Pick
import com.mehedee.myra.tv.ui.model.RatingWriter
import com.mehedee.myra.tv.ui.model.ResumeInfo
import com.mehedee.myra.tv.ui.model.RowStyle
import com.mehedee.myra.tv.ui.model.SeasonInfo
import com.mehedee.myra.tv.ui.model.TitleCard
import com.mehedee.myra.tv.ui.model.TitleDetail
import com.mehedee.myra.tv.ui.model.TitleKind
import com.mehedee.myra.tv.ui.model.LanguageInfo
import com.mehedee.myra.tv.ui.model.VersionInfo
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import com.mehedee.myra.tv.ui.model.TitleInsight
import com.mehedee.myra.tv.core.recommend.Thumb
import kotlinx.coroutines.flow.flatMapLatest
import com.mehedee.myra.tv.core.recommend.TonightPlanner
import com.mehedee.myra.tv.ui.model.TonightChoice
import com.mehedee.myra.tv.ui.model.BrowsePage
import com.mehedee.myra.tv.ui.model.GridTitles
import com.mehedee.myra.tv.ui.model.TonightFeed
import com.mehedee.myra.tv.ui.model.about
import com.mehedee.myra.tv.ui.model.feed
import com.mehedee.myra.tv.ui.model.finishAfter
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.random.Random
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/** In-memory sample data. Invented titles, bundled artwork, no network. */
class SampleLibrary(
  private val withFranchises: Boolean = false,
  /** The evening of the screenshots, 20:18 UTC. */
  private val clock: () -> Long = { 1_761_077_880_000 },
  private val zone: ZoneId = ZoneOffset.UTC,
  /** False: nothing was ever played, for Insights. */
  private val history: Boolean = true,
  /** Titles that TMDB was not asked about yet, for Needs Attention. */
  private val waiting: Int = 0,
) : LibraryUiSource, TitleChoices, RatingWriter, LibraryPages {
  private data class State(
    val watchlist: List<String>,
    val watched: Set<String>,
    val watchedEpisodes: Set<String>,
    val ratings: Map<String, Int> = emptyMap(),
    val tonight: TonightChoice = TonightChoice(),
    val deferred: Set<String> = emptySet(),
    val hiddenFranchises: Set<String> = emptySet(),
    val followed: Set<String> = emptySet(),
    val notes: Map<String, String> = emptyMap(),
    val qualities: Map<String, String> = emptyMap(),
    /** Titles taken off Continue Watching. */
    val cleared: Set<String> = emptySet(),
  )

  private val movies = listOf(
    "The Last Orbit", "Monsoon Letters", "North of Winter", "Paper Boats", "Paper Lanterns",
    "Northbound", "The Last Cartographer", "Ember Season", "Low Tide", "Orbit of Small Things",
    "The Glassblower", "Copper Sky", "Distant Letters", "Second Lantern", "Static Bloom",
    "The Long Acre", "Winter in Dhaka", "Winter Song", "Harbour Lights", "Blue Hour", "The Ninth Bridge",
    "Saffron Station", "Cold Signal", "River of Names", "The Borrowed Summer", "Hollow Crown Road",
    "Tidewater", "A Map of Rain", "The Kite Makers", "Dust and Marigold", "Silent Engine",
    "Far Shore", "The Clockmender", "Red Terrace", "Midnight Orchard", "Open Water",
    "The Lighthouse Year", "Velvet Alley", "Thin Ice Society", "Morning Freight", "Echo Valley",
    "The Paper Kingdom", "Sunday at the Pier", "Iron Meadow", "Lantern Hill",
  )
  private val shows = listOf(
    "Ember Tide", "Seoul After Dark", "Red Temple", "Quiet Frequency", "Cedar House",
    "The Ferryman's Ledger", "Underpass", "Glasswing", "Old Quarter", "Signal Hill",
    "The Apiary", "Monday Kitchen", "Deep Field", "Lowland", "The Archivist", "Night Shift Radio",
  )
  private val genres = listOf("Drama", "Action", "Comedy", "Thriller", "Mystery", "Adventure", "Sci-Fi")
  private val synopses = listOf(
    "A harbour pilot finds a ledger that names every boat lost in forty years, including one that has not sailed yet.",
    "Two estranged sisters drive the coast road to sell their father's workshop and argue about what it was for.",
    "When the night ferry stops between islands, the passengers have until dawn to agree on what they saw.",
    "A retired mapmaker is asked to redraw a town that the sea has already taken, street by remembered street.",
    "An overnight radio host starts receiving calls from a number that was disconnected nine years ago.",
    "A small kitchen fights to keep its licence while the city rebuilds the market around it.",
  )

  private val catalogue: List<TitleCard> = movies.mapIndexed { i, name -> card(name, TitleKind.Movie, i) } +
    shows.mapIndexed { i, name -> card(name, TitleKind.Series, i + 3) }
  private val byId = catalogue.associateBy { it.id }
  private val series = catalogue.filter { it.kind == TitleKind.Series }
  private val films = catalogue.filter { it.kind == TitleKind.Movie }

  private fun card(name: String, kind: TitleKind, i: Int): TitleCard {
    fun art(drawable: Int? = null) = artOf(name, drawable = drawable)
    val series = kind == TitleKind.Series
    val year = when (name) {
      "Ember Tide" -> 2018
      "Red Temple" -> 2022
      "Monsoon Letters", "Paper Boats" -> 2024
      "The Last Orbit", "Seoul After Dark" -> 2025
      "North of Winter", "Winter in Dhaka" -> 2023
      "Winter Song" -> 2024
      else -> 2012 + (i * 5) % 14
    }
    val id = if (series) "series|${name.lowercase()}|" else "movie|${name.lowercase()}|$year"
    val minutes = 92 + (i * 13) % 58
    val base = TitleCard(
      id = id,
      kind = kind,
      title = name,
      poster = art(),
      backdrop = art(),
      year = year,
      lengthLabel = if (series) "${1 + i % 3} seasons" else listOfNotNull("${minutes / 60} h", "${minutes % 60} min".takeIf { minutes % 60 > 0 }).joinToString(" "),
      minutes = if (series) 44 else minutes,
      rating = listOf("PG", "PG-13", "TV-14", "R")[i % 4],
      quality = listOf("4K", "1080p", "1080p", "720p")[i % 4],
      synopsis = synopses[i % synopses.size],
      language = "English", genre = (genres + "Documentary")[i % 8],
    )
    val featured = base.copy(rating = null, quality = "4K")
    return when (name) {
      "Ember Tide" -> featured.copy(
        yearRange = "2018–2025", score = "8.6", genre = "Mystery", lengthLabel = "8 seasons",
        synopsis = "A signal from the abandoned lighthouse draws Mira back to the island she left behind.",
        backdrop = art(R.drawable.sample_ember), tile = art(R.drawable.sample_ember_tile),
      )
      "The Last Orbit" -> featured.copy(
        lengthLabel = "2h 04m", minutes = 124, genre = "Sci-Fi", score = "8.4",
        synopsis = "One astronaut has a final chance to bring the lost crew of the Kepler home.",
        backdrop = art(R.drawable.sample_orbit), tile = art(R.drawable.sample_orbit_tile),
        poster = art(R.drawable.sample_orbit_poster),
        languages = LanguageInfo(
          badge = "English · Hindi", audio = listOf("English", "Hindi"), subtitles = listOf("English", "Bangla"),
          plays = "Plays in English", tag = "Dual audio",
        ),
      )
      "Paper Lanterns" -> base.copy(languages = LanguageInfo(badge = "Dual audio", tag = "Dual audio"))
      "Monsoon Letters" -> featured.copy(
        genre = "Romance", lengthLabel = "1h 38m", minutes = 98, score = "8.1",
        synopsis = "When a letter arrives twenty years late, two old friends retrace a rainy summer through Dhaka.",
        language = "Bangla", backdrop = art(R.drawable.sample_letters),
        tile = art(R.drawable.sample_letters_tile), poster = art(R.drawable.sample_letters_poster),
      )
      "North of Winter" -> featured.copy(
        backdrop = art(R.drawable.sample_winter), tile = art(R.drawable.sample_winter_tile),
        poster = art(R.drawable.sample_winter_poster),
        languages = LanguageInfo(badge = "English + 2", audio = listOf("English", "Hindi", "Tamil"), tag = "Multi audio"),
      )
      "Winter in Dhaka" -> featured.copy(
        language = "Bangla", backdrop = art(R.drawable.sample_letters),
        poster = art(R.drawable.sample_letters_tile).copy(overlayTitle = true),
      )
      "Winter Song", "Paper Boats" -> featured.copy(language = "Malayalam")
      "Seoul After Dark" -> featured.copy(
        language = "Korean", backdrop = art(R.drawable.sample_seoul),
        tile = art(R.drawable.sample_seoul_tile), poster = art(R.drawable.sample_seoul_poster),
      )
      "Red Temple" -> featured.copy(
        language = "Japanese", backdrop = art(R.drawable.sample_temple),
        tile = art(R.drawable.sample_temple_tile), poster = art(R.drawable.sample_temple_poster),
      )
      // One film that nothing gives a language.
      "Thin Ice Society" -> base.copy(language = null)
      else -> base
    }
  }

  private val libraryNames = listOf("English 1080p", "Hindi", "Bangla", "South Indian", "Korean", "Animation", "IMDb Top 250")

  /** Which sample library holds a title. */
  private fun library(card: TitleCard): String = when (card.language) {
    "Bangla" -> "Bangla"
    "Korean" -> "Korean"
    "Malayalam" -> "South Indian"
    "Japanese" -> "Animation"
    else -> when (films.indexOf(card) % 9) {
      5 -> "Hindi"
      7 -> "IMDb Top 250"
      8 -> "Animation"
      else -> "English 1080p"
    }
  }

  /** The World page of a title; null for what Home shows. */
  private fun worldOf(card: TitleCard): WorldLanguage? = when (library(card)) {
    "Hindi" -> WorldLanguage.HINDI
    "South Indian" -> WorldLanguage.SOUTH_INDIAN
    "Bangla" -> WorldLanguage.BANGLA
    "Korean" -> WorldLanguage.KOREAN
    else -> null
  }

  /** The Home categories of a title, as the real classifier would file it. */
  private fun shelvesOf(card: TitleCard): Set<HomeCategoryKind> = buildSet {
    val library = library(card)
    add(
      when {
        card.language == "Japanese" -> HomeCategoryKind.ANIME
        card.kind == TitleKind.Series -> if (library == "Korean") HomeCategoryKind.KOREAN_SERIES else HomeCategoryKind.TV_SERIES
        library == "Hindi" -> HomeCategoryKind.HINDI_MOVIES
        card.language != null && card.language != "English" -> HomeCategoryKind.OTHER_LANGUAGES
        else -> HomeCategoryKind.ENGLISH_MOVIES
      }
    )
    if (card.genre == "Documentary") add(HomeCategoryKind.DOCUMENTARIES)
    if (library == "Animation") add(HomeCategoryKind.KIDS_AND_FAMILY)
  }

  override fun categories(kind: TitleKind) = flowOf(HomeCategoryKind.entries.mapNotNull { category ->
    catalogue.count { it.kind == kind && category in shelvesOf(it) }.takeIf { it > 0 }?.let { CategoryChip(category.id, category.displayName, it) }
  })

  private fun episodeId(titleId: String, season: Int, episode: Int) = "$titleId#s${season}e$episode"

  /** Fixed in-progress state: (title, progress, minutes left, episode). */
  private val inProgress: Map<String, ResumeInfo> by lazy {
    listOf(
      series[0] to ResumeInfo(episodeId(series[0].id, 4, 5), .36f, 28, "S4 E5", "The Lightkeeper"),
      films[1] to ResumeInfo("${films[1].id}#v1", .61f, 38),
      series[1] to ResumeInfo(episodeId(series[1].id, 1, 3), .48f, 24, "S1 E3"),
      films[2] to ResumeInfo("${films[2].id}#v1", .55f, 52),
      series[2] to ResumeInfo(episodeId(series[2].id, 2, 8), .78f, 9, "S2 E8"),
    ).associate { (c, r) -> c.id to r }
  }

  private val state = MutableStateFlow(
    State(
      watchlist = listOf(films[6], series[2], films[11], films[19], series[5], films[27], films[3], films[1]).map { it.id },
      watched = setOf(films[9].id, films[14].id),
      watchedEpisodes = buildSet {
        for (show in series.take(3)) {
          val resume = inProgress.getValue(show.id)
          for (season in 1..seasonCount(show)) {
            for (e in 1..10) {
              val id = episodeId(show.id, season, e)
              if (id == resume.versionId) break
              add(id)
            }
            if (resume.versionId.startsWith("${show.id}#s$season")) break
          }
        }
      },
    )
  )

  private fun State.decorate(card: TitleCard): TitleCard {
    val resume = inProgress[card.id]?.takeIf { card.id !in watched && card.id !in cleared && it.versionId !in watchedEpisodes }
    return card.copy(
      watchlisted = card.id in watchlist,
      watched = card.id in watched,
      resume = resume,
      lengthLabel = resume?.episodeLabel ?: card.lengthLabel,
    )
  }

  override fun home(): Flow<HomeFeed> = state.map { s ->
    val upNext = inProgress.keys.map { s.decorate(byId.getValue(it)) }.filter { it.resume != null }
    fun cards(list: List<TitleCard>) = list.map { s.decorate(it) }
    // World titles have their own page, so Home rows never hold them. Continue Watching and Watchlist may.
    val recommended = (listOf(films[0], series[2], films[1], films[2], films[3], series[1]) + films.drop(20).take(12))
      .filter { worldOf(it) == null }
    fun posters(id: String, title: String, list: List<TitleCard>) =
      HomeRow(id, title, RowStyle.Poster, cards(list.filter { worldOf(it) == null }))
    val kinds = HomeCategoryKind.entries.filter { kind -> !kind.isWorld && catalogue.any { kind in shelvesOf(it) } }
    // The order of the real Home: Tonight, the category tiles, suggestions and lists, then each category.
    val rows = listOf(
      HomeRow("upnext", "Continue Watching", RowStyle.Landscape, upNext.drop(1)),
      HomeRow("tonight", "Tonight", RowStyle.Tonight),
      HomeRow("browse", "Browse", RowStyle.Browse, categories = kinds.mapIndexed { i, kind ->
        val members = catalogue.filter { kind in shelvesOf(it) }
        val lead = members[i % members.size]
        CategoryCard(kind.id, kind.displayName, kind.about, members.size, lead.poster, lead.backdrop)
      } + allTitlesTile(catalogue.size)),
      posters("recommended", "Recommended for You", recommended.drop(1)),
      posters("recent", "New on your servers", recommended),
      HomeRow("watchlist", "Watchlist", RowStyle.Poster, s.watchlist.map { s.decorate(byId.getValue(it)) }),
      posters("topRated", "Top rated", catalogue.filter { (it.score?.toDoubleOrNull() ?: 0.0) >= 7.5 } + series.drop(3).take(6)),
      posters("lib-imdb-top-250", "IMDb Top 250", films.filter { library(it) == "IMDb Top 250" }),
      posters("latest", "Latest Releases", catalogue.sortedByDescending { it.year }.take(20)),
    ) + kinds.filter { kind -> catalogue.count { kind in shelvesOf(it) } >= HomeCategoryRules.MINIMUM_TITLE_COUNT }.map { kind ->
      posters(kind.id, kind.displayName, catalogue.filter { kind in shelvesOf(it) }.take(20)).copy(seeAll = categoryPage(kind.id, kind.displayName))
    }
    val hero = (upNext.firstOrNull() ?: s.decorate(recommended.first())).let {
      HeroItem(it, if (it.resume != null) "Continue watching" else "Tonight's pick")
    }
    HomeFeed(hero, rows.filter { it.style == RowStyle.Tonight || it.items.isNotEmpty() || it.categories.isNotEmpty() })
  }

  private val pages by lazy {
    SamplePages(catalogue, state.map { it.watched }, { id -> state.map { it.decorate(byId.getValue(id)) } }, history, waiting)
  }
  override val collections get() = pages.collections
  override val attention get() = pages.attention
  override val insights get() = pages.insights
  override suspend fun clearContinueWatching(titleId: String?) =
    state.update { it.copy(cleared = if (titleId == null) inProgress.keys.toSet() else it.cleared + titleId) }

  override fun title(titleId: String): Flow<TitleDetail?> = state.map { s ->
    val base = byId[titleId] ?: return@map null
    val i = catalogue.indexOf(base)
    val isSeries = base.kind == TitleKind.Series
    val next = if (isSeries) {
      (1..seasonCount(base)).asSequence().flatMap { episodeList(s, base, it).asSequence() }
        .firstOrNull { !it.missing && !it.watched }
    } else null
    val orbit = base == films.first()
    val note = (s.notes[titleId] ?: "Watch again with the family.".takeIf { i % 4 == 0 })?.ifEmpty { null }
    TitleDetail(
      card = s.decorate(base),
      genres = if (orbit) listOf("Science fiction", "Drama") else listOf(genres[i % genres.size], genres[(i + 3) % genres.size]),
      cast = if (orbit) listOf("Ana Silva", "Dev Roy", "Lee Jin") else listOf("Mira Solano", "Devon Achebe", "Rafiq Anwar", "Lena Vogel"),
      userStars = s.ratings[titleId] ?: if (i % 3 == 0) 4 else 0,
      hasNote = note != null,
      hasTrailer = true,
      versions = if (isSeries) emptyList() else versionList(base),
      description = if (orbit) base.synopsis + " But their distress call is coming from a planet that no longer exists." else null,
      note = note,
      followed = titleId in s.followed,
      qualities = if (isSeries) listOf("2160p", "1080p") else versionList(base).map { it.label.substringBefore(" ").replace("4K", "2160p") },
      savedQuality = s.qualities[titleId],
      seriesBackdrop = if (base == series.first()) artOf(base.title, drawable = R.drawable.sample_ember_series) else null,
      moreLikeThis = if (orbit) listOf(films[2], series[1], series[0], series[2], films[1]).map { s.decorate(it) }
      else catalogue.filter { it.kind == base.kind && it.id != base.id }
        .let { list -> List(minOf(12, list.size)) { list[(i + 1 + it * 3) % list.size] } }
        .distinctBy { it.id }.map { s.decorate(it) },
      otherFiles = if (isSeries) listOf(VersionInfo("$titleId#extra1", "Behind the scenes.mkv", "640 MB"), VersionInfo("$titleId#extra2", "Trailer compilation.mp4", "210 MB")) else emptyList(),
      nextEpisode = next,
    )
  }

  private fun versionList(card: TitleCard) = listOf(
    VersionInfo("${card.id}#v1", "4K · HDR · WEB-DL", "14.2 GB · Living room server"),
    VersionInfo("${card.id}#v2", "1080p · BluRay", "8.6 GB · Living room server"),
    VersionInfo("${card.id}#v3", "720p · WEB", "2.1 GB · Archive"),
  ).take(if (card.id == films.first().id) 2 else if (card.quality == "4K") 3 else 1)

  private fun seasonCount(card: TitleCard) = if (card == series.first()) 8 else if (card in series.take(4)) 3 else 1 + series.indexOf(card) % 3

  private fun episodeList(s: State, show: TitleCard, season: Int): List<EpisodeItem> {
    val names = listOf("Arrivals", "The Manifest", "Ballast", "Fog Warning", "The Bear", "Slack Water", "Night Count", "Landfall")
    val resume = inProgress[show.id]
    return (1..10).map { n ->
      val id = episodeId(show.id, season, n)
      val missing = season == 4 && n == 6
      EpisodeItem(
        id = id,
        season = season,
        number = n,
        title = when (n) {
          4 -> "The Crossing"
          5 -> "The Lightkeeper"
          else -> names[(n - 1 + (season - 1) * 3) % names.size]
        },
        runtimeMinutes = if (missing) null else if (n == 5) 44 else 42,
        synopsis = if (missing) "" else if (n == 4) "Mira traces the signal to an old ferry route." else synopses[(n + season) % synopses.size],
        still = when {
          show != series.first() -> show.tile
          n % 2 == 0 -> artOf("Crossing", drawable = R.drawable.sample_crossing)
          else -> artOf("Lightkeeper", drawable = R.drawable.sample_lightkeeper)
        },
        progress = if (resume?.versionId == id && id !in s.watchedEpisodes) resume.progress else 0f,
        watched = id in s.watchedEpisodes,
        missing = missing,
        versionId = if (missing) null else id,
      )
    }
  }

  override fun seasons(titleId: String): Flow<List<SeasonInfo>> = state.map { s ->
    val show = byId[titleId]?.takeIf { it.kind == TitleKind.Series } ?: return@map emptyList()
    (1..seasonCount(show)).map { n ->
      val episodes = episodeList(s, show, n)
      SeasonInfo(n, episodes.size, episodes.count { it.watched })
    }
  }

  override fun episodes(titleId: String, season: Int): Flow<List<EpisodeItem>> = state.map { s ->
    byId[titleId]?.let { episodeList(s, it, season) }.orEmpty()
  }

  override fun watchlist(): Flow<List<TitleCard>> = state.map { s -> s.watchlist.map { s.decorate(byId.getValue(it)) } }

  override fun indexingStatus(): Flow<String?> = flowOf(null)

  override suspend fun versions(titleId: String): List<VersionInfo> {
    val card = byId[titleId] ?: return emptyList()
    return versionList(card)
  }

  override suspend fun toggleWatchlist(titleId: String) = state.update {
    it.copy(watchlist = if (titleId in it.watchlist) it.watchlist - titleId else listOf(titleId) + it.watchlist)
  }

  override suspend fun setWatched(titleId: String, watched: Boolean, episodeId: String?) = state.update { s ->
    if (episodeId != null) {
      s.copy(watchedEpisodes = if (watched) s.watchedEpisodes + episodeId else s.watchedEpisodes - episodeId)
    } else {
      s.copy(watched = if (watched) s.watched + titleId else s.watched - titleId)
    }
  }

  override suspend fun setRating(titleId: String, stars: Int) = state.update {
    it.copy(ratings = it.ratings + (titleId to stars.coerceIn(0, 5)))
  }

  override suspend fun isFollowed(titleId: String) = titleId in state.value.followed
  override suspend fun setFollowed(titleId: String, followed: Boolean) =
    state.update { it.copy(followed = if (followed) it.followed + titleId else it.followed - titleId) }
  override suspend fun setNote(titleId: String, text: String) = state.update { it.copy(notes = it.notes + (titleId to text.trim())) }
  override suspend fun setQuality(titleId: String, quality: String?) =
    state.update { it.copy(qualities = if (quality == null) it.qualities - titleId else it.qualities + (titleId to quality)) }

  override suspend fun changeTonight(change: (TonightChoice) -> TonightChoice) =
    state.update { it.copy(tonight = change(it.tonight)) }

  override fun tonight(): Flow<TonightFeed?> {
    val minutes = flow {
      while (true) {
        emit(clock())
        delay(60_000 - clock() % 60_000)
      }
    }
    return combine(state, minutes) { s, now ->
      val wanted = s.tonight
      fun free(card: TitleCard) = worldOf(card) == null && card.id !in s.watched && card.id !in s.deferred
      val unfinished = inProgress.keys.map { s.decorate(byId.getValue(it)) }.firstOrNull { it.resume != null && free(it) }
      val others = films.filter { free(it) && it.id != unfinished?.id && it.suits(wanted.mood) }
        .let { list -> if (wanted.shuffle == 0L) list else list.shuffled(Random(wanted.shuffle)) }
      val candidates = listOfNotNull(unfinished?.let { TonightPlanner.Candidate(it.id, it.resume!!.remainingMinutes, true) }) +
        others.map { card ->
          val resume = s.decorate(card).resume
          TonightPlanner.Candidate(card.id, resume?.remainingMinutes ?: minutes(card), resume != null)
        }
      TonightPlanner.fit(candidates, now, wanted.finishAfter(now)).feed(wanted, zone, byId.mapValues { s.decorate(it.value) })
    }.distinctUntilChanged()
  }

  // Franchises: invented universes and series over the sample titles, for screenshots and demo mode.

  /** One entry of a sample franchise: a sample title, or a name that is not on the servers. */
  private class Part(val index: Int? = null, val series: Boolean = false, val name: String? = null, val year: Int? = null, val upcoming: Boolean = false)

  private class Spec(
    val id: String, val name: String, val kind: FranchiseKind, val language: String, val art: Art,
    val overview: String?, val story: List<Int>? = null, val watchedFirst: Int = 0, val parts: List<Part>,
  )

  private fun slice(from: Int, count: Int) = (from until from + count).map { Part(it) }

  private val franchiseSpecs: List<Spec> by lazy {
    listOf(
      Spec(
        "orbital", "Orbital Universe", FranchiseKind.UNIVERSE, "English", artOf("Orbital Universe", drawable = R.drawable.sample_orbit),
        "One story told across eleven films. Start anywhere, or follow the order below.",
        story = listOf(4, 1, 2, 5, 3, 6, 8, 7, 9, 10, 11), watchedFirst = 3,
        parts = listOf(
          Part(3), Part(4), Part(name = "The Green Titan", year = 2008), Part(5), Part(0), Part(0, series = true),
          Part(6), Part(name = "Star Wardens", year = 2014), Part(7), Part(8), Part(name = "Orbit Rising", year = 2027, upcoming = true),
        ),
      ),
      Spec("harbour", "Harbour Cop Universe", FranchiseKind.UNIVERSE, "Hindi", artOf("Harbour Cop Universe"), null, watchedFirst = 3, parts = slice(10, 7)),
      Spec("night", "Night Market Universe", FranchiseKind.UNIVERSE, "Tamil", artOf("Night Market Universe"), null, watchedFirst = 1, parts = slice(17, 4)),
      Spec("spy", "Spy Wing Universe", FranchiseKind.UNIVERSE, "Hindi", artOf("Spy Wing Universe"), null, parts = slice(21, 5)),
      Spec("rudra", "Detective Rudra", FranchiseKind.SERIES, "Bangla", artOf("Detective Rudra"), null, watchedFirst = 2, parts = slice(26, 6)),
      Spec("ghost", "Ghost Train", FranchiseKind.SERIES, "Korean", artOf("Ghost Train"), null, watchedFirst = 2, parts = slice(32, 2)),
      Spec("kingdom", "Kingdom of Ash", FranchiseKind.SERIES, "Telugu", artOf("Kingdom of Ash"), null, parts = slice(34, 3)),
      Spec("madroad", "Mad Road", FranchiseKind.SERIES, "English", artOf("Mad Road"), null, watchedFirst = 1, parts = slice(37, 4)),
    )
  }

  private fun Spec.detail(s: State): FranchiseDetail {
    var onServerSeen = 0
    val entries = parts.mapIndexed { i, part ->
      val base = part.index?.let { if (part.series) series[it] else films[it] }
      val card = base?.let { s.decorate(it) }
      val presetWatched = base != null && !part.series && onServerSeen < watchedFirst
      if (base != null) onServerSeen++
      val status = when {
        part.upcoming -> FranchiseStatus.UPCOMING
        card == null -> FranchiseStatus.NOT_ON_SERVERS
        card.watched || presetWatched -> FranchiseStatus.WATCHED
        card.resume != null -> FranchiseStatus.IN_PROGRESS
        else -> FranchiseStatus.UNWATCHED
      }
      FranchiseEntry(
        position = i + 1, storyPosition = story?.getOrNull(i), tmdbId = "$id${i + 1}".hashCode(), titleId = card?.id,
        title = card?.title ?: part.name.orEmpty(), year = card?.year ?: part.year, status = status,
        progress = card?.resume?.progress, isSeries = part.series, card = card?.let { c ->
          if (status == FranchiseStatus.WATCHED) c.copy(watched = true) else c
        },
      )
    }
    val years = entries.mapNotNull { it.year }
    val next = nextEntry(entries)
    return FranchiseDetail(
      id = id, name = name, kind = kind, art = art, languageLabel = language,
      onServer = entries.count { it.titleId != null }, watched = entries.count { it.status == FranchiseStatus.WATCHED },
      nextTitleId = next?.titleId, nextLabel = next?.title, overview = overview,
      years = years.takeIf { it.size > 1 }?.let { "${it.min()} \u2013 ${it.max()}" }, hasStoryOrder = story != null, entries = entries,
      firstYear = years.minOrNull(), lastYear = years.maxOrNull(),
    )
  }

  override fun franchises(): Flow<List<FranchiseCard>> =
    if (!withFranchises) flowOf(emptyList())
    else state.map { s -> franchiseSpecs.filter { it.id !in s.hiddenFranchises }.map { it.detail(s).card } }

  override fun hiddenFranchises(): Flow<List<FranchiseCard>> =
    if (!withFranchises) flowOf(emptyList())
    else state.map { s -> franchiseSpecs.filter { it.id in s.hiddenFranchises }.map { it.detail(s).card } }

  override fun franchise(id: String): Flow<FranchiseDetail?> = state.map { s ->
    franchiseSpecs.firstOrNull { it.id == id }?.takeIf { withFranchises }?.detail(s)
  }

  override fun titleFranchises(titleId: String): Flow<List<FranchiseLink>> = state.map { s ->
    if (!withFranchises) return@map emptyList()
    franchiseSpecs.filter { it.id !in s.hiddenFranchises }.mapNotNull { spec ->
      val detail = spec.detail(s)
      detail.entries.firstOrNull { it.titleId == titleId }?.let { FranchiseLink(spec.id, spec.name, it.position, detail.entries.size) }
    }.sortedBy { it.franchiseId != "orbital" }
  }

  override suspend fun hideFranchise(id: String, hidden: Boolean) = state.update {
    it.copy(hiddenFranchises = if (hidden) it.hiddenFranchises + id else it.hiddenFranchises - id)
  }

  override fun search(query: String) = state.map { s ->
    val term = query.trim().lowercase()
    if (term.isEmpty()) emptyList() else catalogue.asSequence()
      .filter { card ->
        val title = card.title.lowercase()
        term in title || (term.length >= 4 && title.split(' ').any { word ->
          word.length == term.length && word.indices.count { word[it] != term[it] } <= 1
        })
      }.take(30).map { s.decorate(it) }.toList()
  }

  private fun minutes(card: TitleCard) = when (card) {
    films[0] -> 124
    films[1] -> 98
    else -> 92 + films.indexOf(card) * 13 % 58
  }

  private fun TitleCard.suits(mood: String?) = when (mood) {
    "cosy", "feelGood" -> genre in listOf("Romance", "Comedy", "Adventure")
    "thrilling" -> genre in listOf("Thriller", "Adventure", "Action")
    "funny" -> genre == "Comedy"
    "mindBending" -> genre in listOf("Sci-Fi", "Mystery", "Thriller")
    "short" -> minutes(this) <= 95
    "background" -> genre in listOf("Comedy", "Documentary")
    "learn" -> genre == "Documentary"
    else -> true
  }

  override fun pick(moodId: String?, excluded: Set<String>) = state.map { s ->
    val card = films.firstOrNull {
      it.id !in excluded && it.id !in s.deferred && it.id !in s.watched && worldOf(it) == null && it.suits(moodId)
    } ?: return@map null
    val reason = when {
      moodId == "cosy" && card.genre == "Romance" && card.id in s.watchlist -> "A cosy romance from your watchlist"
      card.id in s.watchlist -> "From your watchlist"
      else -> "An unwatched ${card.genre?.lowercase()} film from your library"
    }
    Pick(s.decorate(card).copy(lengthLabel = card.lengthLabel), reason, minutes(card))
  }

  override suspend fun deferPick(titleId: String) = state.update { it.copy(deferred = it.deferred + titleId) }

  private fun TitleCard.values(facet: Facet): List<String> = when (facet) {
    Facet.Kind -> listOf(if (kind == TitleKind.Movie) MOVIES else SERIES)
    Facet.Category -> shelvesOf(this).map { it.displayName }
    Facet.Library -> listOf(library(this))
    Facet.Genre -> listOfNotNull(genre)
    Facet.Language -> listOf(language ?: "Language unknown")
    Facet.Year -> year?.toString()?.let { listOf(decadeOf(it), it) }.orEmpty()
    Facet.Quality -> listOfNotNull(quality)
    Facet.Source -> listOf(if (quality == "720p") "Archive" else "Living room server")
    Facet.Runtime -> listOfNotNull(minutes?.let { RuntimeRange.of(it).label })
    Facet.Rating -> RatingStep.entries.filter { (score?.toDoubleOrNull() ?: 0.0) >= it.least }.map { it.label }
  }

  override fun worlds() = flowOf(WorldLanguage.entries.filter { language -> catalogue.any { worldOf(it) == language } })

  override fun facets(kind: TitleKind, world: WorldLanguage?) = flowOf(Facet.entries.associateWith { facet ->
    catalogue.filter { if (world == null) it.kind == kind else worldOf(it) == world }.flatMap { it.values(facet) }.distinct().sorted().let { values ->
      if (facet == Facet.Library) libraryNames.filter { it in values } else values
    }
  })

  private val thumbs = MutableStateFlow(emptyMap<String, Thumb>())

  override fun insight(titleId: String): Flow<TitleInsight?> = thumbs.map { picked ->
    val card = byId[titleId] ?: return@map null
    TitleInsight(
      id = titleId, match = 95, reason = "You often watch science fiction", tagline = "Some journeys only go one way.",
      overview = card.synopsis, certification = "PG-13", tmdbRating = card.score, year = card.year,
      runtime = if (card.kind == TitleKind.Series) "44 min" else card.lengthLabel, genres = listOfNotNull(card.genre), directors = listOf("Ana Rahman"),
      cast = listOf("Mira Sen", "Jon Hale", "Ravi Das"), hasTrailer = true, thumb = picked[titleId],
    )
  }

  override suspend fun setThumb(titleId: String, thumb: Thumb?) =
    thumbs.update { if (thumb == null) it - titleId else it + (titleId to thumb) }

  /** The titles of a grid page, before the viewer narrows it. */
  private fun State.page(kind: TitleKind, filter: BrowseFilter): List<TitleCard> = catalogue.filter { card ->
    (if (filter.world == null) filter.allKinds || card.kind == kind else worldOf(card) == filter.world) &&
      (!filter.withoutWorld || worldOf(card) == null) &&
      (filter.shelf == null || shelvesOf(card).any { it.id == filter.shelf }) &&
      (!filter.suggested || card.id !in watched && card.id !in deferred) && filter.rule.let { rule ->
        (rule.genre == null || card.genre == rule.genre) && (rule.library == null || library(card) == rule.library) &&
          (rule.maxMinutes == null || (card.minutes ?: Int.MAX_VALUE) <= rule.maxMinutes) &&
          (rule.minRating == null || (card.score?.toDoubleOrNull() ?: 0.0) >= rule.minRating)
      }
  }

  private fun State.tally(kind: TitleKind, filter: BrowseFilter) = FacetTally<TitleCard, Facet>(
    Facet.entries, { card, facet -> filter.values[facet]?.let { chosen -> card.values(facet).any(chosen::contains) } != false },
    { card, facet -> card.values(facet) },
  ).also { tally -> page(kind, filter).filter { !filter.unwatchedOnly || it.id !in watched }.forEach(tally::add) }

  override fun browsePage(kind: TitleKind, filter: BrowseFilter, shown: GridTitles?): Flow<BrowsePage> = flow {
    var last = shown as? Listing
    state.collect { s ->
      val tally = s.tally(kind, filter)
      val listing = Listing(tally.passed.map { s.decorate(it) })
      emit(BrowsePage(s.options(kind, filter, tally), last?.takeIf { it.cards == listing.cards } ?: listing.also { last = it }))
    }
  }

  private fun State.options(kind: TitleKind, filter: BrowseFilter, tally: FacetTally<TitleCard, Facet>) =
    BrowseOptions(tally.passed.size, page(kind, filter).size, Facet.entries.associateWith { facet ->
      val found = tally.byCount(facet).map { FacetValue(it.value, it.count) }
      val order = when (facet) {
        Facet.Year -> found.sortedWith(compareBy(newestYearFirst) { it.label })
        Facet.Quality -> found.sortedBy { listOf("4K", "1080p", "720p").indexOf(it.label) }
        Facet.Kind, Facet.Rating -> found.sortedBy { it.label }
        Facet.Runtime -> found.sortedBy { value -> RuntimeRange.entries.indexOfFirst { it.label == value.label } }
        else -> found
      }
      order + filter.values[facet].orEmpty().filter { value -> found.none { it.label == value } }.map { FacetValue(it, 0) }
    })

  /** The page as the real library ranks it: a hero that can change, and rows with each title once. */
  override fun discover(kind: TitleKind): Flow<KindFeed> = state.map { s ->
    val reasons = listOf(
      "Because you watched Orbit of Small Things", "You often watch science fiction", "Rated 8.1 on TMDB", "New in your library",
    )
    val own = catalogue.filter { it.kind == kind }
    val pool = own.filter { worldOf(it) == null && it.id !in s.watched && it.id !in s.deferred }
      .sortedByDescending { it.backdrop.drawable != null }
      .mapIndexed { i, card -> s.decorate(card).copy(match = 95 - i % 40, reason = reasons[i % reasons.size]) }
    val picks = pool.filter { it.resume == null }
    val left = pool.filter { it.id != picks.firstOrNull()?.id }.toMutableList()
    fun row(id: String, title: String, length: Int = 9, holds: (TitleCard) -> Boolean = { true }): HomeRow? {
      val found = left.filter(holds).take(length).takeIf { it.size >= KindDiscovery.MINIMUM } ?: return null
      left.removeAll(found)
      return HomeRow(id, title, RowStyle.Poster, found, seeAll = seeAll(kind, id, title))
    }
    val rows = listOfNotNull(
      row(KindDiscovery.TOP_PICKS, "Top picks for you"),
      row("${KindDiscovery.BECAUSE}${films[9].id}", "Because you watched ${films[9].title}", 7),
      row(KindDiscovery.NEW, "New on your servers", 7),
      if (kind == TitleKind.Movie) row(KindDiscovery.SHORT, "Short, under 100 min", 6) { (it.minutes ?: 0) < 100 } else null,
    )
    val genres = own.groupBy { it.genre }.entries.filter { it.key != null }.sortedByDescending { it.value.size }
      .map { (genre, cards) -> Triple(genre!!, cards.size, cards.firstOrNull { it.poster.drawable != null } ?: cards.first()) }
    KindFeed(picks, withTiles(rows, genreTiles(kind, own.size, genres)))
  }

  private class Listing(val cards: List<TitleCard>) : GridTitles {
    override fun read(first: Int) =
      Pager(PagingConfig(pageSize = 12, initialLoadSize = first.coerceIn(18, 48), enablePlaceholders = false, maxSize = 48)) {
        object : PagingSource<Int, TitleCard>() {
          override fun getRefreshKey(state: PagingState<Int, TitleCard>) = state.anchorPosition
          override suspend fun load(params: LoadParams<Int>): LoadResult<Int, TitleCard> {
            val offset = params.key ?: 0
            val start = if (params is LoadParams.Prepend) (offset - params.loadSize).coerceAtLeast(0) else offset
            val end = if (params is LoadParams.Prepend) offset else (start + params.loadSize).coerceAtMost(cards.size)
            return LoadResult.Page(cards.subList(start, end), start.takeIf { it > 0 }, end.takeIf { it < cards.size })
          }
        }
      }.flow
  }
}
