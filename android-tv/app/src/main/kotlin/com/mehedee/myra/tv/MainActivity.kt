package com.mehedee.myra.tv

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import com.mehedee.myra.tv.data.PlaybackGate
import com.mehedee.myra.tv.playback.DeepLinks
import com.mehedee.myra.tv.playback.LocalVlcStarter
import com.mehedee.myra.tv.playback.PlaybackModel
import com.mehedee.myra.tv.player.PlaybackRequest
import com.mehedee.myra.tv.player.vlc.VlcLaunch
import com.mehedee.myra.tv.ui.shell.MyraApp
import com.mehedee.myra.tv.ui.shell.PlayActions

class MainActivity : ComponentActivity() {
  private val model: PlaybackModel by viewModels()

  /** VLC runs in a task of its own and sends no result: Myra finishes the run when it returns. */
  private fun startVlc(request: PlaybackRequest): Boolean = VlcLaunch.start(this, request)

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    // MyraApp paints the whole window itself, so the theme's own background would be a second coat in every frame.
    window.setBackgroundDrawable(null)
    val playback = model.controller
    val play = PlayActions(
      onPlay = { id, version -> playback.play(id, version) },
      onPlayInVlc = { id, version -> playback.play(id, version, vlc = true) },
    )
    // A recreated activity, or one reopened from recents, must not run its old link again.
    if (savedInstanceState == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) open(intent)
    setContent {
      CompositionLocalProvider(LocalVlcStarter provides ::startVlc) {
        MyraApp((application as MyraApplication).library, play, onExit = ::finish, playback = playback)
      }
    }
  }

  override fun onResume() {
    super.onResume()
    // Myra in front means VLC is not; a result it never sent must not hold the checks.
    PlaybackGate.shared.external(false)
    // VLC ran in its own task, and Myra is in front again: read what it reached.
    model.controller.onAppResumed()
  }

  override fun onPause() {
    model.controller.onAppPaused()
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
}
