@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.mehedee.myra.tv.ui

import com.mehedee.myra.tv.player.PictureMode
import android.view.KeyEvent
import androidx.compose.foundation.Image
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.onNodeWithTag
import com.mehedee.myra.tv.player.VersionOption
import androidx.compose.ui.test.onNodeWithText
import com.mehedee.myra.tv.R
import com.mehedee.myra.tv.player.PlaybackRequest
import com.mehedee.myra.tv.player.subtitles.SubtitleStyle
import com.mehedee.myra.tv.player.tracks.PlayerTrack
import com.mehedee.myra.tv.player.tracks.PreferredLanguages
import com.mehedee.myra.tv.player.tracks.RememberedChoices
import com.mehedee.myra.tv.player.tracks.RememberedTrack
import com.mehedee.myra.tv.player.tracks.TrackKind
import com.mehedee.myra.tv.player.tracks.TrackList
import com.mehedee.myra.tv.player.ui.*
import com.mehedee.myra.tv.player.viewing.SleepOption
import com.mehedee.myra.tv.player.viewing.SleepTimer
import com.mehedee.myra.tv.player.viewing.SleepTimerState
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

/**
 * The remote paths of the player overlay: the quick buttons, the menus and the prompt. They run
 * without a media player, on the same [OverlayState] that PlayerScreen uses.
 */
class PlayerOverlayTest : TvTest() {
  private val clock = LocalDate.now().atTime(20, 18, 30).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
  private val chapters = listOf(5L, 19, 31, 47, 58, 77, 94).map { it * 26400 }
  private val request = PlaybackRequest("fixture", "Ember Tide", "S4 E5   ·   The Lightkeeper", chapterMarks = chapters)

  private fun audio(id: String, language: String, name: String, label: String? = null, codec: String, channels: Int?, layout: String?, selected: Boolean = false) =
    PlayerTrack(id, TrackKind.AUDIO, language, name, label, codec, channels, layout, false, false, selected)

  private fun subtitle(id: String, language: String, name: String, label: String? = null, codec: String, selected: Boolean = false, external: Boolean = false) =
    PlayerTrack(id, TrackKind.SUBTITLE, language, name, label, codec, null, null, false, false, selected, external)

  private var tracks by mutableStateOf(
    TrackList(
      audio = listOf(
        audio("0:0", "hi", "Hindi", null, "AAC", 2, "Stereo", selected = true),
        audio("0:1", "en", "English", null, "Dolby Digital Plus", 6, "5.1"),
        audio("0:2", "en", "English", "English, commentary", "AAC", 2, "Stereo"),
      ),
      subtitles = listOf(
        subtitle("1:0", "en", "English", null, "SRT", selected = true),
        subtitle("1:1", "en", "English", "English, SDH", "SRT"),
        subtitle("1:2", "hi", "Hindi", null, "PGS"),
        subtitle("1:3", "bn", "Bangla", null, "SRT", external = true),
      ),
      subtitlesOff = false,
    ),
  )
  private var remembered by mutableStateOf(RememberedChoices())
  private var languages by mutableStateOf(PreferredLanguages())
  private var style by mutableStateOf(SubtitleStyle.DEFAULT)
  private var delayMs by mutableLongStateOf(0L)
  private var speed by mutableFloatStateOf(1f)
  private val selected = mutableListOf<String>()
  private var subtitlesOffCalls = 0
  private var exits2 = 0
  private val timer = SleepTimer { clock }
  private var sleepState by mutableStateOf<SleepTimerState>(SleepTimerState.Off)
  private var versions = emptyList<VersionOption>()
  private val switched = mutableListOf<String>()
  private val state = OverlayState()

  private val pressed = mutableListOf<String>()
  private val seeks = mutableListOf<Long>()
  private var picture by mutableStateOf(PictureMode.FIT)
  private var place by mutableLongStateOf(1_302_000L)
  private var marks by mutableStateOf<Triple<LongRange?, Long?, Boolean>>(Triple(null, null, false))

