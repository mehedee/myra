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
  private var follow: Follow? = null
  /** True while the sessions listener is registered. A revoked or stopped tracker ignores queued callbacks. */
  private var listening = false
  private val manager get() = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
  private val component get() = VlcAccess.component(context)

  private val sessions = MediaSessionManager.OnActiveSessionsChangedListener { adopt(it.orEmpty()) }

  /** The callbacks of one controller. After [detach] or a switch to another controller it does nothing. */
  private inner class Follow(val source: MediaController) : MediaController.Callback() {
    private fun live() = listening && follow === this
    override fun onPlaybackStateChanged(state: PlaybackState?) = synchronized(this@VlcMediaTracker) { if (live()) apply(state) else Unit }
    override fun onMetadataChanged(metadata: MediaMetadata?) = synchronized(this@VlcMediaTracker) { if (live()) apply(metadata) else Unit }
    override fun onSessionDestroyed() = synchronized(this@VlcMediaTracker) {
      if (live()) {
        recorder?.onSessionGone(elapsed())
        persist()
        detachController()
      }
    }
  }

  /**
   * After a new process or a listener reconnect: follows VLC unless it already does. Also starts
   * following when access was granted after the launch, which found a recorder without a listener.
   */
  @Synchronized
  fun resume(pending: PendingVlc) {
    if (recorder == null) start(pending) else if (!listening) attach()
  }

  @Synchronized
  override fun start(pending: PendingVlc) {
    stop(clear = false)
    recorder = VlcSessionRecorder(pending.title, pending.url, pending.launchedAt, pending.snapshot, pending.subtitle)
    attach()
    // A stored position that VLC may have kept playing after: unless a live session shows it, it stands still.
    if (controller == null && pending.snapshot?.playing == true) {
      recorder?.onSessionLost()
      persist()
    }
  }

  @Synchronized
  private fun attach() {
    if (!VlcAccess.isGranted(context)) return
    try {
      listening = true
      manager.addOnActiveSessionsChangedListener(sessions, component)
      adopt(manager.getActiveSessions(component))
    } catch (_: SecurityException) {
      // Access was withdrawn meanwhile.
      revoke()
    }
  }

  /** Notification access ended: stop listening, and freeze a running position where it was last seen. */
  @Synchronized
  fun onAccessRevoked() {
    if (!listening && controller == null) return
    recorder?.onSessionGone(elapsed())
    persist()
    revoke()
  }

  @Synchronized
  private fun revoke() {
    detachController()
    removeSessionsListener()
    listening = false
  }

  @Synchronized
  private fun detachController() {
    follow?.let { runCatching { controller?.unregisterCallback(it) } }
    follow = null
    controller = null
  }

  private fun removeSessionsListener() {
    try {
      manager.removeOnActiveSessionsChangedListener(sessions)
    } catch (_: RuntimeException) {
    }
  }

  @Synchronized
  private fun adopt(active: List<MediaController>) {
    if (!listening) return
    val vlc = active.firstOrNull { it.packageName == VLC_PACKAGE }
    if (vlc?.sessionToken == controller?.sessionToken) return
    val had = controller != null
    detachController()
    if (vlc == null) {
      // VLC's session vanished without a last state: the position stops at this moment.
      if (had) {
        recorder?.onSessionGone(elapsed())
        persist()
      }
      return
    }
    controller = vlc
    val callback = Follow(vlc)
    follow = callback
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
      elapsed(),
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
    if (listening) {
      // A session that went away without a callback: look once more before the position is read.
      try {
        adopt(manager.getActiveSessions(component))
      } catch (_: RuntimeException) {
      }
    }
    val last = recorder?.snapshot()
    revoke()
    if (clear) recorder = null
    return last
  }
}
