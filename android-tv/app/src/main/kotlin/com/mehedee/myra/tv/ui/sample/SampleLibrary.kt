package com.mehedee.myra.tv.ui.sample

import com.mehedee.myra.tv.ui.model.Art
import com.mehedee.myra.tv.ui.model.EpisodeItem
import com.mehedee.myra.tv.ui.model.HeroItem
import com.mehedee.myra.tv.ui.model.HomeFeed
import com.mehedee.myra.tv.ui.model.HomeRow
import com.mehedee.myra.tv.ui.model.LibraryUiSource
import com.mehedee.myra.tv.ui.model.Mood
import com.mehedee.myra.tv.ui.model.ResumeInfo
import com.mehedee.myra.tv.ui.model.RowStyle
import com.mehedee.myra.tv.ui.model.SeasonInfo
import com.mehedee.myra.tv.ui.model.TitleCard
import com.mehedee.myra.tv.ui.model.TitleDetail
import com.mehedee.myra.tv.ui.model.TitleKind
import com.mehedee.myra.tv.ui.model.VersionInfo
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/** In-memory sample data. Invented titles, gradient art, no network. */
class SampleLibrary : LibraryUiSource {
  private data class State(
    val watchlist: List<String>,
    val watched: Set<String>,
    val watchedEpisodes: Set<String>,
    val mood: String? = null,
  )