  private fun setUp(scrub: Scrub? = null, positionMs: Long = 1_302_000L) {
    place = positionMs
    val actions = SheetActions(
      onSelect = { track ->
        selected += track.id
        tracks = TrackList(
          tracks.audio.map { if (track.kind == TrackKind.AUDIO) it.copy(selected = it.id == track.id) else it },
          tracks.subtitles.map { if (track.kind == TrackKind.SUBTITLE) it.copy(selected = it.id == track.id) else it },
          false,
        )
        remembered = remembered.with(RememberedTrack.of(track))
      },
      onSubtitlesOff = { subtitlesOffCalls++ },
      onLanguages = { languages = it },
      onDelay = { delayMs = it },
      onStyle = { style = it },
      onSpeed = { speed = it },
      onSleep = { option ->
        if (option == null) timer.cancel() else timer.start(option, "fixture")
        sleepState = timer.state.value
      },
      onSeek = { seeks += it },
      onPicture = { picture = it },
      onMarkers = { intro, credits, whole -> marks = Triple(intro, credits, whole) },
    )
    rule.setContent {
      PlayerTheme {
        LaunchedEffect(state, state.sheet, state.zone, state.visible) {
          withFrameNanos { }
          if (state.sheet == null) runCatching { (state.focusTarget() ?: state.root).requestFocus() }
        }
        Box(
          Modifier.fillMaxSize()
            .onPreviewKeyEvent { event ->
              val native = event.nativeKeyEvent
              if (native.keyCode == KeyEvent.KEYCODE_BACK) {
                if (event.type == KeyEventType.KeyUp && !state.back()) exits2++
                true
              } else if (event.type == KeyEventType.KeyDown) state.onKey(native.keyCode, native.repeatCount == 0) else state.onKey(native.keyCode, false)
            }
            .focusRequester(state.root).focusable(),
        ) {
          Image(painterResource(R.drawable.sample_ember), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
          if (state.visible) {
            ControlsOverlay(
              request, scrub?.toMs ?: positionMs, 2_640_000L, 1f, false, scrub, state,
              BarActions({ pressed += "previous" }, { pressed += "$it" }, { pressed += "play" }, { pressed += "next" }), clock,
            )
          }
          SheetHost(
            state, request.copy(introRange = marks.first, creditsStartMs = marks.second), tracks, remembered, languages, delayMs, style, speed,
            sleepState, null, place, 2_640_000L, clock,
            actions, { DefaultInfoSheet(it) },
            InfoContext(
              request.copy(versions = versions), positionMs, { switched += it.id }, {}, state::closeSheet,
              vlcInstalled = true, versionsOpen = state.versionsOpen, setVersionsOpen = { state.versionsOpen = it },
            ),
            picture,
          )
        }
      }
    }
    settle()
  }

  /** Opens [sheet] from More with the remote. */
  private fun more(sheet: Sheet) {
    press(Key.DirectionDown)
    press(Key.DirectionRight, 4)
    assertFocused("player:MORE")
    press(Key.DirectionCenter)
    while (state.sheet == Sheet.MORE && rule.onAllNodes(isFocused() and hasTestTag("more:${sheet.name}")).fetchSemanticsNodes().isEmpty()) press(Key.DirectionDown)
    press(Key.DirectionCenter)
    assertEquals(sheet, state.sheet)
  }

  /** Opens the menu with the two lists, on the audio list. */
  private fun openTracks() {
    press(Key.DirectionDown)
    press(Key.DirectionLeft, 3)
    assertFocused("player:TRACKS")
    press(Key.DirectionCenter)
    assertEquals(Sheet.TRACKS, state.sheet)
  }

  @Test fun downShowsTheButtonsWithPlayFocusedAndEachOneActs() {
    setUp()
    state.visible = false
    settle()
    press(Key.DirectionDown)
    assertTrue(state.visible)
    assertFocused("player:PLAY")
    press(Key.DirectionCenter)
    press(Key.DirectionRight)
    press(Key.DirectionCenter)
    press(Key.DirectionRight)
    press(Key.DirectionCenter)
    press(Key.DirectionLeft, 3)
    press(Key.DirectionCenter)
    press(Key.DirectionLeft)
    press(Key.DirectionCenter)
    assertEquals(listOf("play", "10000", "next", "-10000", "previous"), pressed)
    press(Key.DirectionUp)
    assertEquals(Zone.SEEK, state.zone)
    rule.onNodeWithTag("player:PREVIOUS").assertIsNotFocused()
  }

  @Test fun moreListsTheRestWithItsValues() {
    setUp()
    state.open(Sheet.MORE)
    settle()
    assertFocused("more:SPEED")
    rule.onNodeWithText("1×").assertExists()
    listOf("Jump to time", "Chapters", "Sleep timer", "Subtitle delay and style", "File info", "Open in VLC").forEach { rule.onNodeWithText(it).assertExists() }
    shot("player_more")
  }

  @Test fun jumpToTimeStepsAndSeeks() {
    setUp(positionMs = 62_000)
    more(Sheet.JUMP)
    press(Key.DirectionRight, 2)
    press(Key.DirectionDown)
    press(Key.DirectionRight)
    press(Key.DirectionUp, 2)
    // The film is 44 minutes long: an hour more stops at its end, and an hour less at its start.
    press(Key.DirectionCenter)
    assertEquals(listOf(187_000L), seeks)
    assertEquals(null, state.sheet)
  }

  @Test fun chaptersOpenOnTheCurrentOneAndSeek() {
    setUp()
    more(Sheet.CHAPTERS)
    assertFocused("chapter:3")
    press(Key.DirectionDown)
    press(Key.DirectionCenter)
    assertEquals(listOf(1_531_200L), seeks)
  }

  @Test fun theShapeOfThePictureIsChosen() {
    setUp()
    press(Key.DirectionDown)
    press(Key.DirectionRight, 3)
    press(Key.DirectionCenter)
    assertFocused("picture:FIT")
    shot("player_picture")
    press(Key.DirectionDown, 3)
    press(Key.DirectionCenter)
    assertEquals(PictureMode.WIDE, picture)
    press(Key.DirectionDown)
    press(Key.DirectionCenter)
    assertEquals(PictureMode.CLASSIC, picture)
  }

  @Test fun introAndCreditsAreMarked() {
    setUp(positionMs = 62_000)
    more(Sheet.SKIP)
    assertFocused("skip:start")
    // The start alone is a draft. The menu closes, so that the viewer can seek to the end.
    press(Key.DirectionCenter)
    assertEquals(null, state.sheet)
    assertEquals(null, marks.first)
    place = 151_000
    settle()
    // More goes straight on with the intro that is half marked.
    press(Key.DirectionCenter)
    assertEquals(Sheet.SKIP, state.sheet)
    assertFocused("skip:end")
    shot("player_skip_times")
    press(Key.DirectionCenter)
    assertEquals(62_000L..151_000L, marks.first)
    press(Key.DirectionDown, 2)
    assertFocused("skip:series")
    press(Key.DirectionCenter)
    assertEquals(Triple(62_000L..151_000L, null, true), marks)
    press(Key.DirectionDown)
    press(Key.DirectionCenter)
    assertEquals(Triple(null, null, true), marks)
    assertFocused("skip:start")
  }

  @Test fun theTracksButtonOpensTheSheetOnTheAudioColumn() {
    setUp()
    openTracks()
    // Hindi is the audio that plays now.
    assertFocused("audio:0:0")
    press(Key.DirectionRight)
    assertFocused("sub:1:0")
    press(Key.DirectionLeft)
    assertFocused("audio:0:0")
  }

  @Test fun anAudioSheetWithoutTracksStillTakesFocusAndLetsTheDpadMove() {
    // Buffering, or a file with no playable audio.
    tracks = tracks.copy(audio = emptyList())
    setUp()
    openTracks()
    rule.onNodeWithText(NO_AUDIO_TITLE).assertExists()
    assertFocused("audio:none")
    press(Key.DirectionRight)
    assertFocused("sub:1:0")
    press(Key.DirectionLeft)
    assertFocused("audio:none")
    // The placeholder is not a track: OK on it selects nothing.
    press(Key.DirectionCenter)
    assertTrue(selected.isEmpty())
  }

  @Test fun selectingATrackCallsSelectAndKeepsTheSheetOpen() {
    setUp()
    openTracks()
    press(Key.DirectionDown)
    assertFocused("audio:0:1")
    press(Key.DirectionCenter)
    assertEquals(listOf("0:1"), selected)
    assertEquals(Sheet.TRACKS, state.sheet)
    rule.onNodeWithText("Remembered for this series").assertExists()
    rule.onNodeWithText("Every episode of Ember Tide opens with these tracks.").assertExists()
    press(Key.DirectionRight)
    press(Key.DirectionDown)
    press(Key.DirectionCenter)
    assertEquals(listOf("0:1", "1:1"), selected)
  }

  @Test fun offSwitchesSubtitlesOff() {
    setUp()
    openTracks()
    press(Key.DirectionRight)
    press(Key.DirectionUp)
    assertFocused("sub:off")
    press(Key.DirectionCenter)
    assertEquals(1, subtitlesOffCalls)
  }

  @Test fun backClosesTheSheetThenTheControlsThenLeaves() {
    setUp()
    openTracks()
    press(Key.Back)
    assertEquals(null, state.sheet)
    assertTrue(state.visible)
    assertFocused("player:TRACKS")
    press(Key.Back)
    assertFalse(state.visible)
    assertEquals(0, exits2)
    press(Key.Back)
    assertEquals(1, exits2)
  }

  @Test fun preferAudioSwitchChangesTheLanguages() {
    setUp()
    openTracks()
    press(Key.DirectionDown, 3)
    assertFocused("prefer-audio")
    press(Key.DirectionCenter)
    assertEquals(null, languages.audio)
    assertEquals(Sheet.TRACKS, state.sheet)
  }

  @Test fun syncAndStyleOpensAndChangesValues() {
    setUp()
    openTracks()
    press(Key.DirectionRight)
    press(Key.DirectionDown, 4)
    assertFocused("sync")
    press(Key.DirectionCenter)
    assertEquals(Sheet.SYNC, state.sheet)
    press(Key.DirectionRight)
    assertEquals(100L, delayMs)
    press(Key.DirectionDown)
    press(Key.DirectionRight)
    assertEquals(SubtitleStyle.DEFAULT.size.ordinal + 1, style.size.ordinal)
    press(Key.Back)
    assertEquals(null, state.sheet)
    assertFocused("player:TRACKS")
  }

  @Test fun sleepOptionStartsTheTimerAndClosesTheMenu() {
    setUp()
    more(Sheet.SLEEP)
    // It opens on 30 minutes; Up goes to 15.
    assertFocused("sleep:MINUTES_30")
    press(Key.DirectionUp)
    assertFocused("sleep:MINUTES_15")
    press(Key.DirectionCenter)
    assertEquals(null, state.sheet)
    val running = timer.state.value as SleepTimerState.Running
    assertEquals(SleepOption.MINUTES_15, running.option)
    assertFocused("player:MORE")
    press(Key.DirectionCenter)
    rule.onNodeWithText("15 min").assertExists()
  }

  @Test fun speedOptionChangesTheSpeed() {
    setUp()
    more(Sheet.SPEED)
    assertFocused("speed:1.0")
    press(Key.DirectionDown)
    press(Key.DirectionCenter)
    assertEquals(1.25f, speed)
    assertEquals(null, state.sheet)
  }

  @Test fun fileInfoOpensThePanel() {
    setUp()
    more(Sheet.INFO)
    rule.onNodeWithText("Play in VLC").assertIsFocused()
  }

  @Test fun infoVersionOpensTheListAndBackClosesTheListBeforeTheSheet() {
    versions = listOf(VersionOption("a", "2160p · HDR10", "u1"), VersionOption("b", "1080p", "u2"))
    setUp()
    state.open(Sheet.INFO)
    rule.onNodeWithTag("info:VERSION").assertIsFocused()
    press(Key.DirectionCenter)
    rule.onNodeWithTag("versions").assertExists()
    assertTrue(state.versionsOpen)
    assertTrue(state.back())
    assertFalse(state.versionsOpen)
    assertEquals(Sheet.INFO, state.sheet)
    rule.onNodeWithTag("info").assertExists()
    assertTrue(state.back())
    assertEquals(null, state.sheet)
  }

  @Test fun pickingAVersionInTheListSwitchesToIt() {
    versions = listOf(VersionOption("a", "2160p · HDR10", "u1"), VersionOption("b", "1080p", "u2"))
    setUp()
    state.open(Sheet.INFO)
    press(Key.DirectionCenter)
    press(Key.DirectionDown)
    press(Key.DirectionCenter)
    assertEquals(listOf("b"), switched)
  }

  // ---- Screenshots ----

  @Test fun seekFrame() {
    setUp(scrub = Scrub(fromMs = 1_302_000L, toMs = 1_570_000L))
    shot("player_seek")
  }

  @Test fun infoSheetFrame() {
    versions = listOf(VersionOption("a", "2160p · HDR10", "u1"), VersionOption("b", "1080p", "u2"))
    setUp()
    state.open(Sheet.INFO)
    shot("player_info")
  }

  @Test fun quickButtonsFrame() {
    setUp()
    press(Key.DirectionDown)
    assertFocused("player:PLAY")
    shot("player_buttons")
  }

  @Test fun audioSheetFrame() {
    setUp()
    openTracks()
    shot("player_audio_sheet")
  }

  @Test fun subtitleSheetFrame() {
    remembered = RememberedChoices(audio = RememberedTrack.of(tracks.audio[0]))
    setUp()
    openTracks()
    press(Key.DirectionRight)
    shot("player_subtitle_sheet")
  }

  @Test fun sleepMenuFrame() {
    setUp()
    more(Sheet.SLEEP)
    shot("player_sleep_menu")
  }

  @Test fun stillWatchingFrame() {
    val focus = FocusRequester()
    var kept = 0
    var stopped = 0
    rule.setContent {
      PlayerTheme {
        Box(Modifier.fillMaxSize()) {
          Image(painterResource(R.drawable.sample_ember), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
          StillWatchingPrompt("Ember Tide", "S4 E8", 3, focus, { kept++ }, { stopped++ }, nowMs = clock)
        }
      }
      LaunchedEffect(Unit) { withFrameNanos { }; focus.requestFocus() }
    }
    settle()
    rule.onNodeWithText("Keep watching").assertIsFocused()
    shot("player_still_watching")
    press(Key.DirectionCenter)
    assertEquals(1, kept)
    press(Key.DirectionRight)
    rule.onNodeWithText("Stop here").assertIsFocused()
    press(Key.DirectionCenter)
    assertEquals(1, stopped)
  }
}
