package com.mehedee.myra.tv

import android.app.Application
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.view.accessibility.CaptioningManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.getOrNull
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import coil3.SingletonImageLoader
import com.mehedee.myra.tv.data.MyraLibrary
import com.mehedee.myra.tv.data.PlaybackGate
import com.mehedee.myra.tv.data.check.ServerCheck
import com.mehedee.myra.tv.data.receive.ReceiverService
import com.mehedee.myra.tv.library.Receiving
import com.mehedee.myra.tv.library.TvLibrary
import com.mehedee.myra.tv.playback.PlaybackRecorder
import com.mehedee.myra.tv.playback.PreferencesVlcStore
import com.mehedee.myra.tv.playback.VlcMediaTracker
import com.mehedee.myra.tv.playback.WatchNextSink
import com.mehedee.myra.tv.playback.sink
import com.mehedee.myra.tv.player.subtitles.toSystemCaptions
import com.mehedee.myra.tv.player.watchnext.WatchNextPublisher
import com.mehedee.myra.tv.ui.components.myraImageLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class MyraApplication : Application() {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val data by lazy { MyraLibrary.get(this) }
  private val service by lazy { ReceiverService(this, data) }
  val library by lazy {
    TvLibrary(data, Receiving(service.receiver), systemCaptions = {
      runCatching { getSystemService(CaptioningManager::class.java)?.toSystemCaptions() }.getOrNull()
    })
  }

  internal val watchNext: WatchNextSink by lazy { WatchNextPublisher(this).sink() }
  internal val recorder by lazy { PlaybackRecorder(library, watchNext, scope) }

  /** Follows VLC's media session while a VLC run is pending. */
  internal val vlcTracker by lazy { vlcTrackerStarted = true; VlcMediaTracker(this, PreferencesVlcStore(this)) }
  private var vlcTrackerStarted = false

  /** The notification listener reconnected: follow VLC again when a run is pending. */
  fun resumeVlcTracking() {
    PreferencesVlcStore(this).peek()?.let(vlcTracker::resume)
  }

  /** Notification access ended: the tracker stops following and freezes the position. */
  fun revokeVlcTracking() {
    if (vlcTrackerStarted) vlcTracker.onAccessRevoked()
  }

  override fun onCreate() {
    super.onCreate()
    SingletonImageLoader.setSafe { myraImageLoader(this) }
    // A worker may start this process again while VLC still plays.
    PreferencesVlcStore(this).peek()?.let {
      PlaybackGate.shared.external(true, since = it.session)
      vlcTracker.resume(it)
    }
    scope.launch { ServerCheck.schedule(this@MyraApplication) }
    ProcessLifecycleOwner.get().lifecycle.addObserver(Front())
  }

  /** The Mac can send while Myra is in front, and only then. */
  private inner class Front : DefaultLifecycleObserver {
    /** Starts and stops in the order they were asked for, off the main thread. */
    private val order = Dispatchers.IO.limitedParallelism(1)
    private val network = object : ConnectivityManager.NetworkCallback() {
      override fun onLinkPropertiesChanged(network: Network, properties: LinkProperties) = listen()
      override fun onLost(network: Network) = listen()
    }

    private fun listen() {
      scope.launch(order) { service.start() }
    }

    override fun onStart(owner: LifecycleOwner) {
      listen()
      runCatching { getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(network) }
      scope.launch { data.checkServers(olderThan = ServerCheck.RECENT) }
      // Access granted after an untracked launch: start following the run that is pending.
      resumeVlcTracking()
    }

    override fun onStop(owner: LifecycleOwner) {
      runCatching { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(network) }
      scope.launch(order) { service.stop() }
      scope.launch { data.stopCheck() }
    }
  }
}
