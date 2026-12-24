@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.mehedee.myra.tv.library

import com.mehedee.myra.tv.core.BestVersionPicker
import com.mehedee.myra.tv.ui.model.TitleChoices
import com.mehedee.myra.tv.ui.model.RefreshSchedule
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.PagingSource
import androidx.paging.PagingState
import com.mehedee.myra.tv.core.EntertainmentPersonalData
import com.mehedee.myra.tv.core.HomeCategoryPreferences
import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.core.SeriesOutline
import com.mehedee.myra.tv.core.Trailers
import com.mehedee.myra.tv.core.home.*
import com.mehedee.myra.tv.core.franchise.FranchiseCatalogue
import com.mehedee.myra.tv.core.franchise.FranchiseSet
import com.mehedee.myra.tv.core.recommend.Discovery
import com.mehedee.myra.tv.core.recommend.Thumb
import com.mehedee.myra.tv.core.recommend.effectiveThumb
import com.mehedee.myra.tv.core.recommend.DiscoveryRow
import com.mehedee.myra.tv.core.recommend.KindDiscovery
import com.mehedee.myra.tv.core.recommend.KindSuggestions
import com.mehedee.myra.tv.core.recommend.MyraMood
import com.mehedee.myra.tv.core.recommend.MyraRecommender
import com.mehedee.myra.tv.core.recommend.MyraViewingContext
import com.mehedee.myra.tv.core.Title
import com.mehedee.myra.tv.core.Version
import com.mehedee.myra.tv.data.SavedReleaseTracks
import com.mehedee.myra.tv.data.TitleSummary
import com.mehedee.myra.tv.data.index.IndexProgress
import com.mehedee.myra.tv.data.setup.SetupState
import com.mehedee.myra.tv.data.tmdb.BulkStep
import com.mehedee.myra.tv.playback.Releases
import com.mehedee.myra.tv.playback.continueWith
import com.mehedee.myra.tv.player.PlayerEngine
import com.mehedee.myra.tv.player.PlayerPreferences
import com.mehedee.myra.tv.player.subtitles.SubtitleSizeStep
import com.mehedee.myra.tv.player.subtitles.SubtitleStyle
import com.mehedee.myra.tv.player.subtitles.SystemCaptions
import com.mehedee.myra.tv.player.tracks.Languages
import com.mehedee.myra.tv.player.tracks.PreferredLanguages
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
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.mehedee.myra.tv.data.TitleDetail as StoredTitle
import com.mehedee.myra.tv.ui.model.HomeRow as UiRow

