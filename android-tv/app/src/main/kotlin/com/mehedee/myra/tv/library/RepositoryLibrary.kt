@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.mehedee.myra.tv.library

import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.PagingSource
import androidx.paging.PagingState
import com.mehedee.myra.tv.core.EntertainmentPersonalData
import com.mehedee.myra.tv.core.HomeCategoryPreferences
import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.core.SeriesOutline
import com.mehedee.myra.tv.core.home.*
import com.mehedee.myra.tv.core.recommend.MyraMood
import com.mehedee.myra.tv.core.recommend.MyraRecommender
import com.mehedee.myra.tv.core.recommend.MyraViewingContext
import com.mehedee.myra.tv.core.recommend.TonightPlanner
import com.mehedee.myra.tv.data.TitleSummary
import com.mehedee.myra.tv.data.index.IndexProgress
import com.mehedee.myra.tv.data.setup.SetupState
import com.mehedee.myra.tv.playback.Releases
import com.mehedee.myra.tv.playback.continueWith
import com.mehedee.myra.tv.player.PlayerEngine
import com.mehedee.myra.tv.player.PlayerPreferences
import com.mehedee.myra.tv.player.SubtitleSize
import com.mehedee.myra.tv.ui.model.*
import com.mehedee.myra.tv.ui.pages.SetupUiState
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.random.Random
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.mehedee.myra.tv.data.TitleDetail as StoredTitle
import com.mehedee.myra.tv.ui.model.HomeRow as UiRow
import com.mehedee.myra.tv.core.home.HomeRow as CatalogueRow

/**
 * The real library behind the screens.
 *
 * One coroutine owns a compact [Catalogue] (records and search keys, never whole titles). It
 * rebuilds after indexing or metadata changes, throttled by how long the last build took, and
 * patches single records after playback changes. In the background it only notes that something
 * changed, and catches up with one rebuild when the app returns. Cards are read from the database by id, so
 * every list stays bounded. Home draws its saved rows until the first build is done.
 */
