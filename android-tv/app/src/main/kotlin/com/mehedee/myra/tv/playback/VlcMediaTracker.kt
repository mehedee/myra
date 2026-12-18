package com.mehedee.myra.tv.playback

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock
import androidx.core.app.NotificationManagerCompat
import com.mehedee.myra.tv.player.vlc.VLC_PACKAGE
import com.mehedee.myra.tv.player.vlc.VlcSessionRecorder

/** Follows VLC's progress while Myra waits for it. Needs notification access; without it nothing is followed. */
internal interface VlcWatch {
  fun start(pending: PendingVlc)
  /** Stops following and returns the last position, or null when there is none. */
  fun stop(): com.mehedee.myra.tv.player.vlc.VlcSnapshot?

  object None : VlcWatch {
    override fun start(pending: PendingVlc) = Unit
    override fun stop() = null
  }
}

/** The notification access that Android requires before an app may read another app's media session. */
internal object VlcAccess {
  fun component(context: Context) = ComponentName(context, MyraMediaListener::class.java)

  fun isGranted(context: Context): Boolean = context.packageName in NotificationManagerCompat.getEnabledListenerPackages(context)

  /** For a TV whose Settings has no notification access screen. */
  fun adbCommand(context: Context): String =
    "adb shell cmd notification allow_listener ${component(context).flattenToString()}"
}

/**
 * Reads VLC's MediaSession. The pending item is stored with each new position, so a Myra process
 * that Android stopped while VLC played still finds it.
 */
internal class VlcMediaTracker(
  private val context: Context,
  private val store: PendingVlcStore,
  private val elapsed: () -> Long = SystemClock::elapsedRealtime,
) : VlcWatch {
  private var recorder: VlcSessionRecorder? = null
  private var controller: MediaController? = null
  private val manager get() = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
  private val component get() = VlcAccess.component(context)

  private val sessions = MediaSessionManager.OnActiveSessionsChangedListener { adopt(it.orEmpty()) }

  private val callback = object : MediaController.Callback() {
    override fun onPlaybackStateChanged(state: PlaybackState?) = apply(state)
    override fun onMetadataChanged(metadata: MediaMetadata?) = apply(metadata)
    override fun onSessionDestroyed() = apply(PlaybackState.Builder().setState(PlaybackState.STATE_STOPPED, 0, 0f).build())
  }

  /** After a new process or a listener reconnect: follows VLC unless it already does. */
  @Synchronized
  fun resume(pending: PendingVlc) {
    if (recorder == null) start(pending)
  }

  @Synchronized
  override fun start(pending: PendingVlc) {
    stop(clear = false)
    recorder = VlcSessionRecorder(pending.title, pending.url, pending.launchedAt, pending.snapshot)
    if (!VlcAccess.isGranted(context)) return
    try {
      manager.addOnActiveSessionsChangedListener(sessions, component)
      adopt(manager.getActiveSessions(component))
    } catch (_: SecurityException) {
      // Access was withdrawn meanwhile.
    }
  }

  @Synchronized
  private fun adopt(active: List<MediaController>) {
    val vlc = active.firstOrNull { it.packageName == VLC_PACKAGE }
    if (vlc?.sessionToken == controller?.sessionToken) return
    controller?.unregisterCallback(callback)
    controller = vlc
    vlc ?: return
    vlc.registerCallback(callback)
    apply(vlc.metadata)
    apply(vlc.playbackState)
  }

  @Synchronized
  private fun apply(metadata: MediaMetadata?) {
    metadata ?: return
    recorder?.onMetadata(
      metadata.getString(MediaMetadata.METADATA_KEY_TITLE) ?: metadata.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE),
      metadata.getString(MediaMetadata.METADATA_KEY_MEDIA_URI),
      metadata.getLong(MediaMetadata.METADATA_KEY_DURATION),
    )
    persist()
  }

  @Synchronized
  private fun apply(state: PlaybackState?) {
    state ?: return
    recorder?.onState(state.state, state.position, state.playbackSpeed, state.lastPositionUpdateTime, elapsed())
    persist()
  }

  private fun persist() {
    recorder?.snapshot()?.let(store::saveSnapshot)
  }

  override fun stop() = stop(clear = true)

  @Synchronized
  private fun stop(clear: Boolean): com.mehedee.myra.tv.player.vlc.VlcSnapshot? {
    val last = recorder?.snapshot()
    controller?.unregisterCallback(callback)
    controller = null
    try {
      manager.removeOnActiveSessionsChangedListener(sessions)
    } catch (_: RuntimeException) {
    }
    if (clear) recorder = null
    return last
  }
}
