package com.mehedee.myra.tv

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.mehedee.myra.tv.ui.pages.SetupUiState
import com.mehedee.myra.tv.ui.shell.MyraApp
import com.mehedee.myra.tv.ui.shell.PlayActions
import kotlinx.coroutines.flow.flowOf

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val source = (application as MyraApplication).library
    // Stubs until the player module is wired in.
    val play = PlayActions(
      onPlay = { id, version -> toast("Play ${version ?: id}") },
      onPlayInVlc = { id, version -> toast("Play in VLC ${version ?: id}") },
      onTrailer = { toast("Trailer is not available yet") },
    )
    // The sample app does not run a pairing server. Never direct a phone to an unrelated LAN host.
    val setup = flowOf(SetupUiState("http://myra.invalid:8080", "482716", "Preview only · Pairing unavailable"))
    setContent { MyraApp(source, play, onExit = ::finish, setup = setup) }
  }

  private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
}
