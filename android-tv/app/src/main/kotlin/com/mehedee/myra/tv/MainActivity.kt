package com.mehedee.myra.tv

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.runtime.CompositionLocalProvider
import com.mehedee.myra.tv.data.index.PlaybackGate
import com.mehedee.myra.tv.library.RepositoryLibrary
import com.mehedee.myra.tv.playback.DeepLinks
import com.mehedee.myra.tv.playback.LocalVlcStarter
import com.mehedee.myra.tv.playback.PlaybackModel
import com.mehedee.myra.tv.player.PlaybackRequest
import com.mehedee.myra.tv.player.vlc.VlcContract
import com.mehedee.myra.tv.player.vlc.VlcLaunch
import com.mehedee.myra.tv.ui.model.LibrarySettings
import com.mehedee.myra.tv.ui.pages.SetupUiState
import com.mehedee.myra.tv.ui.shell.DemoMode
import com.mehedee.myra.tv.ui.shell.LocalDemoMode
import com.mehedee.myra.tv.ui.shell.MyraApp
import com.mehedee.myra.tv.ui.shell.PlayActions
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf

class MainActivity : ComponentActivity() {
  private val model: PlaybackModel by viewModels()
  // Registered with the activity, so a result reaches a recreated Myra before any player screen.
  private val vlcContract = VlcContract()
  private val vlc = registerForActivityResult(vlcContract) { model.controller.onVlcResult(it) }

  /** The player screen first; if VLC refuses it, once more through VLC's start screen. */
  private fun startVlc(request: PlaybackRequest): Boolean = VlcLaunch.start(
    direct = {
      vlcContract.packageOnly = false
      vlc.launch(request)
    },
    packageOnly = {
      vlcContract.packageOnly = true
      try {
        vlc.launch(request)
      } finally {
        vlcContract.packageOnly = false
      }
    },
  )

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val application = application as MyraApplication
    val source = application.library
    val playback = model.controller
    val play = PlayActions(
      onPlay = { id, version -> playback.play(id, version) },
      onPlayInVlc = { id, version -> playback.play(id, version, vlc = true) },
      onTrailer = { toast("Trailer is not available yet") },
    )
    // A recreated activity, or one reopened from recents, must not run its old link again.
    if (savedInstanceState == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) open(intent)
    // The sample library runs no pairing server. Never direct a phone to an unrelated LAN host.
    val setup = (source as? RepositoryLibrary)?.setupStates()
      ?: flowOf(SetupUiState("http://myra.invalid:8080", "482716", "Preview only · Pairing unavailable"))
    val demo = if (application.debuggable) DemoMode(application.demoMode) {
      application.demoMode = !application.demoMode
      // A new task drops every screen model, which still reads the old library.
      startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
    } else null
    val needsSetup: suspend () -> Boolean = {
      source is LibrarySettings && source.sources().first().isEmpty()
    }
    setContent {
      CompositionLocalProvider(LocalDemoMode provides demo, LocalVlcStarter provides ::startVlc) {
        MyraApp(source, play, onExit = ::finish, setup = setup, needsSetup = needsSetup, playback = playback, updater = application.updater)
      }
    }
  }

  override fun onResume() {
    super.onResume()
    // Myra in front means VLC is not; a result it never sent must not hold indexing.
    PlaybackGate.shared.external(false)
    // An install question that arrived while Myra was in the background opens now.
    (application as MyraApplication).updater.resumed()
  }

  override fun onPause() {
    (application as MyraApplication).updater.paused()
    super.onPause()
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    open(intent)
  }

  private fun open(intent: Intent) {
    if (intent.action == Intent.ACTION_VIEW) DeepLinks.parse(intent.dataString)?.let(model.controller::open)
  }

  private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
}