class RepositoryLibrary(
  private val data: LibraryData,
  private val snapshotFile: File,
  private val exportFolder: File,
  private val storageFolders: List<File> = emptyList(),
  private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
  private val io: CoroutineDispatcher = Dispatchers.IO,
  /** Where rows, ranking, filters and search run. */
  private val compute: CoroutineDispatcher = Dispatchers.Default,
  private val clock: () -> Long = System::currentTimeMillis,
  private val zone: () -> ZoneId = ZoneId::systemDefault,
  private val weekend: () -> Set<DayOfWeek> = ::deviceWeekend,
  private val minimumRebuildGap: Long = 2_000,
) : LibraryUiSource, RatingWriter, LibrarySettings, MatchFixer, HomeCustomiser {
  private val catalogue = MutableStateFlow<Catalogue?>(null)
  private val mood = MutableStateFlow<String?>(null)
  private val preferences = MutableStateFlow<PlayerChoices?>(null)
  private val weekendSetting = MutableStateFlow<WeekendChoice?>(null)
  private val weekendDays: Flow<Set<DayOfWeek>> = flow {
    weekendChoice()
    emitAll(weekendSetting.filterNotNull().map(::days))
  }

  private val marks: Flow<Marks> =
    combine(data.personal, data.continueWatching(UP_NEXT)) { personal, watching ->
      Marks(personal, watching.associate { it.title.id to it.resumeInfo() })
    }.distinctUntilChanged().shareIn(scope, SharingStarted.WhileSubscribed(5_000, 0), 1)

  private val foreground = MutableStateFlow(true)
  /** Changes of the titles seen so far, and how many of them the catalogue holds. */
  private val dirty = MutableStateFlow(0)
  private var built = 0
  private var buildCost = 0L
  private var resumeSeen = emptyMap<String, Long>()

  /** Orders patches against the publication of a rebuild, which must not lose them. */
  private val writing = Mutex()
  private var patchedDuringRebuild: MutableSet<String>? = null

  private val indexer: Job by lazy<Job> {
    scope.launch {
      // Only counts, so it stays on in the background: that is how the catch-up knows it is needed.
      launch { data.catalogueChanges().collect { dirty.update { it + 1 } } }
      foreground.collectLatest { visible ->
        if (visible) coroutineScope {
          launch { keepBuilt() }
          launch { keepResumeFresh() }
        }
      }
    }
  }

  /** The app came to the front, or left it: rebuilds and playback patches run only in front. */
  fun setForeground(visible: Boolean) {
    foreground.value = visible
  }

  internal val currentCatalogue: Catalogue? get() = catalogue.value

  private val ready: Flow<Catalogue>
    get() {
      indexer.start()
      return catalogue.filterNotNull()
    }

  // Index

  private suspend fun keepBuilt() {
    // A rebuild that stopped half way left the catalogue without search keys.
    if (catalogue.value?.let { it.search == null } == true) dirty.update { it + 1 }
    dirty.collect { version ->
      if (version == built) return@collect
      // Rebuilding an index that holds titles waits longer the longer a build takes.
      if ((catalogue.value?.index?.count ?: 0) > 0) delay((buildCost * 10).coerceIn(minimumRebuildGap, maxOf(minimumRebuildGap, MAXIMUM_GAP)))
      val target = dirty.value
      val started = clock()
      try {
        rebuild()
      } catch (error: CancellationException) {
        throw error
      } catch (_: Exception) {
        // The last index stays; the next change tries again.
      }
      built = target
      buildCost = clock() - started
      // A failed rebuild left the library without search keys, so try again.
      if (catalogue.value?.let { it.search == null } == true) {
        delay(MAXIMUM_GAP)
        dirty.update { it + 1 }
      }
    }
  }

  internal suspend fun rebuild() {
    val old = writing.withLock {
      patchedDuringRebuild = HashSet()
      catalogue.value
    }
    // Two sets of search keys would not fit beside each other in a large library.
    if (old != null && old.index.count > 0) old.releaseSearch()
    val builder = Catalogue.Builder(old)
    data.forEachTitleBatch { batch -> batch.forEach(builder::add) }
    val next = builder.build()
    val missed = writing.withLock {
      catalogue.value = next
      patchedDuringRebuild.orEmpty().also { patchedDuringRebuild = null }
    }
    patch(missed)
  }

  private suspend fun keepResumeFresh() {
    data.continueWatching(UP_NEXT).collect { watching ->
      val now = watching.associate { it.title.id to it.updated }
      val changed = (resumeSeen.keys + now.keys).filter { resumeSeen[it] != now[it] }
      patch(changed)
      resumeSeen = now
    }
  }

  private suspend fun patch(ids: Collection<String>) = withContext(compute) {
    if (catalogue.value == null || ids.isEmpty()) return@withContext
    val factory = TitleRecordFactory()
    val records = ids.mapNotNull { id -> data.title(id)?.title?.let(factory::record) }
    writing.withLock {
      patchedDuringRebuild?.addAll(ids)
      catalogue.update { it?.patched(records) }
    }
  }

  // Cards

  private suspend fun cards(ids: List<String>, catalogue: Catalogue?, marks: Marks): List<TitleCard> {
    val rows = data.summaries(ids)
    return ids.mapNotNull { id -> rows[id]?.let { card(it, catalogue, marks) } }
  }

  private fun card(summary: TitleSummary, catalogue: Catalogue?, marks: Marks) =
    card(summary, catalogue?.index?.record(summary.id), marks, catalogue?.seasons?.get(summary.id))

  // Home

  override fun home(): Flow<HomeFeed> = channelFlow {
    indexer.start()
    launch { enrichWhileIdle() }
    var written: HomeSnapshot? = null
    combine(catalogue, marks, mood, weekendDays, ::HomeInput).collectLatest { (current, marks, mood, weekend) ->
      val snapshot = if (current == null) {
        // Rows saved under other Home choices would bring back what the user hid.
        val stamp = HomeSnapshot.stamp(marks.personal.homeCategories)
        withContext(io) { HomeSnapshot.read(snapshotFile) }?.takeIf { it.choices == stamp } ?: return@collectLatest
      } else {
        arrange(current, marks, weekend)
      }
      val feed = feed(snapshot, current, marks, mood)
      // A saved Home whose titles are all gone says nothing about the library.
      if (current == null && feed.hero == null && feed.rows.isEmpty()) return@collectLatest
      send(feed)
      if (current != null && snapshot != written) withContext(io) {
        runCatching { snapshot.write(snapshotFile) }
        written = snapshot
      }
    }
  }.distinctUntilChanged().flowOn(compute)

  private data class HomeInput(
    val catalogue: Catalogue?,
    val marks: Marks,
    val mood: String?,
    val weekend: Set<DayOfWeek>,
  )

  /** Decides which titles each row shows. */
  private suspend fun arrange(current: Catalogue, marks: Marks, weekend: Set<DayOfWeek>): HomeSnapshot {
    val index = current.index
    val choices = HomeSnapshot.stamp(marks.personal.homeCategories)
    if (index.count == 0) return HomeSnapshot(null, "", emptyList(), choices)
    val personal = marks.personal
    val watching = marks.resume.keys.toList()
    val projection = index.project(personal).copy(continueWatching = watching)
    val ranking = TonightPlanner.rank(index.records, personal, clock(), zone(), weekend = weekend)
    val followed = personal.followed.filter { index.record(it)?.kind == Kind.SERIES }.take(FOLLOWED)
    val newEpisodes = HomeRows.newEpisodeTitleIds(followed.mapNotNull { data.title(it)?.title }, personal)
    val rows = HomeRows.build(projection, personal, ranking.recommended.map { it.id }, newEpisodes)
    val hero = watching.firstOrNull() ?: ranking.tonight.firstOrNull()?.id
      ?: ranking.recommended.firstOrNull()?.id ?: projection.recent.firstOrNull()
    val result = ArrayList<HomeSnapshot.Row>()
    rows.forEach { result.add(it.snapshot()) }
    val preferences = personal.homeCategories
    if (preferences == null || preferences.isShown(HomeSection.TONIGHT)) {
      val after = if (result.firstOrNull()?.id == UP_NEXT_ROW) 1 else 0
      result.add(after, HomeSnapshot.Row(MOODS_ROW, "Tonight's pick", RowStyle.Moods, emptyList()))
    }
    return HomeSnapshot(hero, if (watching.isNotEmpty()) "Continue watching" else "Tonight's pick", result, choices)
  }

  private fun CatalogueRow.snapshot() =
    if (section == HomeSection.CONTINUE_WATCHING) HomeSnapshot.Row(UP_NEXT_ROW, "Up Next", RowStyle.Landscape, titleIds)
    // The screen reads the row id up to the first colon.
    else HomeSnapshot.Row(key.replace(':', '-'), title, RowStyle.Poster, titleIds)

  private suspend fun feed(snapshot: HomeSnapshot, current: Catalogue?, marks: Marks, mood: String?): HomeFeed {
    val cards = cards(snapshot.titleIds, current, marks).associateBy { it.id }
    val rows = snapshot.rows.map { row ->
      if (row.style == RowStyle.Moods) {
        UiRow(row.id, row.title, row.style, moods = pickMoods.map { it.copy(selected = it.id == mood) })
      } else {
        UiRow(row.id, row.title, row.style, row.ids.mapNotNull(cards::get))
      }
    }.filter { it.style == RowStyle.Moods || it.items.isNotEmpty() }
    val hero = snapshot.hero?.let(cards::get)?.let { HeroItem(it, snapshot.eyebrow) }
    return HomeFeed(hero, if (cards.isEmpty()) emptyList() else rows)
  }

  /** Small TMDB batches while Home is open, nothing is indexing and a token exists. */
  private suspend fun enrichWhileIdle() {
    while (true) {
      delay(ENRICH_PAUSE)
      if (data.progress.value.isRunning || !data.hasToken()) continue
      val found = try {
        data.enrichPending(ENRICH_BATCH)
      } catch (error: CancellationException) {
        throw error
      } catch (_: Exception) {
        0
      }
      if (found == 0) delay(ENRICH_REST)
    }
  }

  // Customise Home

  override fun homeChoices(): Flow<HomeChoices> {
    indexer.start()
    return combine(catalogue, data.personal) { current, personal ->
      val preferences = personal.homeCategories ?: HomeCategoryPreferences()
      // Tonight keeps its place at the top, so it can only be shown or hidden.
      val movable = sections(preferences)
      val rows = listOf(sectionChoice(HomeSection.TONIGHT, preferences)) + movable.mapIndexed { index, section ->
        sectionChoice(section, preferences).copy(canMoveUp = index > 0, canMoveDown = index < movable.lastIndex)
      }
      val arranged = preferences.arrange(current?.index?.browseCategories.orEmpty())
      HomeChoices(rows, arranged.mapIndexed { index, row ->
        HomeChoice(
          row.id, row.category.displayName, category = true, shown = !row.isHidden, pinned = row.isPinned,
          // Pinned categories stay above the rest, so a move never crosses that line.
          canMoveUp = arranged.getOrNull(index - 1)?.isPinned == row.isPinned,
          canMoveDown = arranged.getOrNull(index + 1)?.isPinned == row.isPinned,
        )
      })
    }.distinctUntilChanged().flowOn(compute)
  }

  /** The movable sections that the TV draws; it has no Browse row. */
  private fun sections(preferences: HomeCategoryPreferences) =
    preferences.arrangedSections().filter { it != HomeSection.BROWSE }

  private fun sectionChoice(section: HomeSection, preferences: HomeCategoryPreferences) =
    HomeChoice(section.id, section.title, category = false, shown = preferences.isShown(section))

  override suspend fun setHomeShown(choice: HomeChoice, shown: Boolean) = data.updateHomeCategories { preferences ->
    if (choice.category) preferences.settingHidden(choice.id, !shown)
    else HomeSection.fromId(choice.id)?.let { preferences.settingSectionHidden(it, !shown) } ?: preferences
  }

  override suspend fun moveHomeChoice(choice: HomeChoice, offset: Int) {
    val categories = catalogue.value?.index?.browseCategories.orEmpty()
    data.updateHomeCategories { preferences ->
      if (choice.category) {
        val ids = preferences.arrange(categories).map { it.id }
        val index = ids.indexOf(choice.id)
        if (index < 0) preferences else preferences.moving(choice.id, index + offset, ids)
      } else {
        val visible = sections(preferences)
        val index = visible.indexOfFirst { it.id == choice.id }
        val other = visible.getOrNull(index + offset)
        if (index < 0 || other == null) preferences
        else {
          val order = preferences.arrangedSections().map { it.id }.toMutableList()
          java.util.Collections.swap(order, order.indexOf(choice.id), order.indexOf(other.id))
          preferences.copy(sectionOrder = order)
        }
      }
    }
  }

  override suspend fun setHomePinned(id: String, pinned: Boolean) =
    data.updateHomeCategories { it.settingPinned(id, pinned) }

  override suspend fun resetHome() = data.updateHomeCategories { HomeCategoryPreferences() }

  // Titles and series

  override fun title(titleId: String): Flow<TitleDetail?> = channelFlow {
    indexer.start()
    // Opening a page looks its title up once; the result arrives as a database change.
    launch {
      try {
        data.loadMetadata(titleId)
      } catch (error: CancellationException) {
        throw error
      } catch (_: Exception) {
        // The page shows what is known from the files.
      }
    }
    combine(data.observeTitle(titleId), catalogue, marks, ::Triple).collectLatest { (stored, current, marks) ->
      send(stored?.let { detail(it, current, marks) })
    }
  }.distinctUntilChanged().flowOn(compute)

  private suspend fun detail(stored: StoredTitle, current: Catalogue?, marks: Marks): TitleDetail {
    val title = stored.title
    val metadata = title.metadata
    val series = title.kind == Kind.SERIES
    val outline = if (series) SeriesOutline(title, today()) else null
    val record = current?.index?.record(title.id) ?: TitleRecordFactory().record(title)
    val summary = TitleSummary(
      title.id, title.displayName, title.year, title.kind, title.posterUrl, metadata?.rating, title.latestDiscovered,
      metadata?.backdropUrl, metadata?.overview.orEmpty(), metadata?.genres.orEmpty(), metadata?.language.orEmpty(),
      metadata?.runtimeMinutes,
    )
    val card = card(summary, record, marks, outline?.seasons?.size)
    val genres = metadata?.genres?.takeIf { it.isNotEmpty() } ?: record.traits.genres
    val versions = if (series) emptyList()
    else Releases.offered(title.versions, title.id, marks.personal).map { it.info() }
    val next = outline?.continueWith()?.takeUnless { it.isFinished }
    return TitleDetail(
      card = card,
      genres = genres,
      cast = metadata?.credits.orEmpty().filter { it.role != "Director" }.map { it.name }.take(4),
      userStars = stored.state.rating ?: 0,
      hasNote = stored.state.note != null,
      hasTrailer = metadata?.openableTrailerUrl != null,
      versions = versions,
      moreLikeThis = current?.let { cards(similar(it, record), it, marks) }.orEmpty(),
      otherFiles = outline?.otherFiles.orEmpty().map { it.info().copy(label = it.media.entry.name) },
      nextEpisode = next?.item(card.backdrop, start(next, title.id, marks.personal)),
      note = stored.state.note,
    )
  }

  /** The release an episode row plays: the one in progress, else by saved quality. */
  private fun start(entry: SeriesOutline.Entry, titleId: String, personal: EntertainmentPersonalData) =
    entry.played?.takeIf(Releases::resumable) ?: Releases.choose(entry.versions, titleId, personal)

  private fun similar(current: Catalogue, record: TitleRecord): List<String> {
    val genres = record.traits.genres.toHashSet()
    if (genres.isEmpty()) return emptyList()
    return current.index.records.asSequence()
      .filter { it.kind == record.kind && it.id != record.id }
      .map { it to it.traits.genres.count(genres::contains) }
      .filter { it.second > 0 }
      .sortedWith(compareByDescending<Pair<TitleRecord, Int>> { it.second }
        .thenByDescending { it.first.traits.language == record.traits.language }
        .thenByDescending { it.first.shelfRating })
      .take(SIMILAR).map { it.first.id }.toList()
  }

  private fun today() = java.time.Instant.ofEpochMilli(clock()).atZone(zone()).toLocalDate().toString()

  private fun outline(titleId: String): Flow<Pair<SeriesOutline, Art>?> =
    data.observeTitle(titleId).map { stored ->
      stored?.title?.takeIf { it.kind == Kind.SERIES }?.let {
        SeriesOutline(it, today()) to art(it.id, it.metadata?.backdropUrl ?: it.posterUrl)
      }
    }

  override fun seasons(titleId: String): Flow<List<SeasonInfo>> = outline(titleId).map { pair ->
    val outline = pair?.first ?: return@map emptyList()
    val seasons = outline.allSeasons().map { SeasonInfo(it.number, it.entries.size, it.watched(false)) }
    // Files without episode numbers still need a page to be listed on.
    seasons.ifEmpty { if (outline.otherFiles.isEmpty()) emptyList() else listOf(SeasonInfo(1, 0, 0)) }
  }.distinctUntilChanged().flowOn(compute)

  override fun episodes(titleId: String, season: Int): Flow<List<EpisodeItem>> =
    combine(outline(titleId), data.personal) { pair, personal ->
      pair?.first?.season(season)?.entries?.map { it.item(pair.second, start(it, titleId, personal)) }.orEmpty()
    }.distinctUntilChanged().flowOn(compute)

  // Lists

  override fun watchlist(): Flow<List<TitleCard>> {
    indexer.start()
    return combine(data.watchlist(WATCHLIST), catalogue, marks) { list, current, marks ->
      list.map { card(it, current, marks) }
    }.distinctUntilChanged().flowOn(compute)
  }

  override fun search(query: String): Flow<List<TitleCard>> = flow {
    if (query.isBlank()) {
      emit(emptyList())
      return@flow
    }
    // The screen starts a new search per key press; a superseded one is cancelled here.
    delay(SEARCH_DEBOUNCE)
    emitAll(
      combine(ready, marks, ::Pair).mapLatest { (current, marks) ->
        // A rebuild of a large library has no keys for a moment; the last results stay.
        val search = current.search ?: return@mapLatest null
        val job = currentCoroutineContext().job
        val page = search.search(query, limit = SEARCH_RESULTS, isCancelled = { !job.isActive })
        cards(page.ids, current, marks)
      }.filterNotNull()
    )
  }.distinctUntilChanged().flowOn(compute)

  override fun pick(moodId: String?, excluded: Set<String>): Flow<Pick?> =
    combine(ready, marks, weekendDays, ::Triple).mapLatest { (current, marks, weekend) ->
      val now = clock()
      // One order per day, so that "Suggest Another" is stable through an evening.
      val seed = Random(LocalDate.parse(today()).toEpochDay() * 31 + moodId.hashCode()).nextLong()
      val context = MyraViewingContext.of(marks.personal, now, zone(), moodId?.let(MyraMood::fromId), seed, weekend)
      val records = if (excluded.isEmpty()) current.index.records else current.index.records.filter { it.id !in excluded }
      val best = MyraRecommender.recommend(records, marks.personal, context, 1).firstOrNull() ?: return@mapLatest null
      val card = cards(listOf(best.id), current, marks).firstOrNull() ?: return@mapLatest null
      Pick(card, best.reasons.first(), best.record.runtimeMinutes)
    }.distinctUntilChanged().flowOn(compute)

  override suspend fun deferPick(titleId: String) = data.notTonight(titleId)

  private fun kindOf(kind: TitleKind) = if (kind == TitleKind.Movie) Kind.MOVIE else Kind.SERIES

  override fun facets(kind: TitleKind): Flow<Map<Facet, List<String>>> = ready.map { current ->
    val values = Facet.entries.associateWith { HashSet<String>() }
    val wanted = kindOf(kind)
    for (record in current.index.records) {
      if (record.kind != wanted) continue
      val traits = record.traits
      values.getValue(Facet.Genre).addAll(traits.genres)
      traits.language?.let { values.getValue(Facet.Language).add(TitleFacetDerivation.languageLabel(it)) }
      traits.years.firstOrNull()?.let { values.getValue(Facet.Year).add(it) }
      traits.qualities.forEach { values.getValue(Facet.Quality).add(qualityLabel(it)) }
      values.getValue(Facet.Source).addAll(traits.sources)
    }
    values.mapValues { (facet, set) ->
      when (facet) {
        Facet.Year -> set.sortedDescending()
        Facet.Quality -> resolutionOrder.map(::qualityLabel).filter { it in set }
        else -> set.sorted()
      }
    }
  }.distinctUntilChanged().flowOn(compute)

  /** Ids of one browse page, in catalogue order. */
  private fun matching(current: Catalogue, kind: TitleKind, filter: BrowseFilter, marks: Marks): List<String> {
    val languages = current.index.records.asSequence().mapNotNull { it.traits.language }.toSet()
    val language = filter.values[Facet.Language]
    fun one(facet: Facet) = setOfNotNull(filter.values[facet])
    val selection = LibraryFilterSelection(
      kind = if (kind == TitleKind.Movie) LibraryKind.MOVIES else LibraryKind.SERIES,
      genres = one(Facet.Genre),
      languages = language?.let { label -> languages.filterTo(HashSet()) { TitleFacetDerivation.languageLabel(it) == label } }
        .orEmpty(),
      years = one(Facet.Year),
      qualities = one(Facet.Quality).map(::qualityValue).toSet(),
      sources = one(Facet.Source),
      hideWatched = filter.unwatchedOnly,
    )
    return current.index.filtered(marks.personal, HomeFilter(selection = selection)).asSequence()
      // An unselected kind filter returns everything, so the kind is checked here too.
      .filter { it.kind == kindOf(kind) }
      .filter {
        when (filter.category) {
          "All" -> true
          "Other Languages" -> it.traits.language.let { code -> code != null && code != "en" }
          else -> filter.category in it.traits.genres
        }
      }.map { it.id }.toList()
  }

  override fun browse(kind: TitleKind, filter: BrowseFilter): Flow<PagingData<TitleCard>> =
    combine(ready, marks) { current, marks -> Triple(matching(current, kind, filter, marks), current, marks) }
      // A rebuild that changes nothing here must not reset the grid.
      .distinctUntilChanged { old, new -> old.first == new.first && old.third == new.third }
      .flowOn(compute)
      .flatMapLatest { (ids, current, marks) ->
        Pager(PagingConfig(pageSize = PAGE, initialLoadSize = PAGE * 2, enablePlaceholders = false, maxSize = PAGE * 6)) {
          object : PagingSource<Int, TitleCard>() {
            override fun getRefreshKey(state: PagingState<Int, TitleCard>) = state.anchorPosition
            override suspend fun load(params: LoadParams<Int>): LoadResult<Int, TitleCard> {
              val offset = (params.key ?: 0).coerceIn(0, ids.size)
              val start = if (params is LoadParams.Prepend) (offset - params.loadSize).coerceAtLeast(0) else offset
              val end = if (params is LoadParams.Prepend) offset else (start + params.loadSize).coerceAtMost(ids.size)
              return try {
                LoadResult.Page(
                  cards(ids.subList(start, end), current, marks),
                  start.takeIf { it > 0 },
                  end.takeIf { it < ids.size },
                )
              } catch (error: CancellationException) {
                throw error
              } catch (error: Exception) {
                LoadResult.Error(error)
              }
            }
          }
        }.flow
      }

  override fun indexingStatus(): Flow<String?> = data.progress.map(::indexingLabel).distinctUntilChanged()

  // Writes

  override suspend fun versions(titleId: String): List<VersionInfo> {
    val title = data.title(titleId)?.title ?: return emptyList()
    val files = if (title.kind == Kind.MOVIE) title.versions
    else SeriesOutline(title, today()).continueWith()?.versions.orEmpty()
    return Releases.offered(files, titleId, data.personal.first()).map { it.info() }
  }

  override suspend fun toggleWatchlist(titleId: String) = data.toggleWatchlist(titleId)

  /** An episode has no watched flag of its own: its playback position says whether it was seen. */
  override suspend fun setWatched(titleId: String, watched: Boolean, episodeId: String?) = withContext(compute) {
    if (episodeId == null) return@withContext data.setWatched(titleId, watched)
    val title = data.title(titleId)?.title ?: return@withContext
    val entry = SeriesOutline(title, today()).allSeasons().flatMap { it.entries }.firstOrNull { it.id == episodeId }
      ?: return@withContext
    val minutes = entry.info?.minutes ?: title.metadata?.runtimeMinutes ?: EPISODE_MINUTES
    for (version in entry.versions) {
      val duration = version.duration.takeIf { it > 0 } ?: (minutes.coerceAtLeast(1) * 60.0)
      data.saveProgress(version.id, if (watched) duration else 0.0, duration)
    }
    patch(listOf(titleId))
  }

  override suspend fun setRating(titleId: String, stars: Int) = data.setRating(titleId, stars.takeIf { it > 0 })

  override suspend fun selectMood(moodId: String?) {
    mood.value = moodId
  }

  override suspend fun canSearchMatches(): Boolean = data.hasToken()

  override suspend fun searchMatches(name: String, year: String?, kind: TitleKind): List<MatchOption> =
    data.searchMatches(name, year, kindOf(kind)).map {
      MatchOption(it.providerId, it.title, it.year, kind, it.posterUrl)
    }

  override suspend fun fixMatch(
    titleId: String, name: String, year: String?, kind: TitleKind, providerId: Int?,
  ): FixResult = try {
    data.correctMatch(titleId, name, year, kindOf(kind), providerId)?.let { FixResult.Updated(it, kind) }
      ?: FixResult.Rejected("This title is no longer in the library.")
  } catch (error: IllegalArgumentException) {
    FixResult.Rejected(error.message ?: "The match could not be corrected.")
  }

  // Setup

  /** Runs the setup server for as long as the flow is collected. */
  fun setupStates(): Flow<SetupUiState> = channelFlow {
    val host = data.setupHost()
    try {
      while (true) {
        try {
          withContext(io) { host.start() }
          break
        } catch (error: java.io.IOException) {
          send(SetupUiState(status = error.message ?: "Setup could not start."))
          delay(SETUP_RETRY)
        }
      }
      combine(host.state.filterNotNull(), data.progress, ::setupState).collect { send(it) }
    } finally {
      host.stop()
    }
  }

  private fun setupState(state: SetupState, progress: IndexProgress): SetupUiState {
    val indexing = indexingLabel(progress)
    val running = progress.sources.values
    return SetupUiState(
      url = state.url,
      code = state.code,
      qrUrl = state.qrUrl,
      status = listOfNotNull(state.lastAction, indexing).joinToString(" · ").ifEmpty { "Waiting for your phone…" },
      progress = indexing?.let {
        running.count { it.state.name == "DONE" || it.state.name == "FAILED" }.toFloat() / running.size
      },
    )
  }

  // Settings

  override fun sources(): Flow<List<SourceStatus>> = combine(data.sources, data.progress) { sources, progress ->
    sources.map { source ->
      val running = progress.sources[source.id]?.state?.name
      val health = when {
        running == "QUEUED" || running == "SCANNING" -> "Indexing"
        source.lastError != null -> source.lastError!!
        source.failedFolders > 0 -> "${source.failedFolders} folders could not be read"
        source.lastScan == null -> "Not indexed yet"
        else -> "Healthy"
      }
      SourceStatus(source.id, source.name, source.url, health, healthy = health == "Healthy" || health == "Indexing")
    }
  }.distinctUntilChanged()

  override fun refreshSource(id: String) = data.refresh(id)
  override suspend fun refreshAll() = data.refreshAll()
  override suspend fun removeSource(id: String) = data.removeSource(id)
  override suspend fun hasToken() = data.hasToken()
  override suspend fun clearToken() = data.clearToken()

  /** Written beside the target and renamed, so a half-written export never has the real name. */
  override suspend fun export(): String = withContext(io) {
    val bytes = data.exportArchive()
    exportFolder.mkdirs()
    val time = java.time.Instant.ofEpochMilli(clock()).atZone(zone()).format(EXPORT_TIME)
    var file = File(exportFolder, "myra-export-$time.json")
    var copy = 2
    while (file.exists()) file = File(exportFolder, "myra-export-$time-${copy++}.json")
    val temporary = File.createTempFile("export", ".tmp", exportFolder)
    try {
      FileOutputStream(temporary).use {
        it.write(bytes)
        it.fd.sync()
      }
      if (!temporary.renameTo(file)) throw IOException("The export could not be saved.")
    } finally {
      temporary.delete()
    }
    file.absolutePath
  }

  suspend fun playerPreferences(): PlayerPreferences {
    val choices = playerChoices()
    return PlayerPreferences(
      defaultEngine = if (choices.vlc) PlayerEngine.VLC else PlayerEngine.MYRA,
      autoSwitchToVlc = choices.autoSwitch,
      subtitleSize = SubtitleSize.entries[choices.subtitleSize],
    )
  }

  override suspend fun playerChoices(): PlayerChoices = preferences.value ?: PlayerChoices(
    vlc = data.appSetting("player.vlc") == "true",
    autoSwitch = data.appSetting("player.autoSwitch") != "false",
    subtitleSize = data.appSetting("player.subtitleSize")?.toIntOrNull()?.coerceIn(0, SubtitleSize.entries.lastIndex) ?: 1,
  ).also { preferences.value = it }

  override suspend fun savePlayerChoices(choices: PlayerChoices) {
    preferences.value = choices
    data.setAppSetting("player.vlc", choices.vlc.toString())
    data.setAppSetting("player.autoSwitch", choices.autoSwitch.toString())
    data.setAppSetting("player.subtitleSize", choices.subtitleSize.toString())
  }

  private fun days(choice: WeekendChoice): Set<DayOfWeek> = when (choice) {
    WeekendChoice.AUTOMATIC -> weekend()
    WeekendChoice.FRIDAY_SATURDAY -> setOf(DayOfWeek.FRIDAY, DayOfWeek.SATURDAY)
    WeekendChoice.SATURDAY_SUNDAY -> setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)
  }

  override suspend fun weekendChoice(): WeekendChoice = weekendSetting.value
    ?: (WeekendChoice.entries.firstOrNull { it.name == data.appSetting("weekend") } ?: WeekendChoice.AUTOMATIC)
      .also { weekendSetting.value = it }

  override suspend fun saveWeekendChoice(choice: WeekendChoice) {
    weekendSetting.value = choice
    data.setAppSetting("weekend", choice.name)
  }

  override suspend fun storageUsedBytes(): Long = withContext(io) {
    storageFolders.sumOf { folder -> folder.walkBottomUp().filter { it.isFile }.sumOf { it.length() } }
  }

  private companion object {
    const val UP_NEXT = 20
    const val UP_NEXT_ROW = "upnext"
    const val MOODS_ROW = "moods"
    const val FOLLOWED = 100
    const val SIMILAR = 12
    const val WATCHLIST = 200
    const val PAGE = 24
    const val SEARCH_RESULTS = 30
    const val SEARCH_DEBOUNCE = 150L
    const val MAXIMUM_GAP = 60_000L
    const val ENRICH_BATCH = 10
    const val ENRICH_PAUSE = 30_000L
    const val ENRICH_REST = 10 * 60_000L
    const val SETUP_RETRY = 5_000L
    const val EPISODE_MINUTES = 45
    val EXPORT_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmmss", Locale.US)
  }
}
