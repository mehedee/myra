package com.mehedee.myra.tv

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import com.mehedee.myra.tv.library.RepositoryLibrary
import com.mehedee.myra.tv.ui.model.LibrarySettings
import com.mehedee.myra.tv.ui.pages.SetupUiState
import com.mehedee.myra.tv.ui.shell.DemoMode
import com.mehedee.myra.tv.ui.shell.LocalDemoMode
import com.mehedee.myra.tv.ui.shell.MyraApp
import com.mehedee.myra.tv.ui.shell.PlayActions
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val application = application as MyraApplication
    val source = application.library
    // Stubs until the player module is wired in.
    val play = PlayActions(
      onPlay = { id, version -> toast("Play ${version ?: id}") },
      onPlayInVlc = { id, version -> toast("Play in VLC ${version ?: id}") },
      onTrailer = { toast("Trailer is not available yet") },
    )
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
      CompositionLocalProvider(LocalDemoMode provides demo) {
        MyraApp(source, play, onExit = ::finish, setup = setup, needsSetup = needsSetup)
      }
    }
  }

  private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
}
