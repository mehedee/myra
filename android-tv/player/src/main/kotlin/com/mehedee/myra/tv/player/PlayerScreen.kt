@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.mehedee.myra.tv.player

import android.view.KeyEvent
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.tv.material3.Text
import com.mehedee.myra.tv.player.engine.PlayerController
import com.mehedee.myra.tv.player.engine.playbackFacts
import com.mehedee.myra.tv.player.subtitles.applyStyle
import com.mehedee.myra.tv.player.viewing.SleepTimerState
import com.mehedee.myra.tv.player.viewing.StillWatchingState
import com.mehedee.myra.tv.player.viewing.ViewingSession
import com.mehedee.myra.tv.player.tracks.NextTracks
import com.mehedee.myra.tv.player.tracks.PreferredLanguages
import com.mehedee.myra.tv.player.ui.ControlsOverlay
import com.mehedee.myra.tv.player.ui.DefaultInfoSheet
import com.mehedee.myra.tv.player.ui.InfoContext
import com.mehedee.myra.tv.player.ui.MessagePanel
import com.mehedee.myra.tv.player.ui.OverlayState
import com.mehedee.myra.tv.player.ui.BarActions
import com.mehedee.myra.tv.player.ui.Scrub
import com.mehedee.myra.tv.player.ui.SheetActions
import com.mehedee.myra.tv.player.ui.SheetHost
import com.mehedee.myra.tv.player.ui.SkipHost
import com.mehedee.myra.tv.player.ui.rememberSkipState
import com.mehedee.myra.tv.player.ui.StillWatchingPrompt
import com.mehedee.myra.tv.player.ui.Zone
import com.mehedee.myra.tv.player.viewing.SleepOption
import com.mehedee.myra.tv.player.ui.PlayerTheme
import com.mehedee.myra.tv.player.ui.UpNextCard
import kotlinx.coroutines.delay

private const val VLC_MISSING = "VLC is not installed. Install VLC for Android TV from Google Play."
private const val VLC_REQUIRED = "This file needs VLC. $VLC_MISSING"
private const val VLC_REFUSED = "VLC could not open this file."

/**
 * Full screen player for one item and the items that follow it.
 *
 * [onResult] reports progress for one URL. It can run more than once for a URL (when Myra
 * goes to the background, then at exit), so the latest value wins. [onExit] runs once, after
 * the last result; the caller then removes the screen.
 *
 * [onHoldingMedia] is true while the player holds its decoder and network stream.
 *
 * [onSwitchVersion] reports a choice of version in the Info panel. The caller then passes a new request
 * with that URL, starting at the given position.
 *
 * [viewing] holds what outlives one episode: the sleep timer, the "Still watching?" prompt, the
 * remembered track choices and the subtitle style. The caller keeps it for the whole session.
 *
 * [onPrevious] asks for the episode before the one at a URL. The caller passes a new request when there is one.
 *
 * [onLanguagesChange] reports the "Prefer English audio" switch in the Audio menu. The caller saves
 * it; it applies to the next title that starts. [info] draws the File info panel; the default
 * shows the playback health, the versions and "Play in VLC".
 */
