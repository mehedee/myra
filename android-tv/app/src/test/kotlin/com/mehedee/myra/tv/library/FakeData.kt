package com.mehedee.myra.tv.library

import com.mehedee.myra.tv.core.*
import com.mehedee.myra.tv.core.HomeCategoryPreferences
import com.mehedee.myra.tv.core.franchise.FranchiseCatalogue
import com.mehedee.myra.tv.core.franchise.FranchiseSet
import com.mehedee.myra.tv.data.ContinueWatching
import com.mehedee.myra.tv.data.MatchCandidate
import com.mehedee.myra.tv.data.Source
import com.mehedee.myra.tv.data.TitleDetail
import com.mehedee.myra.tv.data.TitleState
import com.mehedee.myra.tv.data.TitleSummary
import com.mehedee.myra.tv.data.index.IndexProgress
import com.mehedee.myra.tv.data.setup.SetupState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

private const val ROOT = "http://nas.invalid/media/"

internal fun version(path: String, season: Int? = null, episode: Int? = null, seconds: Double = 0.0, duration: Double = 0.0) =
  Version(
    MediaFile("s1", "Living room", ROOT, DirectoryEntry(path.substringAfterLast('/'), ROOT + path, EntryKind.FILE, 2_400_000_000, null), path),
    progressSeconds = seconds, duration = duration, season = season, episode = episode,
    lastPlayed = if (duration > 0) 1_000 else null,
  )

internal fun movie(name: String, year: String = "2020") =
  Title("movie|${name.lowercase()}|$year", name, year, Kind.MOVIE, listOf(version("$name.$year.1080p.mkv")))

/** An in-memory stand-in for the repository. */
internal class FakeData(titles: List<Title> = emptyList()) : LibraryData {
  val library = MutableStateFlow(titles.associateBy { it.id })
  val watching = MutableStateFlow(emptyList<ContinueWatching>())
  val data = MutableStateFlow(EntertainmentPersonalData())
  val saved = ArrayList<Triple<String, Double, Double>>()
  val settings = HashMap<String, String>()
  /** Remembered audio and subtitle picks: title id, then false for audio and true for subtitles. */
  val trackChoices = HashMap<String, MutableMap<Boolean, com.mehedee.myra.tv.data.SavedTrackChoice>>()
  /** Titles that TMDB answered without a match. */
  var unmatched = emptySet<String>()
  var plays = emptyList<PlaybackFact>()
  var unmatchedReads = 0
  override suspend fun unmatchedTitles() = unmatched.also { unmatchedReads++ }
  override suspend fun playbackHistory() = plays
  /** What a clear returns, and the clears that were asked for. */
  var cleared = emptySet<String>()
  val clears = ArrayList<String?>()
  var clearedAt = 0L
  override suspend fun clearContinueWatching(titleId: String?): Set<String> {
    clears.add(titleId)
    return cleared
  }
  override suspend fun continueClearedAt(titleId: String) = clearedAt
  var builds = 0
  var stopped = 0
  /** The database generation the data reports; -1 is unknown, which always rebuilds. */
  var generation = -1L
  /** While set, a build waits here before it reads any title. */
  var hold: kotlinx.coroutines.CompletableDeferred<Unit>? = null
  /** While set, [title] waits here, so a test can place a rebuild inside a patch. */
  var titleGate: kotlinx.coroutines.CompletableDeferred<Unit>? = null
  /** Titles per batch handed to a build. */
  var batchSize = 200
  /** Runs before each batch of a build is handed out, with its position. */
  var beforeBatch: (Int) -> Unit = {}

  override val progress = MutableStateFlow(IndexProgress())
  override val sources = MutableStateFlow(emptyList<Source>())
  override val personal = data
  override fun catalogueChanges() = library.map { }
  override fun continueWatching(limit: Int) = watching
  override fun watchlist(limit: Int) = combine(data, library) { d, l -> d.watchlist.mapNotNull { l[it]?.let(::summary) } }
  override fun observeTitle(titleId: String) = combine(library, data) { _, _ -> titleNow(titleId) }
  override suspend fun title(titleId: String): TitleDetail? {
    titleGate?.await()
    return titleNow(titleId)
  }
  override suspend fun lastPlayedByTitle() =
    library.value.mapNotNull { (id, title) -> title.versions.mapNotNull { it.lastPlayed }.maxOrNull()?.let { id to it } }.toMap()
  private fun titleNow(titleId: String) =
    library.value[titleId]?.let { TitleDetail(it, TitleState(false, false, false, null, null, false, false, null), null) }
  override suspend fun summaries(ids: List<String>) = ids.mapNotNull { library.value[it] }.associate { it.id to summary(it) }
  override suspend fun titleCount() = library.value.size
  override suspend fun catalogueGeneration() = generation
  override suspend fun forEachTitleBatch(block: suspend (List<Title>) -> Unit) {
    builds++
    hold?.await()
    library.value.values.sortedBy { it.name }.chunked(batchSize).forEachIndexed { at, batch ->
      beforeBatch(at)
      block(batch)
    }
  }

  private fun summary(title: Title) = TitleSummary(title.id, title.displayName, title.year, title.kind, null, null, 0)