  private val movies = listOf(
    "The Salt Road", "Night Ferry", "Glass Harbour", "A Quiet Meridian", "Paper Lanterns",
    "Northbound", "The Last Cartographer", "Ember Season", "Low Tide", "Orbit of Small Things",
    "The Glassblower", "Copper Sky", "Monsoon Letters", "Second Lantern", "Static Bloom",
    "The Long Acre", "Winter Arithmetic", "Harbour Lights", "Blue Hour", "The Ninth Bridge",
    "Saffron Station", "Cold Signal", "River of Names", "The Borrowed Summer", "Hollow Crown Road",
    "Tidewater", "A Map of Rain", "The Kite Makers", "Dust and Marigold", "Silent Engine",
    "Far Shore", "The Clockmender", "Red Terrace", "Midnight Orchard", "Open Water",
    "The Lighthouse Year", "Velvet Alley", "Thin Ice Society", "Morning Freight", "Echo Valley",
    "The Paper Kingdom", "Sunday at the Pier", "Iron Meadow", "Lantern Hill",
  )
  private val shows = listOf(
    "Harbour Nine", "The Night Desk", "Salt & Ember", "Quiet Frequency", "Cedar House",
    "The Ferryman's Ledger", "Underpass", "Glasswing", "Old Quarter", "Signal Hill",
    "The Apiary", "Monday Kitchen", "Deep Field", "Lowland", "The Archivist", "Night Shift Radio",
  )
  private val palette = listOf(
    0xFF1E5F74 to 0xFF0B1F2A, 0xFF8A3B2E to 0xFF231012, 0xFF4B3F8F to 0xFF15122B,
    0xFF2F6B4F to 0xFF0D2118, 0xFF9A6A1F to 0xFF2A1B08, 0xFF7A2F5C to 0xFF230E1C,
    0xFF35557F to 0xFF101A2B, 0xFF6B6B2A to 0xFF1D1D0C, 0xFF1F7A7A to 0xFF0A2222,
    0xFF8C4A62 to 0xFF261019, 0xFF44606B to 0xFF121B1F,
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

  private val state = MutableStateFlow(
    State(
      watchlist = listOf(films[6], series[2], films[11], films[19], series[5], films[27], films[3]).map { it.id },
      watched = setOf(films[9].id, films[14].id),
      watchedEpisodes = buildSet {
        for (show in series.take(4)) {
          for (e in 1..8) add(episodeId(show.id, 1, e))
          for (e in 1..4) add(episodeId(show.id, 2, e))
        }
      },
    )
  )

  private fun card(name: String, kind: TitleKind, i: Int): TitleCard {
    val (a, b) = palette[i % palette.size]
    val series = kind == TitleKind.Series
    val year = 2012 + (i * 5) % 14
    val id = if (series) "series|${name.lowercase()}|" else "movie|${name.lowercase()}|$year"
    val minutes = 92 + (i * 13) % 58
    return TitleCard(
      id = id,
      kind = kind,
      title = name,
      poster = Art(startColor = a, endColor = b),
      backdrop = Art(startColor = a, endColor = b),
      year = year,
      lengthLabel = if (series) "${1 + i % 3} seasons" else listOfNotNull("${minutes / 60} h", "${minutes % 60} min".takeIf { minutes % 60 > 0 }).joinToString(" "),
      rating = listOf("PG", "PG-13", "TV-14", "R")[i % 4],
      quality = listOf("4K", "1080p", "1080p", "720p")[i % 4],
      synopsis = synopses[i % synopses.size],
    )
  }

  private fun episodeId(titleId: String, season: Int, episode: Int) = "$titleId#s${season}e$episode"

  /** Fixed in-progress state: (title, progress, minutes left, episode). */
  private val inProgress: Map<String, ResumeInfo> by lazy {
    listOf(
      series[0] to ResumeInfo(episodeId(series[0].id, 2, 5), 0.38f, 32, "S2 · E5"),
      films[0] to ResumeInfo("${films[0].id}#v1", 0.62f, 41),
      series[1] to ResumeInfo(episodeId(series[1].id, 2, 5), 0.71f, 14, "S2 · E5"),
      films[5] to ResumeInfo("${films[5].id}#v1", 0.18f, 96),
      series[3] to ResumeInfo(episodeId(series[3].id, 2, 5), 0.05f, 48, "S2 · E5"),
      films[12] to ResumeInfo("${films[12].id}#v1", 0.83f, 21),
    ).associate { (c, r) -> c.id to r }
  }

  private fun State.decorate(card: TitleCard): TitleCard {
    val resume = inProgress[card.id]?.takeIf { card.id !in watched && it.versionId !in watchedEpisodes }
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
    val recommended = films.drop(20).take(12) + series.drop(8).take(4)
    val moods = listOf("light" to "Light and easy", "tense" to "Edge of your seat", "moving" to "Something moving", "short" to "Under 100 minutes", "new" to "Surprise me")
    val rows = listOf(
      HomeRow("upnext", "Up Next", RowStyle.Landscape, upNext),
      HomeRow("moods", "Tonight's pick", RowStyle.Moods, moods = moods.map { Mood(it.first, it.second, it.first == s.mood) }),
      HomeRow("recommended", "Recommended", RowStyle.Poster, cards(if (s.mood == null) recommended else recommended.reversed())),
      HomeRow("recent", "Recently Added", RowStyle.Poster, cards(films.takeLast(10).reversed() + series.takeLast(5))),
      HomeRow("watchlist", "Watchlist", RowStyle.Poster, s.watchlist.map { s.decorate(byId.getValue(it)) }),
      HomeRow("action", "Action", RowStyle.Poster, cards(films.filterIndexed { i, _ -> i % 4 == 1 })),
      HomeRow("comedy", "Comedy", RowStyle.Poster, cards(films.filterIndexed { i, _ -> i % 4 == 2 })),
      HomeRow("languages", "Other Languages", RowStyle.Poster, cards(films.filterIndexed { i, _ -> i % 5 == 3 })),
    ).filter { it.style == RowStyle.Moods || it.items.isNotEmpty() }
    val hero = (upNext.firstOrNull() ?: s.decorate(recommended.first())).let {
      HeroItem(it, if (it.resume != null) "Continue watching" else "Tonight's pick")
    }
    HomeFeed(hero, rows)
  }

  override fun title(titleId: String): Flow<TitleDetail?> = state.map { s ->
    val base = byId[titleId] ?: return@map null
    val i = catalogue.indexOf(base)
    val isSeries = base.kind == TitleKind.Series
    val next = if (isSeries) {
      (1..seasonCount(base)).asSequence().flatMap { episodeList(s, base, it).asSequence() }
        .firstOrNull { !it.missing && !it.watched }
    } else null
    TitleDetail(
      card = s.decorate(base),
      genres = listOf(genres[i % genres.size], genres[(i + 3) % genres.size]),
      cast = listOf("Mira Solano", "Devon Achebe", "Rafiq Anwar", "Lena Vogel"),
      userStars = if (i % 3 == 0) 4 else 0,
      hasNote = i % 4 == 0,
      hasTrailer = true,
      versions = if (isSeries) emptyList() else versionList(base),
      moreLikeThis = catalogue.filter { it.kind == base.kind && it.id != base.id }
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
  ).take(if (card.quality == "4K") 3 else 1)

  private fun seasonCount(card: TitleCard) = if (card in series.take(4)) 3 else 1 + series.indexOf(card) % 3

  private fun episodeList(s: State, show: TitleCard, season: Int): List<EpisodeItem> {
    val names = listOf("Arrivals", "The Manifest", "Ballast", "Fog Warning", "The Bear", "Slack Water", "Night Count", "Landfall")
    val resume = inProgress[show.id]
    return (1..8).map { n ->
      val id = episodeId(show.id, season, n)
      val missing = season == 2 && n == 6
      EpisodeItem(
        id = id,
        season = season,
        number = n,
        title = names[(n - 1 + (season - 1) * 3) % names.size],
        runtimeMinutes = if (missing) null else 42 + (n * 7) % 15,
        synopsis = if (missing) "" else synopses[(n + season) % synopses.size],
        still = show.backdrop,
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
      val episodes = episodeList(s, show, n).filter { !it.missing }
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

  override suspend fun selectMood(moodId: String?) = state.update { it.copy(mood = moodId) }
}
