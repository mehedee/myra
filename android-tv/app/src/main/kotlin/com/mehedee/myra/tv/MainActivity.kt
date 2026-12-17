package com.mehedee.myra.tv

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.mehedee.myra.tv.ui.sample.SampleLibrary
import com.mehedee.myra.tv.ui.shell.MyraApp
import com.mehedee.myra.tv.ui.shell.PlayActions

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
    setContent { MyraApp(source, play, onExit = ::finish) }
  }

  private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
}
