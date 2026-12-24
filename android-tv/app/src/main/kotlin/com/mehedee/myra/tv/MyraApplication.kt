package com.mehedee.myra.tv

import android.app.Application
import android.content.pm.ApplicationInfo
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import coil3.SingletonImageLoader
import com.mehedee.myra.tv.data.MyraRepository
import com.mehedee.myra.tv.data.index.PlaybackGate
import com.mehedee.myra.tv.playback.PreferencesVlcStore
import com.mehedee.myra.tv.playback.VlcMediaTracker
import com.mehedee.myra.tv.library.LibraryData
import com.mehedee.myra.tv.playback.PlaybackRecorder
import com.mehedee.myra.tv.playback.WatchNextSink
import com.mehedee.myra.tv.playback.sink
import com.mehedee.myra.tv.player.watchnext.WatchNextPublisher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import com.mehedee.myra.tv.library.CatalogueCache
import com.mehedee.myra.tv.library.RepositoryData
import com.mehedee.myra.tv.library.RepositoryLibrary
import com.mehedee.myra.tv.ui.components.myraImageLoader
import com.mehedee.myra.tv.ui.model.LibraryUiSource
import com.mehedee.myra.tv.ui.sample.SampleLibrary
import com.mehedee.myra.tv.update.AndroidInstaller
import com.mehedee.myra.tv.update.UpdateClient
import com.mehedee.myra.tv.update.Updater
import android.view.accessibility.CaptioningManager
import com.mehedee.myra.tv.player.subtitles.toSystemCaptions
import java.io.File

class MyraApplication : Application() {
  private val settings by lazy { getSharedPreferences("myra-app", MODE_PRIVATE) }

  val debuggable: Boolean get() = applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0

  var demoMode: Boolean
    get() = debuggable && settings.getBoolean(DEMO, false)
    set(value) {
      settings.edit().putBoolean(DEMO, value).commit()
    }

  private val sample by lazy { SampleLibrary(withFranchises = true, System::currentTimeMillis, java.time.ZoneId.systemDefault()) }

  /** A saved catalogue is only read by the app version that wrote it. */
  @Suppress("DEPRECATION") // longVersionCode needs API 28; this app's code is MAJOR*10000 and fits an Int.
  private val versionCode: Int
    get() = runCatching { packageManager.getPackageInfo(packageName, 0).versionCode }.getOrDefault(0)

  private val repository by lazy {
    RepositoryLibrary(
      data = stored,
      snapshotFile = File(filesDir, "home-snapshot.json"),
      exportFolder = File(getExternalFilesDir(null) ?: filesDir, "exports"),
      storageFolders = listOfNotNull(filesDir, cacheDir, getDatabasePath("myra.db").parentFile),
      catalogueCache = CatalogueCache(File(filesDir, "catalogue.cache"), versionCode, BuildConfig.GIT_COMMIT),
      systemCaptions = {
        runCatching { getSystemService(CaptioningManager::class.java)?.toSystemCaptions() }.getOrNull()
      },
      removeFromLauncher = { publisher.remove(it) },
    )
  }

  val library: LibraryUiSource get() = if (demoMode) sample else repository

  private val stored by lazy { RepositoryData(MyraRepository.get(this)) }
  private val publisher by lazy { WatchNextPublisher(this).sink() }
  private val results by lazy {
    PlaybackRecorder(stored, publisher, CoroutineScope(SupervisorJob() + Dispatchers.IO))
  }

  /** Null in demo mode: sample titles have no files. */
  internal val playbackData: LibraryData? get() = if (demoMode) null else stored
  internal val recorder: PlaybackRecorder? get() = if (demoMode) null else results
  internal val watchNext: WatchNextSink? get() = if (demoMode) null else publisher

  /** Idle until the viewer asks for an update. */
  val updater by lazy {
    Updater(UpdateClient(), AndroidInstaller(this), File(cacheDir, "update"), CoroutineScope(SupervisorJob() + Dispatchers.Main))
  }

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
    ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
      override fun onStart(owner: LifecycleOwner) {
        repository.setForeground(true)
        // Access granted after an untracked launch: start following the run that is pending.
        PreferencesVlcStore(this@MyraApplication).peek()?.let(vlcTracker::resume)
      }
      override fun onStop(owner: LifecycleOwner) = repository.setForeground(false)
    })
  }

  private companion object {
    const val DEMO = "demo"
  }
}
