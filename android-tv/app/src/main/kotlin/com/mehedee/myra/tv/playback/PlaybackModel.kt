package com.mehedee.myra.tv.playback

import android.app.Application
import android.widget.Toast
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.mehedee.myra.tv.MyraApplication
import com.mehedee.myra.tv.data.PlaybackGate

/** Keeps the controller across activity recreation. */
internal class PlaybackModel(application: Application, state: SavedStateHandle) : AndroidViewModel(application) {
  private val app = application as MyraApplication
  val controller = PlaybackController(
    data = app.library,
    recorder = app.recorder,
    watchNext = app.watchNext,
    preferences = app.library::playerPreferences,
    scope = viewModelScope,
    state = state,
    message = { Toast.makeText(application, it, Toast.LENGTH_LONG).show() },
    vlcStore = PreferencesVlcStore(application),
    gate = PlaybackGate.shared,
    saveSubtitleStyle = app.library::saveSubtitleStyle,
    saveLanguages = app.library::saveLanguages,
    vlcWatch = app.vlcTracker,
  )
}
