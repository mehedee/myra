@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.mehedee.myra.tv.player.engine

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.session.MediaSession
import com.mehedee.myra.tv.player.ResumeAction
import com.mehedee.myra.tv.player.ResumeGuard
import com.mehedee.myra.tv.player.ResumeOutcome
import com.mehedee.myra.tv.player.PlaybackRequest
import com.mehedee.myra.tv.player.PlaybackResult
import com.mehedee.myra.tv.player.PlayerPreferences
import com.mehedee.myra.tv.player.PlayerTime
import com.mehedee.myra.tv.player.Seek
import com.mehedee.myra.tv.player.vlc.VlcHandoff
import java.util.UUID

private const val SUBTITLE_DEBOUNCE_MS = 400L

internal data class TrackChoice(val label: String, val selected: Boolean, val select: () -> Unit)

/** Owns one ExoPlayer for one item. All calls run on the main thread. */
internal class PlayerController(
  context: Context,
  val request: PlaybackRequest,
  private val preferences: PlayerPreferences,
  startPositionMs: Long,
  playWhenReady: Boolean,
  /** VLC can play what Media3 cannot. */
  private val onHandOff: () -> Unit,
  /** Any seek, also one from the media session. */
  private val onSeek: (positionMs: Long) -> Unit = {},
  /** Whether VLC can take over. Read when a resume fails. */
  private val vlcInstalled: () -> Boolean = { false },
  /** A short message that does not block playback. */
  private val onNotice: (String) -> Unit = {},
) {
  private val offset = SubtitleOffset()
  val player = PlayerEngineFactory.create(context, request, offset)
  private val session = MediaSession.Builder(context, player).setId(UUID.randomUUID().toString()).build()
  private var withSubtitles = true
  private var tunneling = true
  private var released = false
  private val main = Handler(Looper.getMainLooper())
  private var handOffRequested = false
  /** The start position that the next ready state must confirm; null when nothing is pending. */
  private var resumeCheckMs: Long? = startPositionMs
  /** Set when the start position was ignored. The saved position stays what it was. */
  private var resumeFailedAt: Long? = null
  private var firstReadyMs: Long? = null
  private var progressed = false
  /** The user moved the position on purpose after a failed resume, so a low position is real. */
  private var userSeeked = false
  /** The position of the controller's own seek to 0, so it does not count as a user seek. */
  private var ownSeekMs: Long? = null

  /** Posted, because the hand-off releases the player and this runs inside a player callback. */
  private fun requestHandOff() {
    if (handOffRequested) return
    handOffRequested = true
    main.post { if (!released) onHandOff() }
  }

  var positionMs by mutableLongStateOf(startPositionMs)
    private set
  var durationMs by mutableLongStateOf(request.durationHintMs ?: 0)
    private set
  var isPlaying by mutableStateOf(false)
    private set
  var wantsToPlay by mutableStateOf(playWhenReady)
    private set
  var isBuffering by mutableStateOf(true)
    private set
  var ended by mutableStateOf(false)
    private set
  var errorMessage by mutableStateOf<String?>(null)
    private set
  var tracksVersion by mutableIntStateOf(0)
    private set
  var speed by mutableFloatStateOf(1f)
    private set
  var subtitleOffsetMs by mutableLongStateOf(0)
    private set

  private val listener = object : Player.Listener {
    override fun onIsPlayingChanged(playing: Boolean) {
      isPlaying = playing
    }

    override fun onPlayWhenReadyChanged(ready: Boolean, reason: Int) {
      wantsToPlay = ready
    }

    override fun onPlaybackStateChanged(state: Int) {
      isBuffering = state == Player.STATE_BUFFERING
      ended = state == Player.STATE_ENDED
      if (state == Player.STATE_READY) onFirstReady()
      update()
    }

    override fun onPositionDiscontinuity(
      oldPosition: Player.PositionInfo,
      newPosition: Player.PositionInfo,
      reason: Int,
    ) {
      if (reason == Player.DISCONTINUITY_REASON_SEEK) {
        val own = ownSeekMs?.let { it == newPosition.positionMs } == true
        if (own) ownSeekMs = null
        // A big jump that the player did not make itself. Subtitle resync nudges stay under 1 s.
        if (!own && kotlin.math.abs(newPosition.positionMs - oldPosition.positionMs) > 1_000) userSeeked = true
        // Progress counts from the new place, so a rewind that then plays still saves.
        if (firstReadyMs != null) firstReadyMs = newPosition.positionMs
        onSeek(newPosition.positionMs)
      }
    }

    override fun onTracksChanged(tracks: Tracks) {
      tracksVersion++
      val unplayable = VlcHandoff.hasUnplayableTracks(
        hasAudio = tracks.containsType(C.TRACK_TYPE_AUDIO),
        audioSupported = tracks.isTypeSupported(C.TRACK_TYPE_AUDIO, true),
        hasVideo = tracks.containsType(C.TRACK_TYPE_VIDEO),
        videoSupported = tracks.isTypeSupported(C.TRACK_TYPE_VIDEO, true),
      )
      if (unplayable && preferences.autoSwitchToVlc) requestHandOff()
    }

    override fun onPlayerError(error: PlaybackException) = recover(error)
  }

  init {
    applyTunneling()
    player.addListener(listener)
    player.setMediaItem(PlayerEngineFactory.mediaItem(request, withSubtitles), startPositionMs)
    player.playWhenReady = playWhenReady
    player.prepare()
  }

  /** After a prepare, the file must have honoured the start position. See [ResumeGuard]. */
  private fun onFirstReady() {
    val wanted = resumeCheckMs ?: return
    resumeCheckMs = null
    val seekable = player.isCurrentMediaItemSeekable
    val position = player.currentPosition
    firstReadyMs = position
    Log.i(
      "MyraResume",
      "ready: seekable=$seekable container=${player.videoFormat?.containerMimeType} " +
        "start=${wanted}ms position=${position}ms",
    )
    when (ResumeGuard.check(wanted, seekable, position, vlcInstalled(), preferences.autoSwitchToVlc)) {
      ResumeAction.NONE -> Unit
      ResumeAction.HAND_OFF_TO_VLC -> {
        resumeFailedAt = wanted
        player.pause()
        requestHandOff()
      }
      ResumeAction.PLAY_FROM_START -> {
        resumeFailedAt = wanted
        onNotice(ResumeGuard.CANNOT_RESUME)
        // The file ignored the start, so make "from the start" true instead of wherever it landed.
        ownSeekMs = 0
        player.seekTo(0)
      }
    }
  }

  private fun recover(error: PlaybackException) {
    val code = error.errorCode
    player.currentPosition.takeIf { it > 0 }?.let { positionMs = it }
    when {
      // Some TVs fail in tunnelled mode on files that they play normally.
      tunneling && VlcHandoff.isFormatError(code) -> {
        tunneling = false
        applyTunneling()
        restart(withSubtitles)
      }
      VlcHandoff.shouldHandOff(code, preferences.autoSwitchToVlc) -> requestHandOff()
      // A broken sidecar subtitle must not stop the video.
      withSubtitles && request.externalSubtitleUrls.isNotEmpty() && code / 1000 == 2 -> {
        withSubtitles = false
        restart(false)
      }
      else -> errorMessage = if (VlcHandoff.isFormatError(code)) {
        "The Myra player cannot play this format."
      } else {
        "Playback failed (${error.errorCodeName})."
      }
    }
  }

  private fun restart(subtitles: Boolean) {
    val position = player.currentPosition.takeIf { it > 0 } ?: positionMs
    if (resumeFailedAt == null) resumeCheckMs = position
    player.setMediaItem(PlayerEngineFactory.mediaItem(request, subtitles), position)
    player.prepare()
  }

  fun retry() {
    errorMessage = null
    withSubtitles = true
    restart(true)
    player.play()
  }

  /** Tunnelled output cannot change speed, so it is on at normal speed only. */
  private fun applyTunneling() {
    player.trackSelectionParameters = (player.trackSelectionParameters as androidx.media3.exoplayer.trackselection.DefaultTrackSelector.Parameters)
      .buildUpon()
      .setTunnelingEnabled(tunneling && speed == 1f)
      .build()
  }

  fun update() {
    if (released) return
    // An idle player after an error reports 0; keep the last good position.
    if (player.playbackState != Player.STATE_IDLE) positionMs = player.currentPosition.coerceAtLeast(0)
    firstReadyMs?.let { if (positionMs > it + 1_000) progressed = true }
    player.duration.takeIf { it != C.TIME_UNSET && it > 0 }?.let { durationMs = it }
  }

  fun togglePlay() {
    if (player.playWhenReady && !ended) pause() else play()
  }

  fun play() {
    if (ended) player.seekTo(0)
    player.play()
  }

  fun pause() = player.pause()

  fun seekTo(ms: Long) {
    userSeeked = true
    player.seekTo(ms)
    positionMs = ms
  }

  fun changeSpeed(value: Float) {
    speed = value
    applyTunneling()
    player.setPlaybackSpeed(value)
  }

  /** Applied after a pause in the presses, so repeated steps do not stutter the playback. */
  fun changeSubtitleOffset(ms: Long) {
    subtitleOffsetMs = ms.coerceIn(-60_000, 60_000)
    main.removeCallbacks(applySubtitleOffset)
    main.postDelayed(applySubtitleOffset, SUBTITLE_DEBOUNCE_MS)
  }

  /** The seek clears the cue on screen and makes the text renderer read again. */
  private val applySubtitleOffset = Runnable {
    val us = subtitleOffsetMs * 1000
    if (released || offset.us == us) return@Runnable
    offset.us = us
    if (!ended && player.currentTracks.isTypeSelected(C.TRACK_TYPE_TEXT)) {
      player.seekTo(Seek.resyncTarget(player.currentPosition, durationMs))
    }
  }

  fun audioChoices(): List<TrackChoice> = choices(C.TRACK_TYPE_AUDIO)

  fun subtitleChoices(): List<TrackChoice> {
    val tracks = choices(C.TRACK_TYPE_TEXT)
    val off = C.TRACK_TYPE_TEXT in player.trackSelectionParameters.disabledTrackTypes ||
      tracks.none { it.selected }
    val none = TrackChoice("Off", off) {
      player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
        .build()
    }
    return listOf(none) + tracks.map { if (off) it.copy(selected = false) else it }
  }

  private fun choices(type: Int): List<TrackChoice> {
    var number = 0
    return player.currentTracks.groups.filter { it.type == type }.flatMap { group ->
      (0 until group.length).filter { group.isTrackSupported(it, true) }.map { index ->
        number++
        TrackChoice(label(group.getTrackFormat(index), number), group.isTrackSelected(index)) {
          player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(type, false)
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, index))
            .build()
        }
      }
    }
  }

  private fun label(format: Format, number: Int): String {
    val language = format.language?.takeIf { it != "und" }
      ?.let { java.util.Locale.forLanguageTag(it).displayLanguage }
    val codec = format.sampleMimeType?.substringAfter('/')?.removePrefix("x-")?.uppercase()
      ?.takeIf { format.sampleMimeType?.startsWith("audio/") == true }
    val channels = format.channelCount.takeIf { it > 0 }?.let { "$it ch" }
    return listOfNotNull(format.label, language, codec, channels)
      .filter { it.isNotBlank() }
      .distinct()
      .joinToString(" · ")
      .ifEmpty { "Track $number" }
  }

  fun result(playedNext: Boolean = false, countdownFinished: Boolean = false): PlaybackResult {
    update()
    val completed = PlayerTime.marksCompleted(positionMs, durationMs, ended, countdownFinished)
    // After a failed resume the old position stays, unless the title was finished or the user seeked.
    return ResumeOutcome.result(
      request.url, resumeFailedAt, userSeeked, positionMs, durationMs, completed, playedNext, progressed,
    )
  }

  fun release() {
    if (released) return
    released = true
    main.removeCallbacks(applySubtitleOffset)
    player.removeListener(listener)
    session.release()
    player.release()
  }
}
