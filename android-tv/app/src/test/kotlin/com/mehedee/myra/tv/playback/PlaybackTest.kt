@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.mehedee.myra.tv.playback

import com.mehedee.myra.tv.core.MarkerKeys
import com.mehedee.myra.tv.player.MarkerEdit
import com.mehedee.myra.tv.player.vlc.VlcResults
import com.mehedee.myra.tv.ui.shell.Completion
import androidx.lifecycle.SavedStateHandle
import com.mehedee.myra.tv.data.index.PlaybackGate
import com.mehedee.myra.tv.core.EntertainmentPersonalData
import com.mehedee.myra.tv.core.EntertainmentPreferences
import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.core.Metadata
import com.mehedee.myra.tv.core.SkipMarkers
import com.mehedee.myra.tv.core.SkipRange
import com.mehedee.myra.tv.core.Title
import com.mehedee.myra.tv.core.Version
import com.mehedee.myra.tv.data.TitleDetail
import com.mehedee.myra.tv.library.FakeData
import com.mehedee.myra.tv.library.LibraryData
import com.mehedee.myra.tv.library.version
import com.mehedee.myra.tv.player.PlaybackResult
import com.mehedee.myra.tv.player.PlayerEngine
import com.mehedee.myra.tv.player.PlayerPreferences
import com.mehedee.myra.tv.player.subtitles.SubtitleColor
import com.mehedee.myra.tv.player.subtitles.SubtitleEdge
import com.mehedee.myra.tv.player.subtitles.SubtitleSizeStep
import com.mehedee.myra.tv.player.subtitles.SubtitleStyle
import com.mehedee.myra.tv.player.tracks.RememberedChoices
import com.mehedee.myra.tv.player.tracks.RememberedTrack
import com.mehedee.myra.tv.player.tracks.TrackKind
import com.mehedee.myra.tv.player.viewing.SleepOption
import com.mehedee.myra.tv.player.viewing.SleepTimerState
import com.mehedee.myra.tv.player.watchnext.WatchNextEntry
import com.mehedee.myra.tv.player.vlc.VlcSnapshot
import com.mehedee.myra.tv.player.watchnext.WatchNextType
import com.mehedee.myra.tv.ui.model.TitleKind
import com.mehedee.myra.tv.ui.shell.TitleLink
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val TODAY = "2026-01-01"

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class PlaybackTest {
  private val uhd = version("Dune.2021.2160p.HDR.mkv")
  private val hd = version("Dune.2021.1080p.mkv")
  private val sd = version("Dune.2021.480p.mkv")
  private fun dune(vararg versions: Version) = Title("movie|dune|2021", "Dune", "2021", Kind.MOVIE, versions.toList())

  private fun personal(title: String? = null, preferred: String? = null) = EntertainmentPersonalData(
    titleQualities = title?.let { mapOf("movie|dune|2021" to it) },
    preferences = EntertainmentPreferences(preferredQuality = preferred),
  )

  private fun episode(season: Int, number: Int, seconds: Double = 0.0, duration: Double = 0.0) =
    version("Show/S0${season}E0$number.mkv", season, number, seconds, duration)

  private fun show(vararg versions: Version) = Title(
    "series|show|", "Show", null, Kind.SERIES, versions.toList(),
    Metadata(providerId = 1, title = "Show", overview = "", posterUrl = "https://image.tmdb.org/t/p/w342/p.jpg"),
  )

  private fun plan(title: Title, id: String? = null, data: EntertainmentPersonalData = EntertainmentPersonalData()) =
    PlaybackPlanner(title, data, today = TODAY).plan(id)

  @Test fun versionFollowsTitleQualityThenPreferredThenBest() {
    val film = dune(sd, uhd, hd)
    assertEquals(uhd.id, plan(film)!!.url)
    assertEquals(hd.id, plan(film, data = personal(title = "1080p", preferred = "480p"))!!.url)
    assertEquals(sd.id, plan(film, data = personal(preferred = "480p"))!!.url)
    // Nothing at 720p: the best below it.
    assertEquals(sd.id, plan(film, data = personal(preferred = "720p"))!!.url)
    assertEquals(uhd.id, plan(film, data = personal(preferred = "highest"))!!.url)
    assertEquals(sd.id, plan(film, sd.id, personal(title = "2160p"))!!.url)
    assertNull(plan(film, "http://nas.invalid/other.mkv"))
    val request = plan(film, data = personal(title = "1080p"))!!
    assertEquals(listOf(hd.id, uhd.id, sd.id), request.versions.map { it.url })
    assertEquals("2160p · HDR · 2.4 GB", request.versions[1].label)
  }

  @Test fun resumesPartWayAndRestartsWhenFinished() {
    val started = version("Dune.2021.1080p.mkv", seconds = 600.0, duration = 6_000.0)
    val request = plan(dune(uhd, started))!!
    assertEquals(started.id, request.url)
    assertEquals(600_000L, request.startPositionMs)
    assertEquals(6_000_000L, request.durationHintMs)
    val finished = version("Dune.2021.1080p.mkv", seconds = 5_995.0, duration = 6_000.0)
    assertEquals(0L, plan(dune(finished))!!.startPositionMs)
  }

  @Test fun markersBecomeIntroAndCredits() {
    val marks = mapOf(hd.id to SkipMarkers(SkipRange(10.0, 70.0), SkipRange(5_400.0, 5_500.0)))
    val request = PlaybackPlanner(dune(hd), EntertainmentPersonalData(), marks, TODAY).plan()!!
    assertEquals(10_000L..70_000L, request.introRange)
    assertEquals(5_400_000L, request.creditsStartMs)
  }

  @Test fun markersOfTheMacAreFoundByNameAndBySeries() {
    // The Mac files them by what the file name says, or for a whole series.
    val times = SkipMarkers(SkipRange(10.0, 70.0))
    val other = SkipMarkers(SkipRange(1.0, 5.0))
    fun intro(title: Title, marks: Map<String, SkipMarkers>) =
      PlaybackPlanner(title, EntertainmentPersonalData(), marks, TODAY).plan()!!.introRange
    assertEquals(10_000L..70_000L, intro(dune(hd), mapOf("dune|2021|||" to times)))
    val named = Title("series|show|", "Show", null, Kind.SERIES, listOf(version("Show/Show.S01E02.mkv", 1, 2)))
    assertEquals(10_000L..70_000L, intro(named, mapOf("series|show||||" to times)))
    // Those of the episode win.
    val both = mapOf("series|show||||" to times, MarkerKeys.file("Show.S01E02.mkv") to other)
    assertEquals(1_000L..5_000L, intro(named, both))
  }

  @Test fun markersSetInThePlayerAreSavedUnderTheMacsKeys() = runTest {
    val first = version("Show/Show.S01E01.mkv", 1, 1)
    val second = version("Show/Show.S01E02.mkv", 1, 2)
    val data = FakeData(listOf(Title("series|show|", "Show", null, Kind.SERIES, listOf(first, second))))
    val controller = controller(data)
    fun edit(url: String, intro: LongRange?, credits: Long?, whole: Boolean) {
      controller.saveMarkers("series|show|", MarkerEdit(url, intro, credits, 3_000_000, whole))
      testScheduler.runCurrent()
    }
    val file = MarkerKeys.file("Show.S01E01.mkv")
    val series = MarkerKeys.series("Show.S01E01.mkv")
    edit(first.id, 5_000L..65_000L, null, whole = false)
    assertEquals(mapOf(file to SkipMarkers(SkipRange(5.0, 65.0))), data.player.markers)
    // The whole series replaces the times of the one episode, and the next episode finds them.
    edit(first.id, 5_000L..65_000L, 2_900_000, whole = true)
    assertEquals(setOf(series), data.player.markers.keys)
    assertEquals(SkipRange(2_900.0, 3_000.0), data.player.markers.getValue(series).outro)
    controller.play("series|show|", second.id)
    testScheduler.runCurrent()
    assertEquals(5_000L..65_000L, controller.session!!.request.introRange)
    // Cleared for one episode, the series times do not come back for it.
    edit(first.id, null, null, whole = false)
    assertEquals(SkipMarkers(), MarkerKeys.find(data.player.markers, "Show.S01E01.mkv", first.id))
    assertEquals(5.0, MarkerKeys.find(data.player.markers, "Show.S01E02.mkv", second.id)!!.intro!!.start, 0.0)
    edit(first.id, null, null, whole = true)
    assertTrue(data.player.markers.isEmpty())
  }

  private fun chapterMarks(outro: SkipRange?, duration: Double = 6_000.0): List<Long> {
    val film = version("Dune.2021.1080p.mkv", duration = duration)
    val marks = outro?.let { mapOf(film.id to SkipMarkers(null, it)) } ?: emptyMap()
    return PlaybackPlanner(dune(film), EntertainmentPersonalData(), marks, TODAY).plan()!!.chapterMarks
  }

  @Test fun anOutroThatEndsBeforeTheFilmMarksTheSceneAfterTheCredits() {
    // The credits run 5400-5500 s of a 6000 s film, and a scene follows.
    assertEquals(listOf(5_500_000L), chapterMarks(SkipRange(5_400.0, 5_500.0)))
  }

  @Test fun anOutroThatRunsToTheEndOrIsEmptyMarksNoScene() {
    assertEquals(emptyList<Long>(), chapterMarks(SkipRange(5_400.0, 6_000.0)))
    assertEquals(emptyList<Long>(), chapterMarks(SkipRange(5_400.0, 5_400.0)))
    assertEquals(emptyList<Long>(), chapterMarks(null))
  }

  @Test fun seriesPlaysTheNextEpisodeAndQueuesUpToAGap() {
    val title = show(episode(1, 1, 3_000.0, 3_000.0), episode(1, 2), episode(1, 3), episode(1, 5), episode(2, 1))
    val request = plan(title)!!
    assertEquals("S1 · E2", request.subtitle)
    assertEquals("Show · S1 · E3", request.nextUp!!.title)
    // Episode 4 is missing, so nothing follows episode 3, and a season end stops too.
    assertNull(request.nextUp!!.request.nextUp)
    assertNull(plan(title, episode(1, 5).id)!!.nextUp)
  }

  @Test fun watchNextForAFilm() {
    fun action(position: Long, completed: Boolean) = watchNextAction(
      dune(hd), PlaybackResult(hd.id, position, 6_000_000, completed), EntertainmentPersonalData(), TODAY, 7,
    )
    assertNull(action(2_000, false))
    val entry = (action(600_000, false) as WatchNextAction.Publish).entry
    assertEquals("movie|dune|2021", entry.contentId)
    assertEquals(WatchNextType.CONTINUE, entry.type)
    assertEquals(600_000L, entry.lastPositionMs)
    assertNull(entry.posterUri)
    assertEquals(DeepLink(true, "movie|dune|2021", hd.id), DeepLinks.parse(entry.intentUri.toString()))
    assertEquals(WatchNextAction.Remove("movie|dune|2021"), action(6_000_000, true))
  }

  @Test fun watchNextMovesToTheNextEpisodeAcrossSeasons() {
    val last = episode(1, 2)
    val title = show(episode(1, 1), last, episode(2, 1))
    fun action(url: String) = watchNextAction(
      title, PlaybackResult(url, 3_000_000, 3_000_000, true), EntertainmentPersonalData(), TODAY, 7,
    )
    val entry = (action(last.id) as WatchNextAction.Publish).entry
    assertEquals(WatchNextType.NEXT, entry.type)
    assertEquals(2 to 1, entry.seasonNumber to entry.episodeNumber)
    assertEquals("series|show|", entry.contentId)
    assertEquals("https://image.tmdb.org/t/p/w342/p.jpg", entry.posterUri.toString())
    assertEquals(WatchNextAction.Remove("series|show|"), action(episode(2, 1).id))
  }

  private class Rows : WatchNextSink {
    val published = ArrayList<WatchNextEntry>()
    val removed = ArrayList<String>()
    override suspend fun publish(entry: WatchNextEntry) { published.add(entry) }
    override suspend fun remove(contentId: String) { removed.add(contentId) }
  }

  @Test fun resultsAreSavedInOrderAndCompletionMarksTheFile() = runTest {
    val data = FakeData(listOf(dune(hd)))
    val rows = Rows()
    val recorder = PlaybackRecorder(data, rows, backgroundScope, { 1 }, { TODAY })
    recorder.record("movie|dune|2021", PlaybackResult(hd.id, 100_000, 6_000_000, false))
    recorder.record("movie|dune|2021", PlaybackResult(hd.id, 200_000, 0, false))
    recorder.record("movie|dune|2021", PlaybackResult(hd.id, 0, 0, false))
    recorder.flush()
    // The latest wins, and an unknown length keeps the known one.
    assertEquals(listOf(100.0, 200.0), data.saved.map { it.second })
    assertEquals(6_000.0, data.saved.last().third, 0.0)
    assertTrue(data.ended.isEmpty())
    recorder.record("movie|dune|2021", PlaybackResult(hd.id, 5_999_000, 6_000_000, true))
    recorder.flush()
    assertEquals(listOf(hd.id), data.ended)
    assertEquals(listOf("movie|dune|2021"), rows.removed)
  }

  private fun TestScope.controller(
    data: FakeData?,
    state: SavedStateHandle = SavedStateHandle(),
    messages: MutableList<String> = ArrayList(),
    rows: Rows = Rows(),
    store: PendingVlcStore = MemoryVlcStore(),
    data2: LibraryData? = null,
    gate: PlaybackGate = PlaybackGate(),
    watch: VlcWatch = VlcWatch.None,
  ) = PlaybackController(
    data2 ?: data, (data2 ?: data)?.let { PlaybackRecorder(it, rows, backgroundScope) }, rows, { PlayerPreferences() },
    kotlinx.coroutines.CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
    state, { messages.add(it) }, { TODAY }, store, { 1_000 }, gate, vlcWatch = watch, elapsed = { 20_000 },
  )

  @Test fun linksPlayOrOpenAndIgnoreUnknownFiles() = runTest {
    val data = FakeData(listOf(dune(uhd, hd), show(episode(1, 1))))
    val messages = ArrayList<String>()
    val rows = Rows()
    val controller = controller(data, messages = messages, rows = rows)
    controller.open(DeepLink(true, "movie|dune|2021", "http://evil.invalid/x.mkv"))
    testScheduler.runCurrent()
    assertEquals(uhd.id, controller.session!!.request.url)
    controller.open(DeepLink(false, "series|show|"))
    testScheduler.runCurrent()
    assertNull(controller.session)
    assertEquals(TitleLink("series|show|", TitleKind.Series), controller.titleRequest)
    controller.open(DeepLink(true, "movie|gone|2000"))
    testScheduler.runCurrent()
    assertEquals(listOf("This title is no longer in the library."), messages)
    assertEquals(listOf("movie|gone|2000"), rows.removed)
  }

  @Test fun sessionSurvivesAndSwitchesVersion() = runTest {
    val data = FakeData(listOf(dune(uhd, hd)))
    val state = SavedStateHandle()
    val controller = controller(data, state)
    controller.play("movie|dune|2021", null, vlc = true)
    testScheduler.runCurrent()
    val first = controller.session!!
    assertEquals(PlayerEngine.VLC, first.preferences.defaultEngine)
    // A new controller over the same saved state, as after Android stopped the process.
    val restored = controller(data, state)
    testScheduler.runCurrent()
    assertEquals(first.id, restored.session!!.id)
    assertEquals(first.request.url, restored.session!!.request.url)

    restored.switchVersion(restored.session!!.request.versions[1], 90_000)
    testScheduler.runCurrent()
    val switched = restored.session!!
    assertEquals(hd.id, switched.request.url)
    assertEquals(90_000L, switched.request.startPositionMs)
    assertEquals(PlayerEngine.MYRA, switched.preferences.defaultEngine)
    restored.close(switched.id)
    assertNull(controller(data, state).session)
  }

  @Test fun picksMadeInOneEpisodeApplyToTheNextEpisodeOfTheSeries() = runTest {
    val data = FakeData(listOf(show(episode(1, 1), episode(1, 2), episode(1, 3))))
    val first = controller(data)
    first.play("series|show|", episode(1, 1).id)
    testScheduler.runCurrent()
    assertEquals(RememberedChoices(), first.session!!.viewing.trackChoices.current)
    val choices = first.session!!.viewing.trackChoices
    choices.remember(RememberedTrack(TrackKind.AUDIO, language = "hi", codec = "Dolby Digital", channels = 6))
    choices.remember(RememberedTrack.subtitlesOff())
    testScheduler.runCurrent()
    // Saved under the series, so a later start of any of its episodes finds them.
    assertEquals(setOf(false, true), data.trackChoices.getValue("series|show|").keys)
    first.close(first.session!!.id)
    val later = controller(data)
    later.play("series|show|", episode(1, 3).id)
    testScheduler.runCurrent()
    val recalled = later.session!!.viewing.trackChoices.current
    assertEquals("hi", recalled.audio!!.language)
    assertEquals(6, recalled.audio!!.channels)
    assertTrue(recalled.subtitle!!.off)
    assertEquals(setOf("series|show|"), data.trackChoices.keys)
  }

  @Test fun aFilmKeepsItsOwnPicks() = runTest {
    val data = FakeData(listOf(dune(hd), show(episode(1, 1))))
    val controller = controller(data)
    controller.play("movie|dune|2021", null)
    testScheduler.runCurrent()
    controller.session!!.viewing.trackChoices.remember(RememberedTrack(TrackKind.SUBTITLE, language = "en"))
    testScheduler.runCurrent()
    assertEquals(setOf("movie|dune|2021"), data.trackChoices.keys)
    controller.close(controller.session!!.id)
    controller.play("series|show|", null)
    testScheduler.runCurrent()
    assertEquals(RememberedChoices(), controller.session!!.viewing.trackChoices.current)
  }

  @Test fun switchingVersionKeepsTheSleepTimerAndTheRememberedPicks() = runTest {
    val data = FakeData(listOf(dune(uhd, hd)))
    val controller = controller(data)
    controller.play("movie|dune|2021", null)
    testScheduler.runCurrent()
    val first = controller.session!!
    first.viewing.sleepTimer.start(SleepOption.MINUTES_30, uhd.id)
    first.viewing.trackChoices.remember(RememberedTrack(TrackKind.AUDIO, language = "en"))
    controller.switchVersion(first.request.versions[1], 60_000)
    testScheduler.runCurrent()
    val switched = controller.session!!
    assertEquals(hd.id, switched.request.url)
    assertTrue(switched.viewing === first.viewing)
    assertTrue(switched.viewing.sleepTimer.state.value is SleepTimerState.Running)
    // Playing the title again after closing starts a new session with only what was saved.
    controller.close(switched.id)
    controller.play("movie|dune|2021", null)
    testScheduler.runCurrent()
    assertTrue(controller.session!!.viewing !== first.viewing)
    assertEquals("en", controller.session!!.viewing.trackChoices.current.audio!!.language)
    assertEquals(SleepTimerState.Off, controller.session!!.viewing.sleepTimer.state.value)
  }

  @Test fun requestsCarryTheOriginalLanguageAndTheSubtitleLanguageForVlc() {
    val hindi = Title(
      "movie|dune|2021", "Dune", "2021", Kind.MOVIE, listOf(hd),
      Metadata(providerId = 1, title = "Dune", overview = "", language = "hi"),
    )
    val request = PlaybackPlanner(hindi, EntertainmentPersonalData(), today = TODAY, subtitleLanguage = "en").plan()!!
    assertEquals("hi", request.originalLanguage)
    assertEquals("en", request.preferredSubtitleLanguage)
    val plain = plan(dune(hd))!!
    assertNull(plain.originalLanguage)
    assertNull(plain.preferredSubtitleLanguage)
  }

  @Test fun theSessionStartsWithTheSavedSubtitleStyleAndSavesChangesFromThePlayer() = runTest {
    val data = FakeData(listOf(dune(hd)))
    val style = SubtitleStyle(SubtitleSizeStep.LARGE, SubtitleColor.YELLOW)
    val saved = ArrayList<SubtitleStyle>()
    val controller = PlaybackController(
      data, null, null, { PlayerPreferences(subtitleStyle = style) },
      kotlinx.coroutines.CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
      SavedStateHandle(), {}, { TODAY }, MemoryVlcStore(), { 1_000 }, PlaybackGate(),
      saveSubtitleStyle = { saved += it },
    )
    controller.play("movie|dune|2021", null)
    testScheduler.runCurrent()
    val viewing = controller.session!!.viewing
    assertEquals(style, viewing.subtitleStyle.value)
    viewing.updateSubtitleStyle(style.copy(edge = SubtitleEdge.DROP_SHADOW))
    testScheduler.runCurrent()
    assertEquals(listOf(style.copy(edge = SubtitleEdge.DROP_SHADOW)), saved)
    assertEquals(SubtitleEdge.DROP_SHADOW, viewing.subtitleStyle.value.edge)
  }

  @Test fun backgroundWorkWaitsWhileVlcPlays() = runTest {
    val gate = PlaybackGate { 1_000 }
    val controller = controller(FakeData(listOf(dune(hd))), gate = gate)
    controller.play("movie|dune|2021", null, vlc = true)
    testScheduler.runCurrent()
    val session = controller.session!!
    assertFalse(gate.isPlaying)
    controller.launchVlc(session, session.request) { false }
    assertFalse(gate.isPlaying)
    controller.launchVlc(session, session.request) { true }
    assertTrue(gate.isPlaying)
    controller.finishVlc()
    assertFalse(gate.isPlaying)
  }

  @Test fun demoTitlesDoNotPlay() = runTest {
    val messages = ArrayList<String>()
    val controller = controller(null, messages = messages)
    controller.play("x", null)
    assertEquals(listOf("Sample titles cannot be played."), messages)
    assertNull(controller.session)
  }

  @Test fun linksAreParsedStrictly() {
    val id = "folder|http://nas.invalid/a b/|x+y&z"
    val file = "http://nas.invalid/a%20b/x+y.mkv"
    assertEquals(DeepLink(true, id, file), DeepLinks.parse(DeepLinks.play(id, file)))
    assertEquals(DeepLink(false, "movie|dune|2021"), DeepLinks.parse("myra://title?title=movie%7Cdune%7C2021&file=x"))
    listOf(
      null, "http://play?title=a", "myra://settings?title=a", "myra://play", "myra://play?title=",
      "myra://play?title=%zz", "myra://play?title=${"a".repeat(9_000)}",
    ).forEach { assertNull(it.toString(), DeepLinks.parse(it)) }
  }

  @Test fun anOlderSessionNeverOverwritesANewerSave() = runTest {
    val data = FakeData(listOf(dune(hd)))
    val recorder = PlaybackRecorder(data, Rows(), backgroundScope, { 1 }, { TODAY })
    recorder.record("movie|dune|2021", PlaybackResult(hd.id, 300_000, 6_000_000, false), session = 2)
    recorder.record("movie|dune|2021", PlaybackResult(hd.id, 100_000, 6_000_000, false), session = 1)
    recorder.record("movie|dune|2021", PlaybackResult(hd.id, 310_000, 6_000_000, false), session = 2)
    recorder.flush()
    assertEquals(listOf(300.0, 310.0), data.saved.map { it.second })
  }

  @Test fun aRunFromBeforeAClearIsNotSavedAndALaterOneIs() = runTest {
    val data = FakeData(listOf(dune(hd))).apply { clearedAt = 500 }
    val rows = Rows()
    val recorder = PlaybackRecorder(data, rows, backgroundScope, { 1 }, { TODAY })
    // Handled, so that the pending VLC run is dropped.
    assertTrue(recorder.recordDurably("movie|dune|2021", PlaybackResult(hd.id, 300_000, 6_000_000, false), session = 499))
    assertTrue(data.saved.isEmpty())
    recorder.recordDurably("movie|dune|2021", PlaybackResult(hd.id, 60_000, 6_000_000, false), session = 501)
    assertEquals(listOf(60.0), data.saved.map { it.second })
  }

  @Test fun theLauncherShowsOnlyResultsThatWereSaved() = runTest {
    val data = FakeData(listOf(dune(hd))).apply { clearedAt = 500 }
    val rows = Rows()
    val recorder = PlaybackRecorder(data, rows, backgroundScope, { 1 }, { TODAY })
    recorder.recordDurably("movie|dune|2021", PlaybackResult(hd.id, 300_000, 6_000_000, true), session = 499)
    assertTrue(data.ended.isEmpty())
    assertNull(recorder.completion.value)
    assertTrue(rows.published.isEmpty())
    // A clear right after the save has emptied the row before this result reaches it.
    data.afterRecord = { data.clearedAt = 900 }
    recorder.recordDurably("movie|dune|2021", PlaybackResult(hd.id, 300_000, 6_000_000, false), session = 600)
    assertEquals(1, rows.published.size)
    assertEquals(listOf("movie|dune|2021"), rows.removed)
  }

  @Test fun replayingTheRunningFileResumesFromThePlayersPosition() = runTest {
    val data = StoredData(listOf(dune(hd)))
    val controller = controller(data.fake, data2 = data)
    controller.play("movie|dune|2021", null)
    testScheduler.runCurrent()
    val first = controller.session!!
    first.progress.source = { PlaybackResult(hd.id, 900_000, 6_000_000, false) }
    controller.play("movie|dune|2021", null)
    testScheduler.runCurrent()
    val second = controller.session!!
    assertTrue(second.stamp > first.stamp)
    assertEquals(900_000L, second.request.startPositionMs)
  }

  @Test fun aVlcResultSurvivesProcessDeathAndAMissingFile() = runTest {
    val data = FakeData(listOf(dune(hd)))
    val state = SavedStateHandle()
    val store = MemoryVlcStore()
    val first = controller(data, state, store = store)
    first.play("movie|dune|2021", null, vlc = true)
    testScheduler.runCurrent()
    val launched = first.session!!
    assertTrue(first.launchVlc(launched, launched.request) { true })
    // The process died, and the file left the library meanwhile.
    data.library.value = emptyMap()
    val messages = ArrayList<String>()
    val restored = controller(data, state, messages, store = store)
    // VLC's progress was stored while Myra was gone.
    store.saveSnapshot(VlcSnapshot(1_200_000, 6_000_000, playing = false, speed = 1f, updatedAt = 15_000))
    restored.onAppResumed()
    testScheduler.runCurrent()
    assertEquals(Triple(hd.id, 1_200.0, 6_000.0), data.saved.single())
    assertNull(restored.session)
    assertTrue(!restored.active)
    assertNull(store.peek())
    assertTrue(messages.isEmpty())
  }

  @Test fun aRefusedVlcLaunchLeavesNothingPending() = runTest {
    val store = MemoryVlcStore()
    val controller = controller(FakeData(listOf(dune(hd))), store = store)
    controller.play("movie|dune|2021", null, vlc = true)
    testScheduler.runCurrent()
    val session = controller.session!!
    assertTrue(!controller.launchVlc(session, session.request) { false })
    assertNull(store.peek())
  }

  @Test fun aTitleLinkDuringRestorationDoesNotLeaveAnEmptyPlayer() = runTest {
    val data = StoredData(listOf(dune(hd)))
    val state = SavedStateHandle(mapOf("play.title" to "movie|dune|2021", "play.url" to hd.id))
    data.gate = CompletableDeferred()
    val controller = controller(data.fake, state, data2 = data)
    testScheduler.runCurrent()
    assertTrue(controller.active)
    controller.open(DeepLink(false, "movie|dune|2021"))
    data.gate!!.complete(Unit)
    testScheduler.runCurrent()
    assertTrue(!controller.active)
    assertNull(controller.session)
    assertEquals(TitleLink("movie|dune|2021", TitleKind.Movie), controller.titleRequest)
  }

  @Test fun onlyAutomaticPlaybackStopsAtAMissingEpisode() {
    fun done(number: Int) = episode(1, number, 3_000.0, 3_000.0)
    val gap = show(done(1), done(2), episode(1, 4))
    // Play pressed by the user goes on to the next available episode; E3 is missing.
    assertEquals("S1 · E4", plan(gap)!!.subtitle)
    assertNull(plan(gap)!!.nextUp)
    val finished = PlaybackResult(done(2).id, 3_000_000, 3_000_000, true)
    assertEquals(
      WatchNextAction.Remove("series|show|"),
      watchNextAction(gap, finished, EntertainmentPersonalData(), TODAY, 7),
    )
    // Across seasons with the first episodes missing: Play goes on, Watch Next does not.
    val late = show(done(1), episode(2, 3))
    assertEquals("S2 · E3", plan(late)!!.subtitle)
  }

  @Test fun goingBackToTheStartClearsContinueWatching() = runTest {
    val data = FakeData(listOf(dune(hd)))
    val rows = Rows()
    val recorder = PlaybackRecorder(data, rows, backgroundScope, { 1 }, { TODAY })
    recorder.record("movie|dune|2021", PlaybackResult(hd.id, 2_000, 6_000_000, false))
    recorder.flush()
    assertTrue(rows.removed.isEmpty())
    recorder.record("movie|dune|2021", PlaybackResult(hd.id, 600_000, 6_000_000, false))
    recorder.record("movie|dune|2021", PlaybackResult(hd.id, 1_000, 6_000_000, false))
    recorder.flush()
    assertEquals(listOf("movie|dune|2021"), rows.removed)
  }

  @Test fun aFailedOrEmptyResultNeverLowersSavedProgress() = runTest {
    val data = FakeData(listOf(dune(hd)))
    val recorder = PlaybackRecorder(data, Rows(), backgroundScope, { 1 }, { TODAY })
    val id = "movie|dune|2021"
    recorder.record(id, PlaybackResult(hd.id, 3_000_000, 6_000_000, false))
    // A failed resume seek in the Myra player, an empty VLC result and an unknown duration.
    recorder.record(id, PlaybackResult(hd.id, 4_000, 6_000_000, false, advanced = false), 1)
    recorder.record(id, PlaybackResult(hd.id, 4_000, 0, false), 2)
    recorder.flush()
    assertEquals(listOf(3_000.0), data.saved.map { it.second })
    // Real playback below the saved position, as when the user starts over, is saved.
    recorder.record(id, PlaybackResult(hd.id, 600_000, 6_000_000, false), 3)
    recorder.flush()
    assertEquals(listOf(3_000.0, 600.0), data.saved.map { it.second })
  }

  @Test fun aVlcRunWithoutAPositionLeavesTheSavedPositionAlone() = runTest {
    val data = FakeData(listOf(dune(hd)))
    val store = MemoryVlcStore()
    val controller = controller(data, store = store)
    data.saveProgress(hd.id, 1_800.0, 6_000.0)
    val saved = data.saved.size
    controller.play("movie|dune|2021", null, vlc = true)
    testScheduler.runCurrent()
    val launched = controller.session!!
    assertTrue(controller.launchVlc(launched, launched.request) { true })
    controller.onAppPaused()
    controller.onAppResumed()
    testScheduler.runCurrent()
    assertTrue(data.saved.drop(saved).all { it.second >= 1_800.0 })
    assertNull(store.peek())
  }

  private class FakeWatch(var last: VlcSnapshot?) : VlcWatch {
    var started: PendingVlc? = null
    var stops = 0
    override fun start(pending: PendingVlc) {
      started = pending
    }
    override fun stop(): VlcSnapshot? {
      stops++
      return last
    }
  }

  @Test fun myraFinishesTheVlcRunOnlyAfterItLeftAndCameBack() = runTest {
    val data = FakeData(listOf(dune(hd)))
    val store = MemoryVlcStore()
    val watch = FakeWatch(VlcSnapshot(2_400_000, 6_000_000, playing = false, speed = 1f, updatedAt = 10_000))
    val controller = controller(data, store = store, watch = watch)
    controller.play("movie|dune|2021", null, vlc = true)
    testScheduler.runCurrent()
    val launched = controller.session!!
    assertTrue(controller.launchVlc(launched, launched.request) { true })
    assertEquals(20_000L, watch.started!!.launchedAt)
    assertEquals(launched.request.title, watch.started!!.title)
    // A resume that VLC's start did not cause.
    controller.onAppResumed()
    testScheduler.runCurrent()
    assertEquals(0, watch.stops)
    assertTrue(data.saved.isEmpty())
    controller.onAppPaused()
    controller.onAppResumed()
    testScheduler.runCurrent()
    assertEquals(1, watch.stops)
    assertEquals(Triple(hd.id, 2_400.0, 6_000.0), data.saved.single())
    assertNull(store.peek())
    assertNull(controller.session)
    // A second resume finds nothing pending.
    controller.onAppPaused()
    controller.onAppResumed()
    assertEquals(1, watch.stops)
  }

  @Test fun theLastWatchedPositionNeverLowersWithoutNotificationAccess() = runTest {
    val data = FakeData(listOf(dune(hd)))
    data.saveProgress(hd.id, 1_800.0, 6_000.0)
    val saved = data.saved.size
    val store = MemoryVlcStore()
    val controller = controller(data, store = store, watch = FakeWatch(null))
    controller.play("movie|dune|2021", null, vlc = true)
    testScheduler.runCurrent()
    val launched = controller.session!!
    assertTrue(controller.launchVlc(launched, launched.request) { true })
    controller.onAppPaused()
    controller.onAppResumed()
    testScheduler.runCurrent()
    assertTrue(data.saved.drop(saved).all { it.second == 1_800.0 })
    assertNull(store.peek())
  }

  /** The fake, but a save can be made to fail. */
  private class FlakyData(val fake: FakeData, var failing: Boolean = true) : LibraryData by fake {
    override suspend fun recordPlayback(
      titleId: String, fileUrl: String, session: Long, ended: Boolean, next: (Pair<Double, Double>?) -> Pair<Double, Double>?,
    ): Boolean {
      if (failing) throw java.io.IOException("disk full")
      return fake.recordPlayback(titleId, fileUrl, session, ended, next)
    }
  }

  @Test fun thePendingVlcRecordGoesOnlyAfterTheResultIsSaved() = runTest {
    val fake = FakeData(listOf(dune(hd)))
    val data = FlakyData(fake)
    val store = MemoryVlcStore()
    val watch = FakeWatch(VlcSnapshot(2_400_000, 6_000_000, playing = false, speed = 1f, updatedAt = 10_000))
    val controller = controller(fake, store = store, watch = watch, data2 = data)
    controller.play("movie|dune|2021", null, vlc = true)
    testScheduler.runCurrent()
    val launched = controller.session!!
    assertTrue(controller.launchVlc(launched, launched.request) { true })
    controller.onAppPaused()
    controller.onAppResumed()
    testScheduler.runCurrent()
    // The write failed: the record stays, so the result is not lost.
    assertTrue(fake.saved.isEmpty())
    assertTrue(store.peek() != null)
    // The next resume applies it again, and only then the record goes.
    data.failing = false
    controller.onAppPaused()
    controller.onAppResumed()
    testScheduler.runCurrent()
    assertEquals(Triple(hd.id, 2_400.0, 6_000.0), fake.saved.single())
    assertNull(store.peek())
  }

  @Test fun theRecordIsKeptWhileTheSaveIsStillRunningAndAppliedOnce() = runTest {
    val fake = FakeData(listOf(dune(hd)))
    val data = StoredData(listOf(dune(hd)), fake)
    data.gate = CompletableDeferred()
    val store = MemoryVlcStore()
    val watch = FakeWatch(VlcSnapshot(2_400_000, 6_000_000, playing = false, speed = 1f, updatedAt = 10_000))
    val controller = controller(fake, store = store, watch = watch, data2 = data)
    // Launch needs the title, so open the run first, then hold the lookup that the save waits on.
    data.gate!!.complete(Unit)
    controller.play("movie|dune|2021", null, vlc = true)
    testScheduler.runCurrent()
    val launched = controller.session!!
    assertTrue(controller.launchVlc(launched, launched.request) { true })
    data.gate = CompletableDeferred()
    controller.onAppPaused()
    controller.onAppResumed()
    // Two quick resumes: the second does not start a second finish.
    controller.onAppPaused()
    controller.onAppResumed()
    testScheduler.runCurrent()
    assertEquals(1, watch.stops)
    data.gate!!.complete(Unit)
    testScheduler.runCurrent()
    assertNull(store.peek())
    assertEquals(1, fake.saved.size)
  }

  @Test fun theVlcLaunchKeepsTheEpisodeLineToTellEpisodesApart() = runTest {
    val data = FakeData(listOf(show(episode(1, 1), episode(1, 2))))
    val store = MemoryVlcStore()
    val watch = FakeWatch(null)
    val controller = controller(data, store = store, watch = watch)
    controller.play("series|show|", null, vlc = true)
    testScheduler.runCurrent()
    val launched = controller.session!!
    assertTrue(controller.launchVlc(launched, launched.request) { true })
    assertEquals(launched.request.subtitle, watch.started!!.subtitle)
    assertTrue(watch.started!!.subtitle!!.contains("E1"))
  }

  /** The fake with resume positions in the titles it returns, and a gate on lookups. */
  private class StoredData(titles: List<Title>, val fake: FakeData = FakeData(titles)) : LibraryData by fake {
    var gate: CompletableDeferred<Unit>? = null
    var saveGate: CompletableDeferred<Unit>? = null
    override suspend fun recordPlayback(
      titleId: String, fileUrl: String, session: Long, ended: Boolean, next: (Pair<Double, Double>?) -> Pair<Double, Double>?,
    ): Boolean {
      saveGate?.await()
      return fake.recordPlayback(titleId, fileUrl, session, ended, next)
    }
    override suspend fun title(titleId: String): TitleDetail? {
      gate?.await()
      val stored = fake.title(titleId) ?: return null
      val versions = stored.title.versions.map { version ->
        fake.playbackPosition(version.id)
          ?.let { version.copy(progressSeconds = it.first, duration = it.second, lastPlayed = 1) } ?: version
      }
      return stored.copy(title = stored.title.copy(versions = versions))
    }
  }

  @Test fun onlyThePlayersOwnCompletionAsksForAThumb() = runTest {
    val data = FakeData(listOf(dune(hd)))
    val recorder = PlaybackRecorder(data, Rows(), backgroundScope, { 1 }, { TODAY })
    val twoHoursForty = 9_600_000L
    // 90 percent of a long film: the player does not count it as finished.
    val stopped = VlcResults.toResult(
      hd.id, 0, twoHoursForty, VlcSnapshot(8_640_000, twoHoursForty, playing = false, updatedAt = 1), 1,
    )
    assertFalse(stopped.completed)
    recorder.record("movie|dune|2021", stopped, 1)
    recorder.flush()
    assertNull(recorder.completion.value)
    // Marking it watched by hand is no playback.
    data.data.value = data.data.value.copy(watched = setOf("movie|dune|2021"))
    recorder.flush()
    assertNull(recorder.completion.value)
    val ended = PlaybackResult(hd.id, twoHoursForty, twoHoursForty, true)
    recorder.record("movie|dune|2021", ended, 2)
    recorder.flush()
    val completion = recorder.completion.value!!
    assertEquals(Completion("movie|dune|2021", hd.id), completion)
    recorder.consume(completion)
    // The same run reports again as the player closes.
    recorder.record("movie|dune|2021", ended, 2)
    recorder.flush()
    assertNull(recorder.completion.value)
  }

  @Test fun aVlcReturnAnnouncesCompletionOnceItIsSaved() = runTest {
    val data = StoredData(listOf(dune(hd)))
    val controller = controller(
      data.fake, data2 = data, watch = FakeWatch(VlcSnapshot(6_000_000, 6_000_000, playing = false, updatedAt = 20_000)),
    )
    controller.play("movie|dune|2021", null, vlc = true)
    testScheduler.runCurrent()
    val launched = controller.session!!
    assertTrue(controller.launchVlc(launched, launched.request) { true })
    data.saveGate = CompletableDeferred()
    controller.onAppPaused()
    controller.onAppResumed()
    testScheduler.runCurrent()
    // VLC is gone but the write still waits: nothing to ask about yet.
    assertFalse(controller.active)
    assertNull(controller.completion.value)
    data.saveGate!!.complete(Unit)
    testScheduler.runCurrent()
    assertEquals(Completion("movie|dune|2021", hd.id), controller.completion.value)
  }
}
