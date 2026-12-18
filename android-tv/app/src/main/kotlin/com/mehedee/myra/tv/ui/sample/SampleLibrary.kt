package com.mehedee.myra.tv.ui.sample

import androidx.paging.*
import com.mehedee.myra.tv.R
import com.mehedee.myra.tv.core.home.WorldLanguage
import com.mehedee.myra.tv.ui.model.Art
import com.mehedee.myra.tv.ui.model.BrowseFilter
import com.mehedee.myra.tv.ui.model.EpisodeItem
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
import com.mehedee.myra.tv.ui.model.pickMoods
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/** In-memory sample data. Invented titles, bundled artwork, no network. */
class SampleLibrary : LibraryUiSource, RatingWriter {
  private data class State(
    val watchlist: List<String>,
    val watched: Set<String>,
    val watchedEpisodes: Set<String>,
    val ratings: Map<String, Int> = emptyMap(),
    val mood: String? = null,
    val deferred: Set<String> = emptySet(),
    val hiddenFranchises: Set<String> = emptySet(),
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

  private fun art(drawable: Int? = null) = Art(startColor = 0xFF154C56, endColor = 0xFF092332, drawable = drawable)

  private val catalogue: List<TitleCard> = movies.mapIndexed { i, name -> card(name, TitleKind.Movie, i) } +
    shows.mapIndexed { i, name -> card(name, TitleKind.Series, i + 3) }
  private val byId = catalogue.associateBy { it.id }
  private val series = catalogue.filter { it.kind == TitleKind.Series }
  private val films = catalogue.filter { it.kind == TitleKind.Movie }

  private fun card(name: String, kind: TitleKind, i: Int): TitleCard {
    val (a, b) = palette[i % palette.size]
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
      poster = Art(startColor = a, endColor = b),
      backdrop = Art(startColor = a, endColor = b),
      year = year,
      lengthLabel = if (series) "${1 + i % 3} seasons" else listOfNotNull("${minutes / 60} h", "${minutes % 60} min".takeIf { minutes % 60 > 0 }).joinToString(" "),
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
        lengthLabel = "2h 04m", genre = "Sci-Fi", score = "8.4",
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
        genre = "Romance", lengthLabel = "1h 38m", score = "8.1",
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
      "Winter Song", "Paper Boats" -> featured.copy(language = "Malayalam", poster = art(), backdrop = art())
      "Seoul After Dark" -> featured.copy(
        language = "Korean", backdrop = art(R.drawable.sample_seoul),
        tile = art(R.drawable.sample_seoul_tile), poster = art(R.drawable.sample_seoul_poster),
      )
      "Red Temple" -> featured.copy(
        language = "Japanese", backdrop = art(R.drawable.sample_temple),
        tile = art(R.drawable.sample_temple_tile), poster = art(R.drawable.sample_temple_poster),
      )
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
    // World titles have their own page, so Home rows never hold them. Continue Watching and Watchlist may.
    val recommended = (listOf(films[0], series[2], films[1], films[2], films[3], series[1]) + films.drop(20).take(12))
      .filter { worldOf(it) == null }
    fun posters(id: String, title: String, list: List<TitleCard>) =
      HomeRow(id, title, RowStyle.Poster, cards(list.filter { worldOf(it) == null }))
    // The order of the real Home: what is new and well rated, then each library, then genres.
    val rows = listOf(
      HomeRow("upnext", "Continue Watching", RowStyle.Landscape, upNext.drop(1)),
      posters("recent", "New on your servers", recommended),
      posters("topRated", "Top rated", catalogue.filter { (it.score?.toDoubleOrNull() ?: 0.0) >= 7.5 } + series.drop(3).take(6)),
      HomeRow("moods", "Tonight's pick", RowStyle.Moods, moods = pickMoods.map { it.copy(selected = it.id == s.mood) }),
    ) + libraryNames.filter { name -> films.any { library(it) == name && worldOf(it) == null } }.map { name ->
      posters("lib-${name.lowercase().replace(' ', '-')}", name, films.filter { library(it) == name }.take(20))
    } + listOf("Action", "Thriller", "Comedy", "Drama", "Sci-Fi").map { genre ->
      val label = if (genre == "Sci-Fi") "Science Fiction" else genre
      posters("genre-${label.lowercase().replace(' ', '-')}", label, films.filter { it.genre == genre }.take(20))
    } + listOf(
      posters("recommended", "Recommended for You", recommended),
      HomeRow("watchlist", "Watchlist", RowStyle.Poster, s.watchlist.map { s.decorate(byId.getValue(it)) }),
    )
    val hero = (upNext.firstOrNull() ?: s.decorate(recommended.first())).let {
      HeroItem(it, if (it.resume != null) "Continue watching" else "Tonight's pick")
    }
    HomeFeed(hero, rows.filter { it.style == RowStyle.Moods || it.items.isNotEmpty() })
  }

  override fun title(titleId: String): Flow<TitleDetail?> = state.map { s ->
    val base = byId[titleId] ?: return@map null
    val i = catalogue.indexOf(base)
    val isSeries = base.kind == TitleKind.Series
    val next = if (isSeries) {
      (1..seasonCount(base)).asSequence().flatMap { episodeList(s, base, it).asSequence() }
        .firstOrNull { !it.missing && !it.watched }
    } else null
    val orbit = base == films.first()
    TitleDetail(
      card = s.decorate(base),
      genres = if (orbit) listOf("Science fiction", "Drama") else listOf(genres[i % genres.size], genres[(i + 3) % genres.size]),
      cast = if (orbit) listOf("Ana Silva", "Dev Roy", "Lee Jin") else listOf("Mira Solano", "Devon Achebe", "Rafiq Anwar", "Lena Vogel"),
      userStars = s.ratings[titleId] ?: if (i % 3 == 0) 4 else 0,
      hasNote = i % 4 == 0,
      hasTrailer = true,
      versions = if (isSeries) emptyList() else versionList(base),
      description = if (orbit) base.synopsis + " But their distress call is coming from a planet that no longer exists." else null,
      note = if (i % 4 == 0) "Watch again with the family." else null,
      seriesBackdrop = if (base == series.first()) art(R.drawable.sample_ember_series) else null,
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
          n % 2 == 0 -> art(R.drawable.sample_crossing)
          else -> art(R.drawable.sample_lightkeeper)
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

  override suspend fun selectMood(moodId: String?) = state.update { it.copy(mood = moodId) }

  /**
   * An invented franchise: [parts] are titles of the sample library, or null for one that is not on the servers.
   * A part with [upcoming] has no release yet.
   */
  private class SampleFranchise(
    val id: String, val name: String, val kind: FranchiseKind, val language: String, val overview: String,
    val story: Boolean, val parts: List<SamplePart>,
  )

  private class SamplePart(val card: TitleCard?, val title: String, val year: Int, val upcoming: Boolean = false)

  private val sampleFranchises: List<SampleFranchise> by lazy {
    fun on(card: TitleCard) = SamplePart(card, card.title, card.year ?: 2012)
    fun missing(title: String, year: Int) = SamplePart(null, title, year)
    listOf(
      SampleFranchise(
        "orbital", "Orbital Universe", FranchiseKind.UNIVERSE, "English",
        "One story told across eleven films. Start anywhere, or follow the order below.", true,
        listOf(
          on(films[0]), on(films[1]), missing("The Green Titan", 2008), on(films[2]), on(films[3]), on(series[0]),
          on(films[4]), missing("Star Wardens", 2014), on(films[5]), on(films[7]), SamplePart(null, "Orbit Zero", 2028, upcoming = true),
        ),
      ),
      SampleFranchise(
        "harbour", "Harbour Cop Universe", FranchiseKind.UNIVERSE, "Hindi", "Seven films that share one harbour city.", false,
        listOf(on(films[10]), on(films[11]), on(films[12]), on(films[13]), missing("Harbour Cop 5", 2022)),
      ),
      SampleFranchise(
        "ash", "Kingdom of Ash", FranchiseKind.SERIES, "Telugu", "A kingdom, three films.", false,
        listOf(on(films[15]), on(films[16]), on(films[17])),
      ),
      SampleFranchise(
        "rudra", "Detective Rudra", FranchiseKind.SERIES, "Bangla", "The detective of the old quarter.", false,
        listOf(on(films[20]), on(films[21]), missing("Rudra and the River", 2019), on(films[22])),
      ),
    )
  }

  private fun State.detail(def: SampleFranchise): FranchiseDetail {
    val entries = def.parts.mapIndexed { index, part ->
      val card = part.card?.let { decorate(it) }
      val status = when {
        part.upcoming -> FranchiseStatus.UPCOMING
        card == null -> FranchiseStatus.NOT_ON_SERVERS
        card.watched -> FranchiseStatus.WATCHED
        card.resume != null -> FranchiseStatus.IN_PROGRESS
        else -> FranchiseStatus.UNWATCHED
      }
      FranchiseEntry(
        position = index + 1, storyPosition = if (def.story) def.parts.size - index else null, tmdbId = 1000 + index,
        titleId = card?.id, title = part.title, year = part.year, status = status,
        progress = card?.resume?.progress, isSeries = card?.kind == TitleKind.Series, card = card,
      )
    }
    val onServer = entries.filter { it.titleId != null }
    val next = onServer.firstOrNull { it.status != FranchiseStatus.WATCHED }
    return FranchiseDetail(
      id = def.id, name = def.name, kind = def.kind, art = def.parts.first { it.card != null }.card!!.backdrop,
      languageLabel = def.language, onServer = onServer.size, watched = onServer.count { it.status == FranchiseStatus.WATCHED },
      nextTitleId = next?.titleId, nextLabel = next?.title, overview = def.overview,
      years = "${entries.filter { it.status != FranchiseStatus.UPCOMING }.minOf { it.year!! }} \u2013 ${entries.filter { it.status != FranchiseStatus.UPCOMING }.maxOf { it.year!! }}",
      hasStoryOrder = def.story, entries = entries,
    )
  }

  override fun franchises(): Flow<List<FranchiseCard>> = state.map { s ->
    sampleFranchises.filter { it.id !in s.hiddenFranchises }.map { s.detail(it).card }
  }

  override fun franchise(id: String): Flow<FranchiseDetail?> = state.map { s ->
    sampleFranchises.firstOrNull { it.id == id }?.let { s.detail(it) }
  }

  override fun titleFranchises(titleId: String): Flow<List<FranchiseLink>> = flowOf(
    sampleFranchises.mapNotNull { def ->
      val index = def.parts.indexOfFirst { it.card?.id == titleId }
      if (index < 0) null else FranchiseLink(def.id, def.name, index + 1, def.parts.size)
    },
  )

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

  override fun pick(moodId: String?, excluded: Set<String>) = state.map { s ->
    val card = films.firstOrNull {
      it.id !in excluded && it.id !in s.deferred && it.id !in s.watched && worldOf(it) == null && when (moodId) {
        "cosy", "feelGood" -> it.genre in listOf("Romance", "Comedy", "Adventure")
        "thrilling" -> it.genre in listOf("Thriller", "Adventure", "Action")
        "funny" -> it.genre == "Comedy"
        "mindBending" -> it.genre in listOf("Sci-Fi", "Mystery", "Thriller")
        "short" -> minutes(it) <= 95
        "background" -> it.genre in listOf("Comedy", "Documentary")
        "learn" -> it.genre == "Documentary"
        else -> true
      }
    } ?: return@map null
    val reason = when {
      moodId == "cosy" && card.genre == "Romance" && card.id in s.watchlist -> "A cosy romance from your watchlist"
      card.id in s.watchlist -> "From your watchlist"
      else -> "An unwatched ${card.genre?.lowercase()} film from your library"
    }
    Pick(s.decorate(card).copy(lengthLabel = card.lengthLabel), reason, minutes(card))
  }

  override suspend fun deferPick(titleId: String) = state.update { it.copy(deferred = it.deferred + titleId) }

  private fun TitleCard.value(facet: Facet): String? = when (facet) {
    Facet.Library -> library(this)
    Facet.Genre -> genre
    Facet.Language -> language
    Facet.Year -> year?.toString()
    Facet.Quality -> quality
    Facet.Source -> if (quality == "720p") "Archive" else "Living room server"
  }

  override fun worlds() = flowOf(WorldLanguage.entries.filter { language -> catalogue.any { worldOf(it) == language } })

  override fun facets(kind: TitleKind, world: WorldLanguage?) = flowOf(Facet.entries.associateWith { facet ->
    catalogue.filter { if (world == null) it.kind == kind else worldOf(it) == world }.mapNotNull { it.value(facet) }.distinct().sorted().let { values ->
      if (facet == Facet.Library) libraryNames.filter { it in values } else values
    }
  })

  @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
  override fun browse(kind: TitleKind, filter: BrowseFilter) = state.flatMapLatest { s ->
    Pager(PagingConfig(pageSize = 12, initialLoadSize = 18, enablePlaceholders = false, maxSize = 48)) {
      object : PagingSource<Int, TitleCard>() {
        override fun getRefreshKey(state: PagingState<Int, TitleCard>) = state.anchorPosition
        override suspend fun load(params: LoadParams<Int>): LoadResult<Int, TitleCard> {
          val offset = params.key ?: 0
          val start = if (params is LoadParams.Prepend) (offset - params.loadSize).coerceAtLeast(0) else offset
          val count = if (params is LoadParams.Prepend) offset - start else params.loadSize
          val results = catalogue.asSequence().filter { card ->
            (if (filter.world == null) card.kind == kind else worldOf(card) == filter.world) && (!filter.unwatchedOnly || card.id !in s.watched) &&
              filter.values.all { (facet, value) -> card.value(facet) == value } &&
              when (filter.category) {
                "All" -> true
                "Other Languages" -> card.language != "English"
                else -> card.genre == filter.category
              }
          }.drop(start).take(count + 1).map { s.decorate(it) }.toList()
          return LoadResult.Page(
            results.take(count),
            start.takeIf { it > 0 },
            (start + count).takeIf { results.size > count },
          )
        }
      }
    }.flow
  }
}
