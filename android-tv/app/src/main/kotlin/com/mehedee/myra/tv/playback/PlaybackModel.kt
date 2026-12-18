package com.mehedee.myra.tv.playback

import android.app.Application
import android.widget.Toast
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.mehedee.myra.tv.MyraApplication
import com.mehedee.myra.tv.data.index.PlaybackGate
import com.mehedee.myra.tv.library.RepositoryLibrary
import com.mehedee.myra.tv.player.PlayerPreferences

/** Keeps the controller across activity recreation. */
internal class PlaybackModel(application: Application, state: SavedStateHandle) : AndroidViewModel(application) {
  private val app = application as MyraApplication
  val controller = PlaybackController(
    data = app.playbackData,
    recorder = app.recorder,
    watchNext = app.watchNext,
    preferences = { (app.library as? RepositoryLibrary)?.playerPreferences() ?: PlayerPreferences() },
    scope = viewModelScope,
    state = state,
    message = { Toast.makeText(application, it, Toast.LENGTH_LONG).show() },
    vlcStore = PreferencesVlcStore(application),
    gate = PlaybackGate.shared,
    saveSubtitleStyle = { style -> (app.library as? RepositoryLibrary)?.saveSubtitleStyle(style) },
    saveLanguages = { languages -> (app.library as? RepositoryLibrary)?.saveLanguagePreferences(languages) },
    vlcWatch = app.vlcTracker,
  )
}