/**
 * The real library behind the screens.
 *
 * One coroutine owns a compact [Catalogue] (records and search keys, never whole titles). It
 * is saved to [catalogueCache] after every build and loaded first at the next launch, so Home and
 * Search work at once and a rebuild runs only if the database changed since. It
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
  /** The built catalogue on disk. Without it every launch builds from the database. */
  private val catalogueCache: CatalogueCache? = null,
  /** Android's caption settings, the starting style of the subtitles. Null: the app default. */
  private val systemCaptions: () -> SystemCaptions? = { null },
  /** The curated franchise list; the one inside the app unless a test passes its own. */
  private val franchiseCatalogue: FranchiseCatalogue = bundledFranchises,
  /** Takes a title off the launcher's Continue watching row. */
  private val removeFromLauncher: suspend (String) -> Unit = {},
) : LibraryUiSource, RatingWriter, LibrarySettings, TitleChoices, MatchFixer, HomeCustomiser, LibraryPages {
  private val catalogue = MutableStateFlow<Catalogue?>(null)
  private val tonightChoice = MutableStateFlow(TonightChoice())
  private val preferences = MutableStateFlow<PlayerChoices?>(null)
  private val subtitleStyleState = MutableStateFlow(SubtitleStyle.DEFAULT)
  private val languageState = MutableStateFlow(PreferredLanguages())
  private val playerSettingsLoading = Mutex()
  @Volatile private var playerSettingsLoaded = false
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
  /** The database generation the shown catalogue was built from; changes beyond it need a rebuild. */
  @Volatile private var builtGeneration = Long.MIN_VALUE
  private val building = MutableStateFlow<LibraryBuild?>(null)
  private var buildCost = 0L
  /** Milliseconds the last rebuild stood still for playback. */
  private var heldForPlayback = 0L
  private val homeFilters = MutableStateFlow<HomeFilters?>(null)
  private val filterSettings: Flow<HomeFilters> = flow {
    homeHiding()
    emitAll(homeFilters.filterNotNull())
  }
  /** Titles without TMDB details that Home wants looked up next. */
  @Volatile private var wanted = emptyList<String>()
  private val headWanted = MutableStateFlow(emptyList<String>())
  /** The source facts of the catalogue being built or shown. */
  @Volatile private var builtSources: SourceFacts? = null
  private val sourceFacts: Flow<SourceFacts> =
    data.sources.map { list ->
      SourceFacts(
        list.associate { it.id to it.library },
        list.associate { it.id to "${it.name}\u0000${it.url}" },
      )
    }.distinctUntilChanged()
  private var resumeSeen = emptyMap<String, Long>()
  /** What players found in the releases that played, by file URL. The record factory reads it. */
  private val releaseTracks = java.util.concurrent.ConcurrentHashMap<String, ReleaseTracks>()
  private val tracksOf: (Version) -> ReleaseTracks? = { releaseTracks[it.id] }

  /** One [Discovery] per library, personal data, favourites and hour; it is not thread-safe, so [ranking] guards it. */
  private var cachedDiscovery: Triple<Catalogue, Triple<EntertainmentPersonalData, Long, Set<String>>, Discovery>? = null
  private val favourites: Set<String> get() = homeFilters.value?.favourites.orEmpty()
  private val ranking = Mutex()
  @Volatile private var rankingJob: Job? = null
  /** Every page passes the [favourites] of [filterSettings], so that all of them score alike. */
  private suspend fun <T> ranked(
    current: Catalogue, personal: EntertainmentPersonalData, favourites: Set<String>, use: (Discovery) -> T,
  ): T =
    ranking.withLock {
      rankingJob = currentCoroutineContext().job
      val key = Triple(personal, clock() / 3_600_000, favourites)
      val cached = cachedDiscovery?.takeIf { it.first === current && it.second == key }?.third
      use(cached ?: newDiscovery(current, personal, favourites) { rankingJob?.ensureActive() }.also {
        cachedDiscovery = Triple(current, key, it)
      })
    }

  private fun newDiscovery(
    current: Catalogue, personal: EntertainmentPersonalData, favourites: Set<String>, checkCancelled: () -> Unit = {},
  ) =
    discovery(current.index.records, personal, favourites, clock(), LocalDate.parse(HomeShelves.evening(clock(), zone())), checkCancelled)

  /** Ages count from the start of the [evening], so that a title keeps one match until 5 in the morning. */
  private fun discovery(
    records: List<TitleRecord>, personal: EntertainmentPersonalData, favourites: Set<String>, now: Long, evening: LocalDate,
    checkCancelled: () -> Unit,
  ) = Discovery(
    records, personal, now, evening.toEpochDay(), zone(), favourites,
    scoredAt = evening.atStartOfDay(zone()).toInstant().toEpochMilli(), checkCancelled,
  )

  /** Orders patches against the publication of a rebuild, which must not lose them. */
  private val writing = Mutex()
  private var patchedDuringRebuild: MutableSet<String>? = null

  private val indexer: Job by lazy<Job> {
    scope.launch {
      // Before anything counts a change: a saved catalogue that is current makes the first one moot.
      loadSavedCatalogue()
      expectBuild()
      // Only counts, so it stays on in the background: that is how the catch-up knows it is needed.
      launch {
        data.catalogueChanges().collect {
          val generation = data.catalogueGeneration()
          if (generation < 0 || generation != builtGeneration) dirty.update { it + 1 }
        }
      }
      // A source moved to another library files its titles elsewhere, and a renamed one may change their quality.
      launch {
        sourceFacts.collect { facts -> if (builtSources?.let { it != facts } == true) dirty.update { it + 1 } }
      }
      foreground.collectLatest { visible ->
        if (visible) coroutineScope {
          launch { keepBuilt() }
          launch { keepResumeFresh() }
          launch { keepLanguagesFresh() }
          launch { keepSourcesFresh() }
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

  // Pages of the viewer's own library

  override val collections: CollectionLibrary by lazy { Collections(data, ready, marks, ::cards, compute, clock) }
  override val attention: AttentionLibrary by lazy { Attention(data, ready, { cards(it, catalogue.value, marks.first()) }, compute) }
  override val insights: InsightsLibrary by lazy { Insights(data, ready, marks, compute, clock, zone) }

  override suspend fun clearContinueWatching(titleId: String?) {
    val changed = data.clearContinueWatching(titleId)
    // Also those beyond the row, whose records would keep the old position.
    patch(changed)
    changed.forEach { removeFromLauncher(it) }
  }

  // Index

  /** Reads a source again once it is older than the schedule. Never while a film plays. */
  private suspend fun keepSourcesFresh() {
    // The first minute belongs to Home, and a library that is being built has the processor to itself.
    catalogue.filterNotNull().first()
    delay(REFRESH_DELAY)
    while (true) {
      data.awaitIdle()
      refreshDue()
      delay(REFRESH_CHECK)
    }
  }

  private suspend fun refreshDue() {
    val days = refreshSchedule().days ?: return
    val now = clock()
    val busy = data.progress.value.sources
    for (source in data.sources.first()) {
      if (busy[source.id]?.state?.name.let { it == "QUEUED" || it == "SCANNING" }) continue
      // A source that failed counts too: one that is out of reach is not asked again every hour.
      val tried = maxOf(source.lastScan ?: 0, source.lastProblem ?: 0)
      if (now - tried >= days * DAY) data.refresh(source.id)
    }
  }

  override suspend fun refreshSchedule(): RefreshSchedule =
    RefreshSchedule.entries.firstOrNull { it.name == data.appSetting("refresh.schedule") } ?: RefreshSchedule.DAILY

  override suspend fun saveRefreshSchedule(schedule: RefreshSchedule) =
    data.setAppSetting("refresh.schedule", schedule.name)

  private suspend fun keepBuilt() {
    // A rebuild that stopped half way left the catalogue without search keys.
    if (catalogue.value?.let { it.search == null } == true) dirty.update { it + 1 }
    dirty.collect { version ->
      if (version == built) return@collect
      // Rebuilding an index that holds titles waits longer the longer a build takes.
      if ((catalogue.value?.index?.count ?: 0) > 0) {
        delay((buildCost * 10).coerceIn(minimumRebuildGap, maxOf(minimumRebuildGap, MAXIMUM_GAP)))
        // Once for a whole batch of lookups.
        data.enriching.first { !it }
      }
      // Never beside a film, not even the first build.
      data.awaitIdle()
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
      buildCost = clock() - started - heldForPlayback
      // A failed rebuild left the library without search keys, so try again.
      if (catalogue.value?.let { it.search == null } == true) {
        delay(MAXIMUM_GAP)
        dirty.update { it + 1 }
      }
    }
  }

  /**
   * Puts the catalogue of the last launch in place, so nothing waits for a build. A catalogue built
   * from other source facts (library, name or address) is not shown at all: it would file titles
   * under the old libraries, and World titles would appear on Home until the rebuild ends. Home then
   * draws its saved rows or the placeholder. One that only lags in generation is shown, and the
   * rebuild that follows brings it up to date.
   */
  private suspend fun loadSavedCatalogue() {
    val cache = catalogueCache ?: return
    if (catalogue.value != null) return
    val saved = withContext(io) { cache.read() } ?: return
    val facts = sourceFacts.first()
    if (saved.stamp.libraries != facts.libraries || saved.stamp.origins != facts.origins) return
    builtSources = facts
    builtGeneration = saved.stamp.generation
    catalogue.value = saved.catalogue
  }

  /** Nothing is saved, so Home has nothing to show until the first build is done. */
  private fun expectBuild() {
    if (catalogue.value == null && building.value == null) building.value = LibraryBuild(0, 0)
  }

  /** Saves the catalogue for the next launch; a failure only costs that launch a build. */
  private suspend fun saveCatalogue(saved: Catalogue, generation: Long, facts: SourceFacts) {
    val cache = catalogueCache ?: return
    withContext(io) {
      runCatching { cache.write(saved, CatalogueCache.Stamp(generation, facts.libraries, facts.origins)) }
    }
  }

  /** Only while there is no catalogue at all: once one is shown, Home has rows and a rebuild is quiet. */
  override fun libraryBuild(): Flow<LibraryBuild?> =
    combine(building, catalogue) { build, current -> build.takeIf { current == null } }.distinctUntilChanged()

  internal suspend fun rebuild() {
    val old = writing.withLock {
      patchedDuringRebuild = HashSet()
      catalogue.value
    }
    // Two sets of search keys would not fit beside each other in a large library.
    if (old != null && old.index.count > 0) old.releaseSearch()
    val facts = sourceFacts.first()
    builtSources = facts
    // Read before the data, so the saved catalogue is at least as new as this number says.
    val generation = data.catalogueGeneration().also { builtGeneration = it }
    readReleaseTracks()
    val builder = Catalogue.Builder(old, facts.libraries, tracksOf)
    val hold = PlaybackHold()
    suspend fun holdWhilePlaying() {
      hold.enter(clock())
      try {
        data.awaitIdle()
      } finally {
        hold.leave(clock())
      }
    }
    val total = data.titleCount()
    building.value = LibraryBuild(0, total)
    try {
      // One coroutine reads, another makes records, so the database and the processor work together.
      coroutineScope {
        val batches = Channel<List<Title>>(PIPELINE)
        launch(compute) {
          var done = 0
          for (batch in batches) {
            // The reader stops for playback, but batches it already queued must not run beside a film.
            holdWhilePlaying()
            batch.forEach(builder::add)
            done += batch.size
            building.value = LibraryBuild(done, maxOf(total, done))
          }
        }
        data.forEachTitleBatch { batch ->
          holdWhilePlaying()
          batches.send(batch)
        }
        batches.close()
      }
      holdWhilePlaying()
      val next = builder.build()
      val missed = writing.withLock {
        catalogue.value = next
        patchedDuringRebuild.orEmpty().also { patchedDuringRebuild = null }
      }
      patch(missed)
      saveCatalogue(next, generation, facts)
    } finally {
      heldForPlayback = hold.total()
      building.value = null
    }
  }

  private suspend fun keepResumeFresh() {
    refreshChangedHistory()
    data.continueWatching(UP_NEXT).collect { watching ->
      val now = watching.associate { it.title.id to it.updated }
      val changed = (resumeSeen.keys + now.keys).filter { resumeSeen[it] != now[it] }
      patch(changed)
      resumeSeen = now
    }
  }

  /**
   * Remakes the records of [ids]. The title read suspends, and a rebuild may publish a new index
   * meanwhile; a record made by the old catalogue's factory must not enter it. So the catalogue is
   * checked again under the lock that publication takes, and the work is redone against the new one.
   */
  private suspend fun patch(ids: Collection<String>) = withContext(compute) {
    if (ids.isEmpty()) return@withContext
    while (true) {
      val before = catalogue.value ?: return@withContext
      val factory = before.factory(tracksOf)
      val records = ids.mapNotNull { id -> data.title(id)?.title?.let(factory::record) }
      val done = writing.withLock {
        // Also for a rebuild that publishes after this: it replays these ids against its own factory.
        patchedDuringRebuild?.addAll(ids)
        val now = catalogue.value
        if (now != null && now.index !== before.index) false
        else {
          catalogue.update { it?.patched(records) }
          true
        }
      }
      if (done) return@withContext
    }
  }

  /** Reads the stored languages into the map that the record factory uses. */
  private suspend fun readReleaseTracks(): Map<String, SavedReleaseTracks> {
    val now = data.releaseTracks().associateBy { it.url }
    releaseTracks.keys.retainAll(now.keys)
    for ((url, saved) in now) releaseTracks[url] = ReleaseTracks(saved.audio, saved.subtitles)
    return now
  }

  /**
   * Languages that a player found in a release replace the guess from its file name on cards and title
   * pages. A saved catalogue lags behind them, so every title with stored languages is made again once
   * per launch; later, only the ones that changed. The database generation does not count them.
   */
  private suspend fun keepLanguagesFresh() {
    var seen = emptyMap<String, SavedReleaseTracks>()
    data.releaseTrackChanges().collect {
      // The factory reads the map, so the languages are in it before the records are made again.
      val now = readReleaseTracks()
      val changed = now.values.filter { seen[it.url] != it }.map { it.titleId }.distinct()
      seen = now
      patch(changed)
    }
  }

  /**
   * History edited while the app was closed (an archive import, say) leaves saved records with old
   * resume and runtime values, and the generation does not count history. Every title whose last
   * play differs from its record is made again.
   */
  private suspend fun refreshChangedHistory() {
    val played = data.lastPlayedByTitle()
    val current = catalogue.value ?: return
    val stale = withContext(compute) {
      val ids = HashSet<String>()
      for (record in current.index.records) if (record.lastPlayed != played[record.id]) ids.add(record.id)
      ids.toList()
    }
    patch(stale)
  }

  // Cards

  private suspend fun cards(ids: List<String>, catalogue: Catalogue?, marks: Marks): List<TitleCard> {
    val rows = data.summaries(ids)
    return ids.mapNotNull { id -> rows[id]?.let { card(it, catalogue, marks) } }
  }

  private fun card(summary: TitleSummary, catalogue: Catalogue?, marks: Marks) =
    card(summary, catalogue?.index?.record(summary.id), marks, catalogue?.seasons?.get(summary.id), favourites)

  // Home

  override fun home(): Flow<HomeFeed> = channelFlow {
    indexer.start()
    launch { enrichHead() }
    launch { enrichWhileIdle() }
    var written: HomeSnapshot? = null
    var shown: HomeSnapshot? = null
    val arranged = combine(catalogue, marks, weekendDays, filterSettings, evenings(), ::HomeInput)
      .transformLatest { (current, marks, weekend, filters, evening) ->
        suspend fun show(snapshot: HomeSnapshot, built: Boolean) {
          shown = snapshot
          emit(Arranged(snapshot, feed(snapshot, current, marks), built))
        }
        if (current == null) {
          savedHome(marks, filters, evening)?.let { show(it, built = false) }
        } else {
          // Ranking a large library takes seconds, and a rebuild starts it again.
          shown?.let { withoutStopped(it, current, marks, filters.favourites, evening) }?.let { show(it, built = false) }
          show(arrange(current, marks, weekend, filters, evening), built = true)
        }
      }
    arranged.collectLatest { home ->
      // A saved Home whose titles are all gone says nothing about the library.
      if (!home.built && home.feed.hero == null && home.feed.rows.isEmpty()) return@collectLatest
      send(home.feed)
      if (home.built && home.snapshot != written) withContext(io) {
        runCatching { home.snapshot.write(snapshotFile) }
        written = home.snapshot
      }
    }
  }.distinctUntilChanged().flowOn(compute)

  private data class HomeInput(
    val catalogue: Catalogue?,
    val marks: Marks,
    val weekend: Set<DayOfWeek>,
    val filters: HomeFilters,
    val evening: String,
  )

  private class Arranged(val snapshot: HomeSnapshot, val feed: HomeFeed, val built: Boolean)

  /**
   * The current evening, and each following one while the app is in front. The wait is cut into
   * short steps, because a delay does not count the time the TV sleeps.
   */
  private fun evenings(): Flow<String> = foreground.flatMapLatest { visible ->
    if (!visible) emptyFlow() else flow {
      while (true) {
        val now = clock()
        emit(HomeShelves.evening(now, zone()))
        delay((HomeShelves.nextRollover(now, zone()) - now).coerceIn(1, ROLLOVER_CHECK))
      }
    }
  }.distinctUntilChanged()

  /** The Home of the last launch, until the index is built. */
  private suspend fun savedHome(marks: Marks, filters: HomeFilters, evening: String): HomeSnapshot? {
    // Rows saved under other Home choices would bring back what the user hid.
    val stamp = HomeSnapshot.stamp(marks.personal.homeCategories, filters)
    val saved = withContext(io) { HomeSnapshot.read(snapshotFile) }?.takeIf { it.choices == stamp } ?: return null
    // An earlier evening's pick is over; what is half watched is not.
    return if (saved.evening == evening || saved.eyebrow == CONTINUE_EYEBROW) saved else saved.copy(hero = null)
  }

  /**
   * [shown] without the titles that left Continue Watching, or null when none did. The next started title takes
   * the hero, else the evening's pick, else the best suggestion on Home. Nothing is ranked.
   */
  private suspend fun withoutStopped(
    shown: HomeSnapshot, current: Catalogue, marks: Marks, favourites: Set<String>, evening: String,
  ): HomeSnapshot? {
    val resumedHero = shown.hero?.takeIf { shown.eyebrow == CONTINUE_EYEBROW }
    val started = shown.rows.firstOrNull { it.id == UP_NEXT_ROW }?.ids.orEmpty() + listOfNotNull(resumedHero)
    if (started.all { it in marks.resume }) return null
    val index = current.index
    val watching = marks.resume.keys.toList()
    val resumed = watching.firstOrNull { index.record(it)?.isWorld != true }
    val rows = shown.rows.map { if (it.id == UP_NEXT_ROW) it.copy(ids = watching.filter { id -> id != resumed }) else it }.filter {
      it.id != UP_NEXT_ROW || it.ids.isNotEmpty()
    }
    if (resumed != null) return shown.copy(hero = resumed, rows = rows)
    if (resumedHero == null) return shown.copy(rows = rows)
    val personal = marks.personal
    val needsDetails = data.hasToken()
    val turnedDown = personal.recommendationFeedback?.dismissed.orEmpty()
    fun suits(id: String) = index.record(id)?.let {
      !it.isWorld && id !in turnedDown && Thumb.of(personal.thumbs?.get(id)) != Thumb.DOWN && HomeShelves.mayHeadline(it, personal, needsDetails)
    } == true
    fun suggests(row: HomeSnapshot.Row) = row.id == HomeLayout.RECOMMENDED || row.id.startsWith("${HomeLayout.RECOMMENDED}:")
    fun isFavourite(id: String) = index.record(id)?.let { record -> KindDiscovery.genres(record).any { it in favourites } } == true
    val pick = savedHero(evening)?.takeIf(::suits)
      ?: rows.filter(::suggests).flatMap { it.ids }.filter(::suits).let { it.firstOrNull(::isFavourite) ?: it.firstOrNull() }
        ?.also { saveHero(evening, it) }
    return shown.copy(
      hero = pick, eyebrow = PICK_EYEBROW,
      rows = rows.map { if (suggests(it)) it.copy(ids = it.ids - setOfNotNull(pick)) else it }.filter { !suggests(it) || it.ids.isNotEmpty() },
    )
  }

  private suspend fun savedHero(evening: String): String? =
    data.appSetting(HERO)?.split('\n', limit = 2)?.takeIf { it.size == 2 && it[0] == evening }?.get(1)

  private suspend fun saveHero(evening: String, id: String) = data.setAppSetting(HERO, "$evening\n$id")

  /** Decides which titles each row shows. */
  private suspend fun arrange(
    current: Catalogue, marks: Marks, weekend: Set<DayOfWeek>, filters: HomeFilters, evening: String,
  ): HomeSnapshot {
    val index = current.index
    val choices = HomeSnapshot.stamp(marks.personal.homeCategories, filters)
    if (index.count == 0) return HomeSnapshot(null, "", emptyList(), choices, evening)
    val personal = marks.personal
    val watching = marks.resume.keys.toList()
    val now = clock()
    val shelves = HomeShelves(index.records, personal, filters, LocalDate.parse(evening).year)
    val context = MyraViewingContext.of(
      personal, now, zone(), seed = LocalDate.parse(evening).toEpochDay(), weekend = weekend,
    ).copy(favourites = filters.favourites)
    // A resumed World title stays in the Continue Watching row but never becomes the Home hero.
    val resumed = watching.firstOrNull { id -> index.record(id)?.isWorld != true }
    val hero = resumed ?: tonightHero(shelves, context, evening)

    val preferences = personal.homeCategories ?: HomeCategoryPreferences()
    val counts = index.homeCounts
    val top250 = shelves.top250()
    val rows = ArrayList<HomeSnapshot.Row>()
    fun add(id: String, title: String, ids: List<String>, style: RowStyle = RowStyle.Poster) {
      if (ids.isNotEmpty()) rows.add(HomeSnapshot.Row(id, title, style, ids))
    }
    val specs = HomeLayout.arrange(HomeLayout.defaults(counts.keys, top250.isNotEmpty()), preferences)
    val discovered =
      if (!HomeLayout.isShown(preferences, HomeLayout.RECOMMENDED)) emptyList()
      else discoveryRows(index.records, shelves, personal, context, evening, hero)
        .filter { row -> subRow(row.id).let { it == null || HomeLayout.isShown(preferences, it) } }
    for (spec in specs) {
      if (!HomeLayout.isShown(preferences, spec.id)) continue
      when (spec.id) {
        // The hero is the first of them that is not World; every other one stays, World titles included.
        HomeLayout.CONTINUE -> add(UP_NEXT_ROW, spec.title, watching.filter { it != resumed }, RowStyle.Landscape)
        // A tile for each category that Home shows, in the same order as their rows.
        HomeLayout.BROWSE -> {
          val kinds = specs.mapNotNull { HomeCategoryKind.fromId(it.id) }.filter { HomeLayout.isShown(preferences, it.id) }
          val leads = shelves.leads(kinds)
          if (leads.isNotEmpty()) {
            rows.add(HomeSnapshot.Row(
              spec.id, spec.title, RowStyle.Browse, leads.values.toList(),
              tiles = leads.keys.map { it.id to counts.getValue(it) },
            ))
          }
        }
        HomeLayout.NEW -> add(spec.id, spec.title, shelves.newOnServers())
        HomeLayout.LATEST -> add(spec.id, spec.title, shelves.latest())
        HomeLayout.TOP_250 -> add(spec.id, spec.title, top250)
        HomeLayout.TOP_RATED -> add(spec.id, spec.title, shelves.topRated())
        // Discovery's rows share the place, and the Customise Home switch, of "Recommended for You".
        HomeLayout.RECOMMENDED ->
          for (row in discovered) {
            val id = if (row.id == TOP_PICKS) spec.id else "${spec.id}:${row.id}"
            rows.add(HomeSnapshot.Row(
              id, row.title, RowStyle.Poster, row.items.map { it.id }, row.items.associate { it.id to (it.match to it.reason) },
            ))
          }
        HomeLayout.WATCHLIST ->
          add(spec.id, spec.title, index.records.filter { it.id in personal.watchlist }.map { it.id }.take(HomeShelves.ROW))
        HomeLayout.NEW_EPISODES -> {
          // World series have their own page.
          val followed = personal.followed
            .filter { index.record(it)?.let { record -> record.kind == Kind.SERIES && !record.isWorld } == true }
            .take(FOLLOWED)
          val fresh = HomeRows.newEpisodeTitleIds(followed.mapNotNull { data.title(it)?.title }, personal)
          add(spec.id, spec.title, fresh.take(HomeShelves.ROW))
        }
        HomeLayout.COLLECTIONS -> {
          for (collection in personal.collections) {
            add(
              "collection-${collection.id}", collection.name,
              index.records.filter { it.id in collection.titleIDs && !it.isWorld }.map { it.id }.take(HomeShelves.ROW),
            )
          }
          // Smart collections pinned on the Collections page. Like other automatic rows they keep to Home's filters.
          val pinned = SmartCollections.of(personal).filter { it.pinnedToHome }
          if (pinned.isNotEmpty()) {
            val candidates = index.records.filter { !filters.hides(it) && !it.isWorld }
            for (smart in pinned) add("collection-${smart.id}", smart.name, smartTitles(smart, personal, candidates, now).take(HomeShelves.ROW))
          }
        }
        else -> HomeCategoryKind.fromId(spec.id)?.let {
          add(spec.id, spec.title, shelves.category(it, pinned = spec.id in preferences.pinned))
        }
      }
    }
    // The hero and what is being watched first: they are the first thing on screen and sit in no row
    // of `shown` (the hero) or outside the suggestions (resumed and World titles).
    val head = (listOfNotNull(hero) + watching).distinct().filter { id ->
      // Not looked up, or known from a TMDB list only.
      index.record(id)?.let { it.metadataRating == null || (it.metadataRuntime == null && it.facts == DiscoveryFacts.NONE) } == true
    }
    // A title that is known from a list only has no cast or runtime yet, so every shown title is asked for.
    val shown = rows.flatMap { it.ids }
    wanted = (head + shown + shelves.needingDetails(shown, WANTED)).distinct()
    headWanted.value = head
    if (preferences.isShown(HomeSection.TONIGHT)) {
      // As on the Mac, near the top: right after what is half watched.
      rows.add(rows.indexOfFirst { it.id == UP_NEXT_ROW } + 1, HomeSnapshot.Row(HomeSnapshot.TONIGHT_ROW, "Tonight", RowStyle.Tonight, emptyList()))
    }
    return HomeSnapshot(hero, if (resumed != null) CONTINUE_EYEBROW else PICK_EYEBROW, rows, choices, evening)
  }

  /** The Discovery rows of Home, from what Home may suggest. Taste learns from the whole library. */
  private suspend fun discoveryRows(
    records: List<TitleRecord>, shelves: HomeShelves, personal: EntertainmentPersonalData,
    context: MyraViewingContext, evening: String, hero: String?,
  ): List<DiscoveryRow> {
    // A newer library or personal data cancels this pass.
    val job = currentCoroutineContext().job
    val discovery = discovery(records, personal, context.favourites, context.now, LocalDate.parse(evening)) { job.ensureActive() }
    // Another release of a film that was seen or turned down is that film too.
    val seen = discovery.excludedFilms()
    val suggestible = shelves.suggestible.associateBy { it.id }
    return discovery.rows { it.id in suggestible && it.id != hero && Discovery.filmKey(it) !in seen }
  }

  /**
   * One pick per evening. It stays through every rebuild until 5 in the morning for as long as it
   * still qualifies: not dismissed, finished or disliked, and its files and details still good.
   */
  private suspend fun tonightHero(shelves: HomeShelves, context: MyraViewingContext, evening: String): String? {
    // Without a token there will never be ratings or backdrops to ask for.
    val needsDetails = data.hasToken()
    val saved = savedHero(evening)
    if (saved != null && shelves.stillSuitsHero(saved, context, needsDetails)) return saved
    val pick = shelves.hero(context, currentCoroutineContext().job.let { job -> { job.ensureActive() } }) ?: if (needsDetails) null else shelves.heroWithoutDetails(context)
    if (pick != null) saveHero(evening, pick)
    return pick
  }

  /** The Customise Home switch of a Discovery row other than Top Picks. */
  private fun subRow(id: String): String? = when {
    id.startsWith("because:") -> BECAUSE_SWITCH
    id.startsWith(GENRE_PREFIX) -> GENRES_SWITCH
    id == SHORT_ROW -> SHORT_SWITCH
    else -> null
  }

  private suspend fun feed(snapshot: HomeSnapshot, current: Catalogue?, marks: Marks): HomeFeed {
    val cards = cards(snapshot.titleIds, current, marks).associateBy { it.id }
    val rows = snapshot.rows.map { row ->
      if (row.style == RowStyle.Tonight) UiRow(row.id, row.title, row.style)
      else if (row.style == RowStyle.Browse) UiRow(row.id, row.title, row.style, categories = row.ids.zip(row.tiles).mapNotNull { (lead, tile) ->
        val card = cards[lead] ?: return@mapNotNull null
        val kind = HomeCategoryKind.fromId(tile.first) ?: return@mapNotNull null
        CategoryCard(kind.id, kind.displayName, kind.about, tile.second, card.poster, card.backdrop)
      } + listOfNotNull(current?.index?.count?.let(::allTitlesTile)))
      else UiRow(
        row.id, row.title, row.style,
        row.ids.mapNotNull { id -> cards[id]?.let { card -> row.notes[id]?.let { card.copy(match = it.first, reason = it.second) } ?: card } },
        seeAll = seeAll(row.id, row.title),
      )
    }.filter { it.style == RowStyle.Tonight || it.items.isNotEmpty() || it.categories.isNotEmpty() }
    val hero = snapshot.hero?.let(cards::get)?.let { HeroItem(it, snapshot.eyebrow) }
    return HomeFeed(hero, if (cards.isEmpty()) emptyList() else rows)
  }

  // Movies and Series

  private val rankedKinds = java.util.concurrent.ConcurrentHashMap<TitleKind, RankedKind>()
  /** How often a Movies or Series page was ranked; for tests. */
  @Volatile internal var kindRankings = 0

  private data class KindInput(val catalogue: Catalogue, val marks: Marks, val key: KindKey)

  /** Ranked once per evening and library. What the viewer watches or turns down later only leaves the page. */
  override fun discover(kind: TitleKind): Flow<KindFeed> =
    combine(ready, marks, weekendDays, filterSettings, evenings()) { current, marks, weekend, filters, evening ->
      KindInput(current, marks, KindKey(evening, weekend, filters))
    }.mapLatest { (current, marks, key) ->
      val index = current.index
      val known = rankedKinds[kind]?.takeIf { it.index === index && it.key == key }
        ?: RankedKind(index, key, rankKind(kind, current, marks, key)).also { rankedKinds[kind] = it }
      val now = ranked(current, marks.personal, key.filters.favourites) { known.suggestions.without(it, index::record) }
      val cards = cards(now.titleIds, current, marks).associateBy { it.id }
      now.feed(kind, index.records.count { it.kind == kind.core }, cards)
    }.distinctUntilChanged().flowOn(compute)

  private suspend fun rankKind(kind: TitleKind, current: Catalogue, marks: Marks, key: KindKey): KindSuggestions {
    kindRankings++
    val evening = LocalDate.parse(key.evening)
    val context = MyraViewingContext.of(marks.personal, clock(), zone(), seed = evening.toEpochDay(), weekend = key.weekend)
      .copy(favourites = key.filters.favourites)
    val shelves = HomeShelves(current.index.records, marks.personal, key.filters, evening.year)
    return ranked(current, marks.personal, key.filters.favourites) {
      KindDiscovery.build(kind.core, it, shelves, marks.personal, context, started = marks.resume.keys)
    }
  }

  // Tonight

  /** How often the Tonight line was ranked; for tests. */
  @Volatile internal var tonightRankings = 0

  /**
   * Separate from [home], so that a passing minute or another choice touches no other row. The titles are ranked
   * when the library, the viewer's data or a choice changes; each minute only lays them out again.
   */
  @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
  override fun tonight(): Flow<TonightFeed?> {
    val inputs = combine(catalogue.filterNotNull(), marks, weekendDays, filterSettings, evenings(), ::HomeInput)
    // Line or list is only a way to draw it.
    val asked = tonightChoice.map { it.copy(list = false) }.distinctUntilChanged()
    val planned = combine(inputs, asked, ::Pair).flatMapLatest { (input, choice) ->
      flow {
        var ranked: RankedTonight? = null
        minutes().collect { now ->
          val finishBy = choice.finishAfter(now)
          var plan = ranked?.plan(now, finishBy)
          if (plan == null || ranked!!.isOver(plan, finishBy)) {
            tonightRankings++
            plan = rankTonight(input, choice, now, finishBy).also { ranked = it }.plan(now, finishBy)
          }
          val ids = plan.blocks.map { it.titleId } + listOfNotNull(plan.blocked?.titleId)
          emit(plan.feed(choice, zone(), cards(ids, input.catalogue, input.marks).associateBy { it.id }))
        }
      }
    }
    return combine(planned, tonightChoice) { feed, choice -> feed.copy(choice = feed.choice.copy(list = choice.list)) }
      .distinctUntilChanged().flowOn(compute)
  }

  private suspend fun rankTonight(input: HomeInput, choice: TonightChoice, now: Long, finishBy: Long?): RankedTonight {
    val index = input.catalogue!!.index
    val personal = input.marks.personal
    val evening = LocalDate.parse(input.evening)
    val context = MyraViewingContext.of(
      personal, now, zone(), choice.mood?.let(MyraMood::fromId), evening.toEpochDay() + choice.shuffle, input.weekend,
    ).copy(favourites = input.filters.favourites)
    val job = currentCoroutineContext().job
    return rankTonight(
      index.records, HomeShelves(index.records, personal, input.filters, evening.year), personal, context,
      input.marks.resume.mapValues { it.value.remainingMinutes }, index::record, finishBy,
    ) { job.ensureActive() }
  }

  /** The time now and at every full minute, while the app is in front. */
  private fun minutes(): Flow<Long> = foreground.flatMapLatest { visible ->
    if (!visible) emptyFlow() else flow {
      while (true) {
        val now = clock()
        emit(now)
        delay(MINUTE - now % MINUTE)
      }
    }
  }

  override suspend fun changeTonight(change: (TonightChoice) -> TonightChoice) = tonightChoice.update(change)

  /**
   * Looks the hero and Continue Watching titles up as soon as Home shows them, without the pause
   * between batches. Waits while indexing or playing, and does nothing without a token.
   */
  private suspend fun enrichHead() {
    headWanted.filter { it.isNotEmpty() }.distinctUntilChanged().collectLatest { ids ->
      while (true) {
        data.awaitIdle()
        if (!data.progress.value.isRunning && !data.isPlaying && data.hasToken()) break
        delay(HEAD_RETRY)
      }
      try {
        data.enrichPending(ids.size.coerceAtMost(HEAD_BATCH), ids)
      } catch (error: CancellationException) {
        throw error
      } catch (_: Exception) {
        // The slow loop below tries again.
      }
    }
  }

  /**
   * Small TMDB batches while Home is open, nothing is indexing and a token exists. The franchise backfill
   * has the lowest priority but a fair share: when nothing new needs looking up it runs, and while general
   * lookups keep finding titles it still runs every [BACKFILL_SHARE]th cycle once the titles Home wants are
   * done. After TMDB asks to slow down (HTTP 429) nothing is sent, lookups and backfill alike, until it ends.
   */
  private suspend fun enrichWhileIdle() {
    var cycle = 0
    while (true) {
      delay(ENRICH_PAUSE)
      if (data.progress.value.isRunning || data.isPlaying || !data.hasToken()) continue
      if (waitOutPause()) continue
      val lists = if (catalogue.value != null) matchLists() else BulkStep.NONE
      if (waitOutPause()) continue
      cycle++
      val found = try {
        data.enrichPending(ENRICH_BATCH, wanted)
      } catch (error: CancellationException) {
        throw error
      } catch (_: Exception) {
        0
      }
      // A 429 in this batch ends the cycle: the backfill does not start right after it.
      if (waitOutPause()) continue
      if (!backfillTurn(found, cycle, found > 0 && data.anyNeedingMetadata(wanted), BACKFILL_SHARE)) continue
      val filled = try {
        data.backfillFranchises(franchiseCatalogue, FRANCHISE_BATCH)
      } catch (error: CancellationException) {
        throw error
      } catch (_: Exception) {
        0
      }
      if (filled == 0 && found == 0 && lists == BulkStep.NONE) delay(ENRICH_REST)
    }
  }

  /**
   * Makes most titles known from TMDB's lists before they are looked up one by one. The popular lists run
   * without a break but for a moment that lets the rows of Home catch up; the lists by language share
   * the time with the single lookups.
   */
  private suspend fun matchLists(): BulkStep {
    while (true) {
      val left = try {
        data.bulkMatch()
      } catch (error: CancellationException) {
        throw error
      } catch (_: Exception) {
        return BulkStep.NONE
      }
      if (left != BulkStep.POPULAR) return left
      delay(BULK_PAUSE)
    }
  }

  /** Waits for the end of a TMDB pause; true when there was one. */
  private suspend fun waitOutPause(): Boolean {
    val left = data.tmdbPausedForMillis()
    if (left <= 0) return false
    delay(left)
    return true
  }

  // Franchises

  private val franchiseSet: Flow<FranchiseSet> by lazy {
    data.franchises(franchiseCatalogue).shareIn(scope, SharingStarted.WhileSubscribed(5_000, 0), 1)
  }
  private val hiddenFranchises = MutableStateFlow<Set<String>?>(null)
  private val hiddenFlow: Flow<Set<String>> = flow {
    if (hiddenFranchises.value == null) hiddenFranchises.value = parseHidden(data.appSetting(HIDDEN_FRANCHISES))
    emitAll(hiddenFranchises.filterNotNull())
  }

  override fun franchises(): Flow<List<FranchiseCard>> = combine(franchiseSet, hiddenFlow) { set, hidden ->
    set.listed.filter { it.id !in hidden }.sortedWith(franchiseOrder).map { it.card() }
  }.distinctUntilChanged().flowOn(compute)

  /**
   * The Home row: World titles (Hindi, South Indian, Bangla, Korean) belong on their own pages, so a
   * franchise whose titles on the servers are mostly World titles is left out, and the others play and
   * count their non-World titles only. Nothing shows before the catalogue is known.
   */
  override fun homeFranchises(): Flow<List<FranchiseCard>> = channelFlow {
    indexer.start()
    combine(franchiseSet, hiddenFlow, catalogue) { set, hidden, current ->
      val index = current?.index ?: return@combine emptyList()
      set.listed.filter { it.id !in hidden }.sortedWith(franchiseOrder)
        .mapNotNull { it.homeCard { id -> index.record(id)?.isWorld == true } }
    }.collect { send(it) }
  }.distinctUntilChanged().flowOn(compute)

  override fun hiddenFranchises(): Flow<List<FranchiseCard>> = combine(franchiseSet, hiddenFlow) { set, hidden ->
    set.listed.filter { it.id in hidden }.sortedWith(franchiseOrder).map { it.card() }
  }.distinctUntilChanged().flowOn(compute)

  override fun franchise(id: String): Flow<FranchiseDetail?> = channelFlow {
    indexer.start()
    combine(franchiseSet, catalogue, marks, ::Triple).collectLatest { (set, current, marks) ->
      val franchise = set.get(id)?.takeIf { it.onServer > 0 }
      send(franchise?.detail(cards(franchise.entries.mapNotNull { it.titleId }, current, marks).associateBy { it.id }))
    }
  }.distinctUntilChanged().flowOn(compute)

  override fun titleFranchises(titleId: String): Flow<List<FranchiseLink>> =
    franchiseSet.map { set -> set.links[titleId].orEmpty().map { it.link() } }.distinctUntilChanged().flowOn(compute)

  override suspend fun hideFranchise(id: String, hidden: Boolean) {
    val current = hiddenFranchises.value ?: parseHidden(data.appSetting(HIDDEN_FRANCHISES))
    val next = if (hidden) current + id else current - id
    data.setAppSetting(HIDDEN_FRANCHISES, hiddenText(next))
    hiddenFranchises.value = next
  }

  // Customise Home

  override fun homeChoices(): Flow<HomeChoices> {
    indexer.start()
    return combine(catalogue, data.personal, hasFranchises) { current, personal, franchises ->
      val preferences = personal.homeCategories ?: HomeCategoryPreferences()
      val rows = homeRows(current, preferences, franchises)
      val counts = current?.index?.homeCounts.orEmpty()
      // The Tonight line keeps its place, so they can only be shown or hidden.
      val tonight = HomeChoice(
        HomeSection.TONIGHT.id, "Tonight's pick", category = false, shown = preferences.isShown(HomeSection.TONIGHT),
      )
      // The switches under "Recommended for You" move with it, as one group that other rows step over.
      val movable = rows.filter { it.id !in SWITCHES }
      HomeChoices(listOf(tonight), rows.map { row ->
        val pinned = row.id in preferences.pinned
        val index = movable.indexOfFirst { it.id == row.id }
        fun samePart(other: HomeRowSpec?) = index >= 0 && other != null && (other.id in preferences.pinned) == pinned
        HomeChoice(
          row.id, row.title, category = true, shown = HomeLayout.isShown(preferences, row.id), pinned = pinned,
          // Pinned rows stay above the rest, so a move never crosses that line.
          canMoveUp = samePart(movable.getOrNull(index - 1)),
          canMoveDown = samePart(movable.getOrNull(index + 1)),
          pinnable = row.id !in SWITCHES,
          count = HomeCategoryKind.fromId(row.id)?.let { counts[it] },
        )
      })
    }.distinctUntilChanged().flowOn(compute)
  }

  /** True when at least one franchise is listed, hidden or not: Customise Home offers the Franchises row only then. */
  private val hasFranchises: Flow<Boolean> get() = franchiseSet.map { set -> set.listed.isNotEmpty() }.distinctUntilChanged()

  private fun homeRows(current: Catalogue?, preferences: HomeCategoryPreferences, franchises: Boolean): List<HomeRowSpec> {
    val index = current?.index
    val defaults = HomeLayout.defaults(
      index?.homeCounts?.keys.orEmpty(), index?.records?.any { SourceLibraries.IMDB in it.libraries } == true,
    ).filter { franchises || it.id != HomeLayout.FRANCHISES }
    return HomeLayout.arrange(defaults, preferences).flatMap { spec ->
      if (spec.id != HomeLayout.RECOMMENDED) listOf(spec) else listOf(
        spec, HomeRowSpec(BECAUSE_SWITCH, "Because you watched"), HomeRowSpec(GENRES_SWITCH, "Genres for you"),
        HomeRowSpec(SHORT_SWITCH, "Short on Time"),
      )
    }
  }

  override suspend fun setHomeShown(choice: HomeChoice, shown: Boolean) = data.updateHomeCategories { preferences ->
    if (choice.category) HomeLayout.settingShown(preferences, choice.id, shown)
    else HomeSection.fromId(choice.id)?.let { preferences.settingSectionHidden(it, !shown) } ?: preferences
  }

  override suspend fun moveHomeChoice(choice: HomeChoice, offset: Int) {
    if (!choice.category) return
    val franchises = hasFranchises.first()
    data.updateHomeCategories { preferences ->
      val ids = homeRows(catalogue.value, preferences, franchises).map { it.id }.filter { it !in SWITCHES }
      val index = ids.indexOf(choice.id)
      if (index < 0) preferences else HomeLayout.moving(preferences, choice.id, index + offset, ids)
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
    val record = current?.index?.record(title.id) ?: (current?.factory(tracksOf) ?: TitleRecordFactory().also { it.tracksOf = tracksOf }).record(title)
    val summary = TitleSummary(
      title.id, title.displayName, title.year, title.kind, title.posterUrl, metadata?.rating, title.latestDiscovered,
      metadata?.backdropUrl, metadata?.overview.orEmpty(), metadata?.genres.orEmpty(), metadata?.language.orEmpty(),
      metadata?.runtimeMinutes,
    )
    val card = card(summary, record, marks, outline?.seasons?.size, favourites)
    val genres = favouritesFirst(metadata?.genres?.takeIf { it.isNotEmpty() } ?: record.traits.genres, favourites)
    val versions = if (series) emptyList()
    else Releases.offered(title.versions, title.id, marks.personal).map { it.info() }
    val next = outline?.continueWith()?.takeUnless { it.isFinished }
    return TitleDetail(
      card = card,
      genres = genres,
      cast = metadata?.credits.orEmpty().filter { it.role != "Director" }.map { it.name }.take(4),
      userStars = stored.state.rating ?: 0,
      hasNote = stored.state.note != null,
      hasTrailer = metadata?.let(Trailers::key) != null,
      versions = versions,
      moreLikeThis = current?.let { cards(similar(it, record, marks.personal), it, marks) }.orEmpty(),
      otherFiles = outline?.otherFiles.orEmpty().map { it.info().copy(label = it.media.entry.name) },
      nextEpisode = next?.item(card.backdrop, start(next, title.id, marks.personal)),
      note = stored.state.note,
      followed = stored.state.followed,
      qualities = title.versions.map(BestVersionPicker::height).filter { it > 0 }.distinct().sortedDescending().map { "${it}p" },
      savedQuality = stored.state.preferredQuality,
    )
  }

  /** The release an episode row plays: the one in progress, else by saved quality. */
  private fun start(entry: SeriesOutline.Entry, titleId: String, personal: EntertainmentPersonalData) =
    entry.played?.takeIf(Releases::resumable) ?: Releases.choose(entry.versions, titleId, personal)

  private suspend fun similar(current: Catalogue, record: TitleRecord, personal: EntertainmentPersonalData): List<String> {
    val index = current.index
    val own = Discovery.filmKey(record)
    val ids = ranked(current, personal, filterSettings.first().favourites) { discovery ->
      val turnedDown = discovery.turnedDownFilms()
      discovery.moreLikeThis(record, SIMILAR * 2) {
        val film = Discovery.filmKey(it)
        !it.isOnly3D && (film == null || film != own && film !in turnedDown)
      }
    }
    // One release of each film.
    return ids.distinctBy { id -> index.record(id)?.let(Discovery::filmKey) ?: id }.take(SIMILAR)
  }

  override fun insight(titleId: String): Flow<TitleInsight?> =
    combine(combine(data.observeTitle(titleId), catalogue, ::Pair), marks, filterSettings, ::Triple)
      .mapLatest { (found, marks, filters) ->
        val (stored, current) = found
        val title = stored?.title ?: return@mapLatest null
        val metadata = title.metadata
        val record = current?.index?.record(title.id)
        val (match, reason) = if (current == null || record == null) null to null
        else ranked(current, marks.personal, filters.favourites) {
          it.match(record) to it.reason(record).takeUnless { _ -> record.id in it.watched }
        }
        val minutes = metadata?.runtimeMinutes?.takeIf { it > 0 }
        TitleInsight(
          id = title.id,
          match = match,
          reason = reason,
          tagline = metadata?.tagline,
          overview = metadata?.overview.orEmpty(),
          certification = metadata?.certification,
          tmdbRating = metadata?.rating?.takeIf { it > 0 }?.let { String.format(Locale.US, "%.1f", it) },
          year = record?.year ?: metadata?.releaseDate?.take(4)?.toIntOrNull(),
          runtime = minutes?.let(::durationLabel),
          genres = metadata?.genres.orEmpty(),
          directors = metadata?.directors.orEmpty().map { it.name },
          cast = metadata?.cast.orEmpty().map { it.name }.take(8),
          hasTrailer = metadata?.let(Trailers::key) != null,
          thumb = Thumb.of(marks.personal.thumbs?.get(title.id)),
        )
      }.distinctUntilChanged().flowOn(compute)

  override suspend fun setThumb(titleId: String, thumb: Thumb?) = data.setThumb(titleId, thumb)

  override suspend fun thumbPrompt(titleId: String, url: String): ThumbPrompt? = withContext(compute) {
    if (titleId in data.personal.first().thumbs.orEmpty()) return@withContext null
    val title = data.title(titleId)?.title ?: return@withContext null
    val last = title.kind == Kind.MOVIE || SeriesOutline(title, today()).seasons.flatMap { it.entries }
      .lastOrNull { !it.isMissing }?.versions?.any { it.id == url } == true
    if (last) ThumbPrompt(titleId, title.displayName) else null
  }

  /** The YouTube key of a title's trailer, a film or a series; null when it has none. */
  suspend fun trailerKey(titleId: String): String? = data.title(titleId)?.title?.metadata?.let(Trailers::key)

  private fun today() = java.time.Instant.ofEpochMilli(clock()).atZone(zone()).toLocalDate().toString()

  private fun outline(titleId: String): Flow<Pair<SeriesOutline, Art>?> =
    data.observeTitle(titleId).map { stored ->
      stored?.title?.takeIf { it.kind == Kind.SERIES }?.let {
        SeriesOutline(it, today()) to artOf(it.name, it.metadata?.backdropUrl ?: it.posterUrl)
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
    combine(ready, marks, combine(weekendDays, filterSettings, ::Pair), ::Triple).mapLatest { (current, marks, choices) ->
      val (weekend, filters) = choices
      val now = clock()
      // One order per day, so that "Suggest Another" is stable through an evening.
      val day = LocalDate.parse(HomeShelves.evening(now, zone())).toEpochDay()
      val seed = Random(day * 31 + moodId.hashCode()).nextLong()
      val context = MyraViewingContext.of(marks.personal, now, zone(), moodId?.let(MyraMood::fromId), seed, weekend)
        .copy(favourites = filters.favourites)
      // Each title once, in its best release, and nothing that exists only in 3D.
      // World titles have their own page, so they are never suggested.
      // Before the best release is chosen: a film seen or turned down in any release is out.
      val job = currentCoroutineContext().job
      val out = Discovery(current.index.records, marks.personal, now, zone = context.zone).excludedFilms()
      val records = HomeShelves.deduplicate(current.index.records)
      val best = MyraRecommender.recommend(records, marks.personal, context, 1, { job.ensureActive() }) {
        !it.isOnly3D && !it.isWorld && it.id !in excluded && Discovery.filmKey(it) !in out
      }.firstOrNull() ?: return@mapLatest null
      val card = cards(listOf(best.id), current, marks).firstOrNull() ?: return@mapLatest null
      Pick(card, best.reasons.first(), best.record.metadataRuntime ?: best.record.runtimeMinutes)
    }.distinctUntilChanged().flowOn(compute)

  override suspend fun deferPick(titleId: String) = data.notTonight(titleId)

  private fun kindOf(kind: TitleKind) = if (kind == TitleKind.Movie) Kind.MOVIE else Kind.SERIES

  override fun categories(kind: TitleKind): Flow<List<CategoryChip>> = ready.map { current ->
    val wanted = kindOf(kind)
    val unknown = current.index.records.count { it.kind == wanted && it.categories.primary == null }
    current.index.categoryCounts(wanted).map { (category, count) -> CategoryChip(category.id, category.displayName, count) } +
      listOfNotNull(CategoryChip(HomeCategoryKind.LANGUAGE_UNKNOWN, "Language unknown", unknown).takeIf { unknown > 0 })
  }.distinctUntilChanged().flowOn(compute)

  override fun worlds(): Flow<List<WorldLanguage>> = ready.map { current ->
    var present = 0
    for (record in current.index.records) {
      present = present or record.worldMask
      if (present == ALL_WORLDS) break
    }
    WorldLanguage.fromMask(present)
  }.distinctUntilChanged().flowOn(compute)

  override fun facets(kind: TitleKind, world: WorldLanguage?): Flow<Map<Facet, List<String>>> = ready.map { current ->
    val values = Facet.entries.associateWith { HashSet<String>() }
    val wanted = kindOf(kind)
    for (record in current.index.records) {
      // A World page lists films and series together.
      if (world == null) {
        if (record.kind != wanted) continue
      } else if (!WorldLanguage.has(record.worldMask, world)) {
        continue
      }
      val traits = record.traits
      values.getValue(Facet.Library).addAll(record.libraries)
      traits.genres.forEach { values.getValue(Facet.Genre).add(HomeGenre.canonical(it)) }
      traits.language?.let { values.getValue(Facet.Language).add(TitleFacetDerivation.languageLabel(it)) }
      traits.years.firstOrNull()?.let { values.getValue(Facet.Year).add(it) }
      traits.qualities.forEach { values.getValue(Facet.Quality).add(qualityLabel(it)) }
      values.getValue(Facet.Source).addAll(traits.sources)
    }
    values.mapValues { (facet, set) ->
      when (facet) {
        Facet.Library -> SourceLibraries.sorted(set)
        Facet.Year -> set.sortedDescending()
        Facet.Quality -> resolutionOrder.map(::qualityLabel).filter { it in set }
        else -> set.sorted()
      }
    }
  }.distinctUntilChanged().flowOn(compute)

  /** Ids of one browse page, in the chosen order. */
  internal fun matching(
    current: Catalogue, kind: TitleKind, filter: BrowseFilter, marks: Marks,
    discovery: Discovery = newDiscovery(current, marks.personal, favourites),
  ): List<String> = browsePass(current.index, kind, filter, marks, discovery).ids

  private suspend fun savedSort(kind: TitleKind) = BrowseSort.saved(data.appSetting("browse.sort.${kind.name}"))

  override suspend fun browseSort(kind: TitleKind): BrowseSort = savedSort(kind).first

  override suspend fun browseReverse(kind: TitleKind): Boolean = savedSort(kind).second

  override suspend fun saveBrowseSort(kind: TitleKind, sort: BrowseSort, reverse: Boolean) =
    data.setAppSetting("browse.sort.${kind.name}", sort.name + if (reverse) ":reverse" else "")

  /** How often a browse page was ranked; for tests. */
  internal var rankings = 0

  /** The titles of one pass, in order. */
  private inner class Listing(val ids: List<String>, val current: Catalogue, val marks: Marks) : GridTitles {
    fun lists(other: Listing) = ids == other.ids && marks == other.marks

    override fun read(first: Int): Flow<PagingData<TitleCard>> =
      Pager(PagingConfig(pageSize = PAGE, initialLoadSize = first.coerceIn(PAGE * 2, PAGE * 6), enablePlaceholders = false, maxSize = PAGE * 6)) {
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

  /** The page that collects this owns the work: it ends with the page, and with the filter. */
  override fun browsePage(kind: TitleKind, filter: BrowseFilter, shown: GridTitles?): Flow<BrowsePage> = flow {
    var last = shown as? Listing
    emitAll(combine(ready, marks, filterSettings, ::Triple).mapLatest { (current, marks, filters) ->
      rankings++
      val job = currentCoroutineContext().job
      val found = ranked(current, marks.personal, filters.favourites) { browsePass(current.index, kind, filter, marks, it) { job.ensureActive() } }
      val listing = Listing(found.ids, current, marks)
      // A rebuild that changes nothing here must not reset the grid.
      BrowsePage(found.options, last?.takeIf(listing::lists) ?: listing.also { last = it })
    })
  }.flowOn(compute)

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

  override suspend fun isFollowed(titleId: String) = titleId in data.personal.first().followed
  override suspend fun setFollowed(titleId: String, followed: Boolean) = data.setFollowed(titleId, followed)
  override suspend fun episodesSeen(titleId: String) = data.episodesSeen(titleId)
  override suspend fun setNote(titleId: String, text: String) = data.setNote(titleId, text)
  override suspend fun setQuality(titleId: String, quality: String?) = data.setTitleQuality(titleId, quality)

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
      SourceStatus(
        source.id, source.name, source.url, health, healthy = health == "Healthy" || health == "Indexing",
        library = source.library,
      )
    }
  }.distinctUntilChanged()

  override suspend fun setSourceLibrary(id: String, library: String?) = data.setSourceLibrary(id, library)

  override suspend fun homeHiding(): HomeHiding {
    val filters = homeFilters.value ?: HomeFilters(
      hideBelow720p = data.appSetting("home.hideLowQuality") != "false",
      // Classic films stay on Home unless the viewer hides them.
      hideBefore2000 = data.appSetting("home.hideOld") == "true",
      favourites = data.appSetting(FAVOURITES).orEmpty().split('|').filterTo(LinkedHashSet()) { it.isNotEmpty() },
    ).also { homeFilters.value = it }
    return HomeHiding(filters.hideBelow720p, filters.hideBefore2000)
  }

  override suspend fun saveHomeHiding(hiding: HomeHiding) {
    homeHiding()
    homeFilters.update { it!!.copy(hideBelow720p = hiding.below720p, hideBefore2000 = hiding.before2000) }
    data.setAppSetting("home.hideLowQuality", hiding.below720p.toString())
    data.setAppSetting("home.hideOld", hiding.before2000.toString())
  }

  override suspend fun favouriteGenres(): Set<String> {
    homeHiding()
    return favourites
  }

  override suspend fun saveFavouriteGenres(genres: Set<String>) {
    homeHiding()
    data.setAppSetting(FAVOURITES, genres.joinToString("|").ifEmpty { null })
    // Tonight's pick was made for the old choice.
    data.setAppSetting(HERO, null)
    homeFilters.update { it!!.copy(favourites = genres) }
  }

  override fun refreshSource(id: String) = data.refresh(id)
  override suspend fun refreshAll() = data.refreshAll()
  override suspend fun removeSource(id: String) = data.removeSource(id)
  override suspend fun hasToken() = data.hasToken()
  override suspend fun clearToken() = data.clearToken()
  override val tokenRefused get() = data.tokenRefused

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
      subtitleStyle = subtitleStyleState.value,
      languages = languageState.value,
      autoplayNext = choices.autoplayNext,
      autoSkip = choices.autoSkip,
      speed = choices.speed,
    )
  }

  override val subtitleStyle: StateFlow<SubtitleStyle> get() = subtitleStyleState.asStateFlow()
  override val languagePreferences: StateFlow<PreferredLanguages> get() = languageState.asStateFlow()

  override suspend fun loadPlayerSettings() {
    if (playerSettingsLoaded) return
    playerSettingsLoading.withLock {
      if (playerSettingsLoaded) return
      val system = SubtitleStyle.fromSystem(systemCaptions())
      val saved = data.appSetting("player.subtitleStyle")
      val legacySize = data.appSetting("player.subtitleSize")?.toIntOrNull()
      subtitleStyleState.value = when {
        saved != null -> SubtitleStyle.decode(saved, system)
        // Settings of 0.2.x had four sizes and nothing else.
        legacySize != null -> system.copy(size = SubtitleStyle.legacySize(legacySize))
        else -> system
      }
      languageState.value = PreferredLanguages(
        audio = when (val value = data.appSetting("player.audioLanguage")) {
          null -> Languages.ENGLISH
          ORIGINAL -> null
          else -> value
        },
        subtitles = when (val value = data.appSetting("player.subtitleLanguage")) {
          null -> Languages.ENGLISH
          OFF -> null
          else -> value
        },
      )
      playerSettingsLoaded = true
    }
  }

  override suspend fun saveSubtitleStyle(style: SubtitleStyle) {
    loadPlayerSettings()
    subtitleStyleState.value = style
    data.setAppSetting("player.subtitleStyle", style.encode())
  }

  override suspend fun saveLanguagePreferences(languages: PreferredLanguages) {
    loadPlayerSettings()
    languageState.value = languages
    data.setAppSetting("player.audioLanguage", languages.audio ?: ORIGINAL)
    data.setAppSetting("player.subtitleLanguage", languages.subtitles ?: OFF)
  }

  override suspend fun playerChoices(): PlayerChoices {
    loadPlayerSettings()
    val saved = preferences.value ?: PlayerChoices(
      vlc = data.appSetting("player.vlc") == "true",
      autoSwitch = data.appSetting("player.autoSwitch") != "false",
    ).also { preferences.value = it }
    // The size lives in the subtitle style, so a change made in the player shows here too.
    val shared = data.playerState()
    return saved.copy(
      subtitleSize = subtitleStyleState.value.size.ordinal,
      autoplayNext = shared.autoplay, autoSkip = shared.automaticSkipping, speed = shared.speed.coerceIn(.5f, 2f),
    )
  }

  override suspend fun savePlayerChoices(choices: PlayerChoices) {
    loadPlayerSettings()
    preferences.value = choices
    data.setAppSetting("player.vlc", choices.vlc.toString())
    data.setAppSetting("player.autoSwitch", choices.autoSwitch.toString())
    data.updatePlayerState { it.copy(autoplay = choices.autoplayNext, automaticSkipping = choices.autoSkip, speed = choices.speed) }
    val size = SubtitleSizeStep.entries[choices.subtitleSize.coerceIn(0, SubtitleSizeStep.entries.lastIndex)]
    if (size != subtitleStyleState.value.size) saveSubtitleStyle(subtitleStyleState.value.copy(size = size))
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

  /** What of the sources goes into a record: each one's library, and its name and root address. */
  private data class SourceFacts(val libraries: Map<String, String>, val origins: Map<String, String>)

  /** Milliseconds a rebuild stood still, counted once while the reader and the builder both wait. */
  private class PlaybackHold {
    private var waiting = 0
    private var since = 0L
    private var held = 0L

    @Synchronized fun enter(now: Long) {
      if (waiting++ == 0) since = now
    }

    @Synchronized fun leave(now: Long) {
      if (--waiting == 0) held += now - since
    }

    @Synchronized fun total() = held
  }

  private companion object {
    /** Stored for "no preferred audio language: the file's own" and "subtitles off". */
    const val ORIGINAL = "original"
    const val OFF = "off"

    /** Batches read ahead of the record builder. */
    const val PIPELINE = 2
    const val DAY = 24 * 60 * 60_000L
    const val MINUTE = 60_000L
    const val REFRESH_DELAY = 60_000L
    const val REFRESH_CHECK = 60 * 60_000L
    val ALL_WORLDS = (1 shl WorldLanguage.entries.size) - 1
    const val UP_NEXT = 20
    const val UP_NEXT_ROW = "upnext"
    const val FOLLOWED = 100
    const val SIMILAR = Discovery.ROW_LENGTH
    const val TOP_PICKS = "topPicks"
    const val GENRE_PREFIX = "genre:"
    const val SHORT_ROW = "shortOnTime"
    const val BECAUSE_SWITCH = "recommended-because"
    const val GENRES_SWITCH = "recommended-genres"
    const val SHORT_SWITCH = "recommended-short"
    val SWITCHES = setOf(BECAUSE_SWITCH, GENRES_SWITCH, SHORT_SWITCH)
    const val WATCHLIST = 200
    const val PAGE = 24
    const val SEARCH_RESULTS = 30
    const val SEARCH_DEBOUNCE = 150L
    const val MAXIMUM_GAP = 60_000L
    const val ENRICH_BATCH = 25
    /** While lookups keep finding titles, every this many cycles one backfill step runs too. */
    const val BACKFILL_SHARE = 4
    /** TMDB requests per step of the franchise backfill (0.3 s apart at the least). */
    const val FRANCHISE_BATCH = 20
    const val HEAD_BATCH = 12
    const val HEAD_RETRY = 5_000L
    const val ENRICH_PAUSE = 10_000L
    const val WANTED = 500
    /** Between two steps of the bulk pass: long enough for a waiting rebuild to start. */
    const val BULK_PAUSE = 2_000L
    const val HERO = "home.hero"
    const val FAVOURITES = "taste.genres"
    const val CONTINUE_EYEBROW = "Continue watching"
    const val PICK_EYEBROW = "Tonight's pick"
    const val ROLLOVER_CHECK = 60_000L
    const val ENRICH_REST = 10 * 60_000L
    const val SETUP_RETRY = 5_000L
    const val EPISODE_MINUTES = 45
    val EXPORT_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmmss", Locale.US)
  }
}

/**
 * Whether a cycle of the idle loop gives the franchise backfill its turn. It does when the lookups found
 * nothing, and otherwise on every [share]th cycle, as long as no title that Home wants still waits.
 */
internal fun backfillTurn(found: Int, cycle: Int, wantedPending: Boolean, share: Int = 4): Boolean =
  found == 0 || (cycle % share == 0 && !wantedPending)

/** The catalogue inside the app; an unreadable one means no franchises, never a crash. */
private val bundledFranchises: FranchiseCatalogue by lazy { runCatching { FranchiseCatalogue.bundled() }.getOrDefault(FranchiseCatalogue.EMPTY) }
