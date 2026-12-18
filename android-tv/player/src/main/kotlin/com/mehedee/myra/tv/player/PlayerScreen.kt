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
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.ui.PlayerView
import androidx.tv.material3.Text
import com.mehedee.myra.tv.player.engine.PlayerController
import com.mehedee.myra.tv.player.subtitles.applyStyle
import com.mehedee.myra.tv.player.viewing.SleepTimerState
import com.mehedee.myra.tv.player.viewing.StillWatchingState
import com.mehedee.myra.tv.player.viewing.ViewingSession
import com.mehedee.myra.tv.player.ui.ControlsOverlay
import com.mehedee.myra.tv.player.ui.MessagePanel
import com.mehedee.myra.tv.player.ui.OptionsPanel
import com.mehedee.myra.tv.player.ui.PlayerTheme
import com.mehedee.myra.tv.player.ui.SkipIntroButton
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
 * [onSwitchVersion] reports a choice on the Version tab. The caller then passes a new request
 * with that URL, starting at the given position.
 *
 * [viewing] holds what outlives one episode: the sleep timer, the "Still watching?" prompt, the
 * remembered track choices and the subtitle style. The caller keeps it for the whole session.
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
) {
  val context = LocalContext.current
  val view = LocalView.current
  val lifecycleOwner = LocalLifecycleOwner.current
  val report by rememberUpdatedState(onResult)
  val exitScreen by rememberUpdatedState(onExit)

  // How many "Up Next" steps this screen has taken from the first request.
  var depth by rememberSaveable(request.url) { mutableIntStateOf(0) }
  val current = remember(request, depth) {
    var item = request
    repeat(depth) { item = item.nextUp?.request ?: item }
    item
  }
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

  var controlsVisible by remember { mutableStateOf(true) }
  var panelOpen by remember(current.url) { mutableStateOf(false) }
  var interaction by remember { mutableIntStateOf(0) }
  var scrubMs by remember(current.url) { mutableStateOf<Long?>(null) }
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

  fun playNext(countdownFinished: Boolean = false) {
    if (next == null || controller == null) return
    if (countdownFinished) viewing.stillWatching.onAutoPlayed()
    closePlayer(playedNext = true, countdownFinished = countdownFinished)
    controlsVisible = true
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
          if (!UpNext.inWindow(target, duration, current.creditsStartMs)) {
            upNextCancelled = false
            upNextElapsed = 0
          }
        },
      )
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
  val showUpNext = next != null && active != null && !upNextCancelled && !panelOpen &&
    message == null && (inUpNextWindow || ended)
  val intro = current.introRange
  val inIntro by remember(active, intro) {
    derivedStateOf {
      intro != null && active != null && active.positionMs >= intro.first && active.positionMs < intro.last
    }
  }
  val showSkipIntro = inIntro && !showUpNext && message == null
  var skipFocused by remember(showSkipIntro) { mutableStateOf(false) }
  var countdownHeld by remember(showUpNext) { mutableStateOf(false) }

  LaunchedEffect(active) {
    while (active != null) {
      active.update()
      if (viewing.sleepTimer.tick()) active.pause()
      if (active.isPlaying && viewing.stillWatching.tick()) active.pause()
      delay(500)
    }
  }
  LaunchedEffect(current.url) { viewing.sleepTimer.onItemChanged(current.url) }
  LaunchedEffect(ended) {
    if (ended && viewing.sleepTimer.onItemEnded(current.url)) stoppedBySleep = true
  }
  LaunchedEffect(interaction, controlsVisible, panelOpen, scrubMs, active?.wantsToPlay, active?.isBuffering) {
    if (controlsVisible && !panelOpen && scrubMs == null &&
      active?.wantsToPlay == true && !active.isBuffering
    ) {
      delay(3_000)
      controlsVisible = false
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

  val root = remember { FocusRequester() }
  val skip = remember { FocusRequester() }
  val upNext = remember { FocusRequester() }
  val panel = remember { FocusRequester() }
  val dialog = remember { FocusRequester() }
  LaunchedEffect(panelOpen, showUpNext, skipFocused, message) {
    withFrameNanos {} // Wait until the target is placed.
    val target = when {
      message != null -> dialog
      panelOpen -> panel
      showUpNext -> upNext
      skipFocused -> skip
      else -> root
    }
    runCatching { target.requestFocus() }
  }

  fun show() {
    controlsVisible = true
    interaction++
  }

  fun scrub(direction: Int, repeat: Int) {
    val player = controller ?: return
    scrubMs = Seek.target(scrubMs ?: player.positionMs, direction, repeat, player.durationMs)
    show()
  }

  fun commitScrub() {
    scrubMs?.let { controller?.seekTo(it) }
    scrubMs = null
    show()
  }

  /** One press closes what is open or hides the controls; otherwise it leaves. */
  fun back() {
    when {
      message != null -> exit()
      showUpNext -> upNextCancelled = true
      panelOpen -> { panelOpen = false; show() }
      scrubMs != null -> scrubMs = null
      controlsVisible && controller != null -> controlsVisible = false
      else -> exit()
    }
  }

  var backDown by remember { mutableStateOf(false) }
  fun onKey(event: KeyEvent): Boolean {
    if (event.action == KeyEvent.ACTION_DOWN) {
      viewing.sleepTimer.dismiss()
      // Any key, Back too, answers "Still watching?" and resumes; it does nothing else.
      if (viewing.stillWatching.onKeyPress()) {
        controller?.play()
        return true
      }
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
      KeyEvent.KEYCODE_MEDIA_REWIND -> if (down) scrub(-1, event.repeatCount) else commitScrub()
      KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> if (down) scrub(1, event.repeatCount) else commitScrub()
      else -> {
        // The options panel moves its own focus.
        if (panelOpen) return false
        if (showUpNext) {
          if (code in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT) {
            if (down) countdownHeld = true
            return code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN
          }
          return false
        }
        when (code) {
          KeyEvent.KEYCODE_DPAD_LEFT -> if (down) scrub(-1, event.repeatCount) else commitScrub()
          KeyEvent.KEYCODE_DPAD_RIGHT -> if (down) scrub(1, event.repeatCount) else commitScrub()
          KeyEvent.KEYCODE_DPAD_DOWN -> if (press) {
            if (skipFocused) skipFocused = false else panelOpen = true
            show()
          }
          KeyEvent.KEYCODE_DPAD_UP -> if (press) { skipFocused = showSkipIntro; show() }
          KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
            // A focused Skip Intro or Up Next button takes OK itself.
            if (skipFocused) return false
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
        .focusRequester(root)
        .focusable(),
    ) {
      AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = {
          PlayerView(it).apply {
            useController = false
            isFocusable = false
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
          }
        },
        update = {
          it.player = controller?.player
          it.subtitleView?.applyStyle(subtitleStyle)
        },
        onRelease = { it.player = null },
      )

      if (controlsVisible && !showUpNext && message == null) {
        ControlsOverlay(
          request = current,
          positionMs = { scrubMs ?: active?.positionMs ?: resumeMs },
          durationMs = duration,
          speed = active?.speed ?: 1f,
          paused = active?.wantsToPlay == false,
          scrubbing = scrubMs != null,
        )
      }
      if (stillWatching == StillWatchingState.PROMPT && message == null) {
        // Plain text until the designed prompt replaces it.
        Text(
          "Still watching? Press any button to continue.",
          color = Color.White,
          modifier = Modifier.align(Alignment.Center),
        )
      }
      if (active?.isBuffering == true && message == null) {
        Text("Loading…", color = Color.White, modifier = Modifier.align(Alignment.Center))
      }
      if (showSkipIntro && intro != null) {
        SkipIntroButton(
          focusRequester = skip,
          onClick = { controller?.seekTo(intro.last); show() },
          modifier = Modifier.focusProperties { canFocus = !panelOpen },
        )
      }
      if (showUpNext) {
        UpNextCard(
          current = current,
          next = next,
          suspended = countdownHeld || (!playing && !ended),
          secondsLeft = UpNext.secondsLeft(upNextElapsed),
          focusRequester = upNext,
          onPlayNow = { playNext() },
          onCancel = { upNextCancelled = true },
        )
      }
      if (panelOpen && active != null && message == null) {
        OptionsPanel(
          controller = active,
          focusRequester = panel,
          versions = current.versions,
          currentUrl = current.url,
          onSwitchVersion = { version ->
            panelOpen = false
            if (version.url != current.url) onSwitchVersion(version, active.result().positionMs)
          },
          onPlayInVlc = {
            panelOpen = false
            if (!openInVlc()) Toast.makeText(context, VLC_MISSING, Toast.LENGTH_LONG).show()
          },
          onTransport = { panelOpen = false; show() },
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