@Composable
fun PlayerScreen(
  request: PlaybackRequest,
  preferences: PlayerPreferences,
  onResult: (PlaybackResult) -> Unit,
  onExit: () -> Unit,
  externalPlayer: ExternalPlayer,
  modifier: Modifier = Modifier,
  progress: PlayerProgress? = null,
  onSwitchVersion: (VersionOption, positionMs: Long) -> Unit = { _, _ -> },
  onHoldingMedia: (Boolean) -> Unit = {},
  viewing: ViewingSession = remember { ViewingSession(initialStyle = preferences.subtitleStyle) },
  onLanguagesChange: (PreferredLanguages) -> Unit = {},
  onPrevious: (url: String) -> Unit = {},
  /** The viewer set or cleared where the intro or the credits are. The caller saves it. */
  onMarkersChange: (MarkerEdit) -> Unit = {},
  info: @Composable (InfoContext) -> Unit = { DefaultInfoSheet(it) },
) {
  val context = LocalContext.current
  val view = LocalView.current
  val lifecycleOwner = LocalLifecycleOwner.current
  val report by rememberUpdatedState(onResult)
  val exitScreen by rememberUpdatedState(onExit)

  // How many "Up Next" steps this screen has taken from the first request.
  var depth by rememberSaveable(request.url) { mutableIntStateOf(0) }
  // Times set during this run; the requests that follow were made before them.
  var markerEdits by remember(request.url) { mutableStateOf(emptyMap<String, MarkerEdit>()) }
  var seriesEdit by remember(request.url) { mutableStateOf<MarkerEdit?>(null) }
  val current = remember(request, depth, markerEdits, seriesEdit) {
    var item = request
    repeat(depth) { item = item.nextUp?.request ?: item }
    val edit = markerEdits[item.url] ?: seriesEdit?.takeIf { item.introRange == null && item.creditsStartMs == null }
    if (edit == null) item
    else item.copy(
      introRange = edit.introRange, creditsStartMs = edit.creditsStartMs,
      // The scene after the credits was marked for the old credits.
      chapterMarks = if (edit.creditsStartMs == item.creditsStartMs) item.chapterMarks else emptyList(),
    )
  }
  val creditsNow by rememberUpdatedState(current.creditsStartMs)
  // "End of this episode" stops the chain: the next item never starts by itself.
  val sleepState by viewing.sleepTimer.state.collectAsState()
  val stillWatching by viewing.stillWatching.state.collectAsState()
  val subtitleStyle by viewing.subtitleStyle.collectAsState()
  val stopsHere = (sleepState as? SleepTimerState.EndOfItem)?.itemId == current.url
  var stoppedBySleep by remember(current.url) { mutableStateOf(false) }
  val next = current.nextUp.takeIf { !stopsHere && !stoppedBySleep }

  var resumeMs by rememberSaveable(current.url) { mutableLongStateOf(current.startPositionMs) }
  var startPaused by rememberSaveable(current.url) { mutableStateOf(false) }
  var handedOff by rememberSaveable(request.url) { mutableStateOf(false) }
  var vlcFirst by rememberSaveable(request.url) { mutableStateOf(preferences.defaultEngine == PlayerEngine.VLC) }
  var controller by remember { mutableStateOf<PlayerController?>(null) }

  val overlay = remember(current.url) { OverlayState() }
  var languages by remember { mutableStateOf(preferences.languages) }
  var lastSleep by remember { mutableStateOf<SleepOption?>(null) }
  var scrubMs by remember(current.url) { mutableStateOf<Long?>(null) }
  var scrubFromMs by remember(current.url) { mutableStateOf<Long?>(null) }
  // Saved, so it stays when Myra goes to the background and the player is released.
  var upNextCancelled by rememberSaveable(current.url) { mutableStateOf(false) }
  var upNextElapsed by remember(current.url) { mutableLongStateOf(0) }
  // A problem that leaves nothing to do but go back.
  var notice by remember(current.url) { mutableStateOf<String?>(null) }
  var exited by remember { mutableStateOf(false) }

  val vlc = externalPlayer
  DisposableEffect(progress) {
    progress?.source = { controller?.result() }
    onDispose { progress?.source = null }
  }

  fun closePlayer(playedNext: Boolean = false, countdownFinished: Boolean = false) {
    val active = controller ?: return
    val result = active.result(playedNext, countdownFinished)
    resumeMs = result.positionMs
    startPaused = true
    controller = null
    active.release()
    report(result)
  }

  fun exit() {
    if (exited) return
    exited = true
    closePlayer()
    exitScreen()
  }

  /** As in VLC: the first press starts the file again, and one near the start goes to the episode before. */
  fun playPrevious() {
    val player = controller ?: return
    val near = player.positionMs < 5_000
    player.seekTo(0)
    if (near) onPrevious(current.url)
  }

  fun playNext(countdownFinished: Boolean = false) {
    if (next == null || controller == null) return
    if (countdownFinished) {
      // The end of this episode counts as a transition: the prompt replaces the next episode.
      if (viewing.stillWatching.askBeforeAutoPlay()) return
      viewing.stillWatching.onAutoPlayed()
    }
    closePlayer(playedNext = true, countdownFinished = countdownFinished)
    depth++
  }

  /** Returns false when VLC is not installed; the Myra player then stays as it is. */
  fun openInVlc(): Boolean {
    if (handedOff) return true
    if (!vlc.isInstalled) return false
    val position = controller?.result()?.positionMs ?: resumeMs
    handedOff = true
    closePlayer() // VLC needs the hardware decoder and the memory.
    Toast.makeText(context, "Opening in VLC", Toast.LENGTH_SHORT).show()
    if (!vlc.launch(current.copy(startPositionMs = position))) {
      handedOff = false
      notice = VLC_REFUSED
    }
    return true
  }

  DisposableEffect(lifecycleOwner, current.url) {
    fun start() {
      if (exited || handedOff || controller != null) return
      if (vlcFirst) {
        vlcFirst = false
        if (openInVlc()) return
        Toast.makeText(context, VLC_MISSING, Toast.LENGTH_LONG).show()
      }
      controller = PlayerController(
        context = context,
        request = current,
        preferences = preferences,
        startPositionMs = resumeMs,
        playWhenReady = !startPaused,
        onHandOff = {
          if (!openInVlc()) {
            controller?.pause()
            notice = VLC_REQUIRED
          }
        },
        vlcInstalled = { vlc.isInstalled },
        trackChoices = viewing.trackChoices,
        onNotice = { Toast.makeText(context, it, Toast.LENGTH_LONG).show() },
        onSeek = { target ->
          // Seeking back out of the window offers Up Next again.
          val duration = controller?.durationMs ?: 0
          if (!UpNext.inWindow(target, duration, creditsNow)) {
            upNextCancelled = false
            upNextElapsed = 0
          }
        },
      ).also { if (viewing.speed != 1f) it.changeSpeed(viewing.speed) }
    }
    val observer = LifecycleEventObserver { _, event ->
      when (event) {
        Lifecycle.Event.ON_START -> start()
        Lifecycle.Event.ON_STOP -> {
          // Nothing plays while Myra is in the background, so no timer keeps running.
          viewing.sleepTimer.cancel()
          viewing.stillWatching.reset()
          closePlayer()
        }
        else -> Unit
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose {
      lifecycleOwner.lifecycle.removeObserver(observer)
      closePlayer()
    }
  }

  val holding by rememberUpdatedState(onHoldingMedia)
  val holds = controller != null
  DisposableEffect(holds) {
    if (holds) holding(true)
    onDispose { if (holds) holding(false) }
  }

  val active = controller
  val duration = active?.durationMs ?: current.durationHintMs ?: 0
  val ended = active?.ended == true
  val playing = active?.isPlaying == true
  val message = notice ?: active?.errorMessage
  // Derived, so the position clock redraws the seek bar and not the whole screen.
  val creditsStart = current.creditsStartMs
  val inUpNextWindow by remember(active, creditsStart) {
    derivedStateOf {
      active != null && UpNext.inWindow(active.positionMs, active.durationMs, creditsStart)
    }
  }
  val tracks by (active?.tracks ?: remember { kotlinx.coroutines.flow.MutableStateFlow(com.mehedee.myra.tv.player.tracks.TrackList.EMPTY) }).collectAsState()
  // "Still watching?" waits for the end of the episode: it never stops a scene.
  // A marked scene after the credits comes first: Skip Credits holds the card back until that scene.
  val upNextHeld by remember(active, current) {
    derivedStateOf {
      active != null && Skip.holdsUpNext(active.positionMs, active.durationMs, current.creditsStartMs, current.chapterMarks)
    }
  }
  val betweenEpisodes = next != null && active != null && !upNextCancelled && message == null &&
    overlay.sheet == null && ((inUpNextWindow && !upNextHeld) || ended)
  val showStillWatching = betweenEpisodes && stillWatching == StillWatchingState.PROMPT
  val showUpNext = betweenEpisodes && !showStillWatching
  // Skip Intro or Skip Credits: focused at once, hidden after 8 s, brought back by showing the controls.
  val offer by remember(active, current) {
    derivedStateOf {
      if (active == null) null
      else Skip.offer(
        active.positionMs, active.durationMs, current.introRange, current.creditsStartMs, current.chapterMarks,
      )
    }
  }
  val skipState = rememberSkipState(offer)
  val skipBlocked = showUpNext || showStillWatching || message != null
  val showSkip = skipState.visible(offer, blocked = skipBlocked)
  var countdownHeld by remember(showUpNext) { mutableStateOf(!preferences.autoplayNext) }
  // Each marked part is skipped once, so that a viewer who seeks back into it can watch it.
  val autoSkipped = remember(current.url) { HashSet<String>() }
  LaunchedEffect(offer?.key, playing) {
    val part = offer ?: return@LaunchedEffect
    if (!preferences.autoSkip || !playing || skipBlocked || overlay.sheet != null || !autoSkipped.add(part.key)) return@LaunchedEffect
    controller?.seekTo(part.targetMs)
    Toast.makeText(context, if (part.kind == SkipKind.INTRO) "Skipped the intro" else "Skipped the credits", Toast.LENGTH_SHORT).show()
  }

  LaunchedEffect(active) {
    while (active != null) {
      active.update()
      if (viewing.sleepTimer.tick()) active.pause()
      // Only marks the prompt as due; it shows between episodes.
      if (active.isPlaying) viewing.stillWatching.tick()
      delay(500)
    }
  }
  LaunchedEffect(current.url) { viewing.sleepTimer.onItemChanged(current.url) }
  LaunchedEffect(ended) {
    if (ended && viewing.sleepTimer.onItemEnded(current.url)) stoppedBySleep = true
  }
  LaunchedEffect(
    overlay.interaction, overlay.visible, overlay.sheet, overlay.zone, scrubMs, active?.wantsToPlay, active?.isBuffering,
  ) {
    if (overlay.visible && overlay.sheet == null && scrubMs == null &&
      active?.wantsToPlay == true && !active.isBuffering
    ) {
      // The buttons wait longer: somebody is reading them.
      delay(if (overlay.zone == Zone.BUTTONS) 8_000 else 3_000)
      overlay.visible = false
      overlay.zone = Zone.SEEK
    }
  }
  LaunchedEffect(inUpNextWindow) {
    if (!inUpNextWindow) upNextElapsed = 0
  }
  LaunchedEffect(showUpNext, countdownHeld) {
    if (!showUpNext || countdownHeld) return@LaunchedEffect
    while (upNextElapsed < UpNext.COUNTDOWN_MS) {
      delay(100)
      // A timer that paused playback is not answered yet: nobody is watching.
      if (viewing.sleepTimer.state.value is SleepTimerState.Fired) continue
      if (controller?.isPlaying == true || controller?.ended == true) upNextElapsed += 100
    }
    playNext(countdownFinished = true)
  }
  LaunchedEffect(ended, upNextCancelled) {
    if (ended && (next == null || upNextCancelled)) exit()
  }

  val keepOn = playing || (active?.wantsToPlay == true && active.isBuffering)
  DisposableEffect(keepOn) {
    view.keepScreenOn = keepOn
    onDispose { view.keepScreenOn = false }
  }

  val skip = remember { FocusRequester() }
  val upNext = remember { FocusRequester() }
  val still = remember { FocusRequester() }
  val dialog = remember { FocusRequester() }
  LaunchedEffect(overlay, overlay.sheet, overlay.zone, overlay.visible, showUpNext, showStillWatching, showSkip, message) {
    withFrameNanos {} // Wait until the target is placed.
    val target = when {
      message != null -> dialog
      showStillWatching -> still
      // A menu places its own focus when it opens.
      overlay.sheet != null -> return@LaunchedEffect
      showUpNext -> upNext
      // The quick buttons keep focus when they are in use; otherwise a visible skip button has it.
      overlay.visible && overlay.zone == Zone.BUTTONS -> overlay.focusTarget() ?: overlay.root
      showSkip -> skip
      else -> overlay.focusTarget() ?: overlay.root
    }
    runCatching { target.requestFocus() }
  }

  fun show() {
    overlay.show()
    // Showing the controls brings a hidden skip button back and starts its 8 s again.
    skipState.reveal()
  }

  fun scrub(direction: Int, repeat: Int) {
    val player = controller ?: return
    if (scrubFromMs == null) scrubFromMs = player.positionMs
    scrubMs = Seek.target(scrubMs ?: player.positionMs, direction, repeat, player.durationMs)
    show()
  }

  fun commitScrub() {
    scrubMs?.let { controller?.seekTo(it) }
    scrubMs = null
    scrubFromMs = null
    show()
  }

  /** One press closes what is open or hides the controls; otherwise it leaves. See [PlayerBack]. */
  fun back() {
    val step = PlayerBack.step(
      error = message != null,
      // "Stop here": nothing plays on without an answer.
      stillWatching = showStillWatching,
      upNext = showUpNext,
      versionsOpen = overlay.versionsOpen,
      sheetOpen = overlay.sheet != null,
      scrubbing = scrubMs != null,
      skipShown = showSkip,
      controlsShown = overlay.visible && controller != null,
    )
    when (step) {
      BackStep.CANCEL_UP_NEXT -> upNextCancelled = true
      BackStep.CLOSE_VERSIONS, BackStep.CLOSE_SHEET -> overlay.back()
      // Back while the remote holds a seek: stay at the old place.
      BackStep.CANCEL_SCRUB -> { scrubMs = null; scrubFromMs = null }
      BackStep.HIDE_SKIP -> skipState.hide()
      BackStep.HIDE_CONTROLS -> overlay.back()
      BackStep.EXIT -> exit()
    }
  }

  var backDown by remember { mutableStateOf(false) }
  fun onKey(event: KeyEvent): Boolean {
    if (event.action == KeyEvent.ACTION_DOWN) {
      viewing.sleepTimer.dismiss()
      // A key press means somebody watches, so the count starts again. The prompt itself is
      // answered with its two buttons.
      if (!showStillWatching) viewing.stillWatching.onKeyPress()
    }
    // Taken before Compose, which otherwise spends presses on moving focus out of nested groups.
    if (event.keyCode == KeyEvent.KEYCODE_BACK) {
      if (event.action == KeyEvent.ACTION_DOWN) backDown = true
      else if (backDown) {
        backDown = false
        if (!event.isCanceled) back()
      }
      return true
    }
    val player = controller ?: return false
    if (message != null) return false
    val code = event.keyCode
    val down = event.action == KeyEvent.ACTION_DOWN
    val press = down && event.repeatCount == 0

    when (code) {
      KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> if (press) { player.togglePlay(); show() }
      KeyEvent.KEYCODE_MEDIA_PLAY -> if (press) { player.play(); show() }
      KeyEvent.KEYCODE_MEDIA_PAUSE -> if (press) { player.pause(); show() }
      KeyEvent.KEYCODE_MEDIA_STOP -> if (press) exit()
      KeyEvent.KEYCODE_MEDIA_NEXT -> if (press) playNext()
      KeyEvent.KEYCODE_MEDIA_PREVIOUS -> if (press) playPrevious()
      KeyEvent.KEYCODE_MEDIA_REWIND -> if (down) scrub(-1, event.repeatCount) else commitScrub()
      KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> if (down) scrub(1, event.repeatCount) else commitScrub()
      else -> {
        // A menu, the quick buttons and the prompt move their own focus.
        if (showStillWatching || overlay.sheet != null) return false
        if (showUpNext) {
          if (code in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT) {
            if (down) countdownHeld = true
            return code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN
          }
          return false
        }
        val inButtons = overlay.visible && overlay.zone == Zone.BUTTONS
        when (code) {
          // In the quick buttons the arrows and OK belong to the focused button.
          KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
            if (inButtons) return false
            val direction = if (code == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1
            if (down) scrub(direction, event.repeatCount) else commitScrub()
          }
          KeyEvent.KEYCODE_DPAD_DOWN -> if (press) overlay.down()
          KeyEvent.KEYCODE_DPAD_UP -> if (press) {
            if (inButtons) overlay.up() else show()
          }
          KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
            // A visible skip button, Up Next or a quick button takes OK itself. Play/Pause above always pauses.
            if (showSkip || inButtons) return false
            if (press) { player.togglePlay(); show() }
          }
          else -> return false
        }
      }
    }
    return true
  }

  // For Back that arrives without a key event, or while nothing here has focus.
  BackHandler(onBack = ::back)

  PlayerTheme {
    Box(
      modifier
        .fillMaxSize()
        .background(Color.Black)
        .onPreviewKeyEvent { onKey(it.nativeKeyEvent) }
        .focusRequester(overlay.root)
        .focusable(),
    ) {
      AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = {
          ShapedPlayerView(it).apply {
            useController = false
            isFocusable = false
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
          }
        },
        update = {
          it.player = controller?.player
          it.subtitleView?.applyStyle(subtitleStyle)
          it.shape = viewing.picture.ratio
          it.resizeMode = when (viewing.picture) {
            PictureMode.FIT, PictureMode.WIDE, PictureMode.CLASSIC -> AspectRatioFrameLayout.RESIZE_MODE_FIT
            PictureMode.FILL -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            PictureMode.STRETCH -> AspectRatioFrameLayout.RESIZE_MODE_FILL
          }
        },
        onRelease = { it.player = null },
      )

      if (overlay.visible && !showUpNext && !showStillWatching && message == null) {
        val position = scrubMs ?: active?.positionMs ?: resumeMs
        ControlsOverlay(
          request = current,
          positionMs = position,
          durationMs = duration,
          speed = active?.speed ?: 1f,
          paused = active?.wantsToPlay == false,
          scrub = scrubMs?.let { Scrub(scrubFromMs ?: it, it) },
          state = overlay,
          actions = BarActions(
            previous = ::playPrevious,
            seekBy = { step -> controller?.let { it.seekTo((it.positionMs + step).coerceIn(0, it.durationMs.takeIf { end -> end > 0 } ?: Long.MAX_VALUE)) } },
            togglePlay = { controller?.togglePlay() },
            next = if (next == null) null else ({ playNext() }),
          ),
        )
      }
      if (showStillWatching && next != null) {
        val episode = Regex("""^S\d+\s*(?:·\s*)?E\d+""", RegexOption.IGNORE_CASE)
          .find(next.request.subtitle.orEmpty())?.value
        StillWatchingPrompt(
          title = current.title,
          nextLine = episode ?: next.title,
          episodes = viewing.stillWatching.autoPlayedEpisodes,
          focusRequester = still,
          onKeep = { viewing.stillWatching.onKeyPress(); playNext() },
          onStop = ::exit,
        )
      }
      if (active?.isBuffering == true && message == null) {
        Text("Loading…", color = Color.White, modifier = Modifier.align(Alignment.Center))
      }
      SkipHost(
        state = skipState,
        offer = offer,
        blocked = skipBlocked,
        focusBlocked = overlay.sheet != null || (overlay.visible && overlay.zone == Zone.BUTTONS),
        focusRequester = skip,
        onSkip = { target -> controller?.seekTo(target.targetMs); show() },
      )
      if (showUpNext) {
        UpNextCard(
          current = current,
          next = next,
          suspended = countdownHeld || (!playing && !ended),
          secondsLeft = UpNext.secondsLeft(upNextElapsed),
          focusRequester = upNext,
          onPlayNow = { playNext() },
          onCancel = { upNextCancelled = true },
          tracksLine = NextTracks.line(viewing.trackChoices.current, languages, tracks),
          waits = !preferences.autoplayNext,
        )
      }
      if (overlay.sheet != null && active != null && message == null && !showStillWatching) {
        SheetHost(
          state = overlay,
          request = current,
          tracks = tracks,
          remembered = viewing.trackChoices.current,
          languages = languages,
          delayMs = active.subtitleOffsetMs,
          style = subtitleStyle,
          speed = active.speed,
          sleep = sleepState,
          lastSleep = lastSleep,
          positionMs = active.positionMs,
          durationMs = duration,
          nowMs = System.currentTimeMillis(),
          actions = SheetActions(
            onSelect = active::select,
            onSubtitlesOff = active::selectSubtitlesOff,
            onLanguages = { languages = it; onLanguagesChange(it) },
            onDelay = active::changeSubtitleOffset,
            onStyle = viewing::updateSubtitleStyle,
            onSpeed = { viewing.speed = it; active.changeSpeed(it) },
            onSleep = { option ->
              if (option == null) viewing.sleepTimer.cancel() else viewing.sleepTimer.start(option, current.url)
              if (option != null) lastSleep = option
            },
            onSeek = { active.seekTo(it) },
            onPicture = { viewing.picture = it },
            onMarkers = { intro, credits, whole ->
              val edit = MarkerEdit(current.url, intro, credits, duration, whole)
              // The part the viewer just marked is not skipped under them.
              Skip.offer(active.positionMs, duration, intro, credits, emptyList())?.let { autoSkipped.add(it.key) }
              markerEdits = markerEdits + (current.url to edit)
              if (whole) seriesEdit = edit
              onMarkersChange(edit)
            },
          ),
          picture = viewing.picture,
          info = info,
          infoContext = InfoContext(
            request = current,
            positionMs = active.positionMs,
            onSwitchVersion = { version ->
              overlay.closeSheet()
              if (version.url != current.url) onSwitchVersion(version, active.result().positionMs)
            },
            onPlayInVlc = {
              overlay.closeSheet()
              if (!openInVlc()) Toast.makeText(context, VLC_MISSING, Toast.LENGTH_LONG).show()
            },
            close = overlay::closeSheet,
            facts = { active.playbackFacts(context) },
            vlcInstalled = vlc.isInstalled,
            onReconnect = { active.retry() },
            versionsOpen = overlay.versionsOpen,
            setVersionsOpen = { overlay.versionsOpen = it },
          ),
        )
      }
      if (message != null) {
        MessagePanel(
          message = message,
          focusRequester = dialog,
          onRetry = if (notice == null) ({ controller?.retry() ?: Unit }) else null,
          onPlayInVlc = if (notice == null && vlc.isInstalled) ({ openInVlc(); Unit }) else null,
          onExit = ::exit,
          modifier = Modifier.align(Alignment.Center),
        )
      }
    }
  }
}

/** A player whose picture can be held to one [shape], for files that carry a wrong one. */
private class ShapedPlayerView(context: android.content.Context) : PlayerView(context) {
  private var frame: AspectRatioFrameLayout? = null
  private var own = 0f
  var shape: Float? = null
    set(value) {
      field = value
      frame?.setAspectRatio(value ?: own)
    }

  override fun onContentAspectRatioChanged(contentFrame: AspectRatioFrameLayout?, aspectRatio: Float) {
    frame = contentFrame
    own = aspectRatio
    super.onContentAspectRatioChanged(contentFrame, if (aspectRatio > 0) shape ?: aspectRatio else aspectRatio)
  }
}