  override suspend fun editPersonal(edit: (EntertainmentPersonalData) -> EntertainmentPersonalData) {
    data.value = edit(data.value)
  }
  override suspend fun toggleWatchlist(titleId: String) {
    val list = data.value.watchlist
    data.value = data.value.copy(watchlist = if (titleId in list) list - titleId else list + titleId)
  }
  override suspend fun setWatched(titleId: String, watched: Boolean) {
    val list = data.value.watched
    data.value = data.value.copy(watched = if (watched) list + titleId else list - titleId)
  }
  override suspend fun setRating(titleId: String, stars: Int?) {}
  override suspend fun notTonight(titleId: String) {}
  override suspend fun updateHomeCategories(edit: (HomeCategoryPreferences) -> HomeCategoryPreferences) {
    data.value = data.value.copy(homeCategories = edit(data.value.homeCategories ?: HomeCategoryPreferences()))
  }
  override suspend fun saveProgress(fileUrl: String, seconds: Double, duration: Double) {
    saved.add(Triple(fileUrl, seconds, duration))
  }
  val ended = ArrayList<String>()
  /** Runs between the answer of [recordPlayback] and what the caller does with it. */
  var afterRecord: () -> Unit = {}
  override suspend fun recordPlayback(
    titleId: String, fileUrl: String, session: Long, ended: Boolean, next: (Pair<Double, Double>?) -> Pair<Double, Double>?,
  ): Boolean {
    if (session in 1..clearedAt) return false
    val (seconds, duration) = next(playbackPosition(fileUrl)) ?: return false
    saveProgress(fileUrl, seconds, duration)
    if (ended) playbackEnded(fileUrl)
    afterRecord()
    return true
  }
  var markers = emptyMap<String, SkipMarkers>()
  override suspend fun playbackEnded(fileUrl: String) {
    ended.add(fileUrl)
  }
  override suspend fun playbackPosition(fileUrl: String) = saved.lastOrNull { it.first == fileUrl }?.let { it.second to it.third }
  override suspend fun skipMarkers() = markers.ifEmpty { player.markers }
  var player = com.mehedee.myra.tv.core.PlayerPersonalState()
  override suspend fun playerState() = player
  override suspend fun updatePlayerState(edit: (com.mehedee.myra.tv.core.PlayerPersonalState) -> com.mehedee.myra.tv.core.PlayerPersonalState) {
    player = edit(player)
  }
  override suspend fun correctMatch(titleId: String, name: String, year: String?, kind: Kind, providerId: Int?): String? {
    require(name.isNotBlank()) { "Enter a title." }
    if (titleId !in library.value) return null
    return "${kind.id}|${name.lowercase()}|${year.orEmpty()}"
  }
  override suspend fun searchMatches(name: String, year: String?, kind: Kind) =
    listOf(MatchCandidate(1, name, year, kind, null))
  var token = false
  val lookups = MutableStateFlow(false)
  override val enriching get() = lookups
  var playing = false
  override val isPlaying get() = playing
  override suspend fun awaitIdle() {
    while (playing) kotlinx.coroutines.delay(1_000)
  }
  override suspend fun hasToken() = token
  override suspend fun clearToken() {}
  override suspend fun loadMetadata(titleId: String) {}
  val enrichCalls = ArrayList<Pair<Int, List<String>>>()
  /** What each lookup batch reports, and what happens inside one (a test may start a TMDB pause there). */
  var enrichFound = 0
  var onEnrich: () -> Unit = {}
  /** Whether a title that Home wants still waits for its details. */
  var wantedPending = false
  /** The TMDB pause (HTTP 429) the data reports, in milliseconds. */
  var pausedFor = 0L
  override suspend fun enrichPending(limit: Int, priority: List<String>): Int {
    enrichCalls.add(limit to priority)
    tmdbWork.add("lookup")
    onEnrich()
    return enrichFound
  }
  /** What each step of the bulk pass reports, in turn; nothing is left after the last. */
  val bulkSteps = ArrayDeque<com.mehedee.myra.tv.data.tmdb.BulkStep>()
  /** "bulk" and "lookup" in the order they ran. */
  val tmdbWork = ArrayList<String>()
  override suspend fun bulkMatch(): com.mehedee.myra.tv.data.tmdb.BulkStep {
    tmdbWork.add("bulk")
    return bulkSteps.removeFirstOrNull() ?: com.mehedee.myra.tv.data.tmdb.BulkStep.NONE
  }
  override suspend fun anyNeedingMetadata(ids: List<String>) = wantedPending
  override fun tmdbPausedForMillis() = pausedFor
  /** The franchises the data derived; tests set them. */
  val franchiseSet = MutableStateFlow(FranchiseSet.EMPTY)
  val backfills = ArrayList<Int>()
  /** What each backfill step reports: the requests that stored something. */
  var backfillResult = 0
  override fun franchises(catalogue: FranchiseCatalogue) = franchiseSet
  override suspend fun backfillFranchises(catalogue: FranchiseCatalogue, limit: Int): Int {
    backfills.add(limit)
    return backfillResult
  }
  val refreshed = ArrayList<String>()
  override fun refresh(sourceId: String) {
    refreshed.add(sourceId)
  }
  override suspend fun refreshAll() {}
  override suspend fun removeSource(id: String) {}
  override suspend fun exportArchive() = "{}".toByteArray()
  override suspend fun trackChoices(titleId: String) = trackChoices[titleId]?.values?.toList().orEmpty()
  override suspend fun saveTrackChoice(titleId: String, choice: com.mehedee.myra.tv.data.SavedTrackChoice) {
    trackChoices.getOrPut(titleId) { HashMap() }[choice.subtitle] = choice
  }
  override suspend fun appSetting(name: String) = settings[name]
  override suspend fun setAppSetting(name: String, value: String?) {
    if (value == null) settings.remove(name) else settings[name] = value
  }
  override fun setupHost() = object : SetupHost {
    override val state = MutableStateFlow<SetupState?>(null)
    override fun start() {
      state.value = SetupState("http://192.168.1.9:4000/", "123456")
    }
    override fun stop() {
      stopped++
    }
  }
}
