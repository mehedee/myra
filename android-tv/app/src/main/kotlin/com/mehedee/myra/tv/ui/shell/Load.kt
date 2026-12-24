@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.mehedee.myra.tv.ui.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

@Immutable
sealed interface Load<out T> {
  data object Loading : Load<Nothing>
  data class Ready<T>(val value: T) : Load<T>
  data class Failed(val message: String) : Load<Nothing>
}

class LoadViewModel<T>(source: () -> Flow<T>) : ViewModel() {
  private val attempt = MutableStateFlow(0)
  val state = attempt.flatMapLatest {
    source().map<T, Load<T>> { Load.Ready(it) }
      .catch { emit(Load.Failed(it.message ?: "The library could not be read.")) }
    // A page that is left stops its work at once. What it showed stays, and is read again when it comes back.
  }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(), Load.Loading)

  fun retry() {
    attempt.value++
  }
}

/** Collects a source flow for the current page. The last value survives navigation. */
@Composable
fun <T> rememberLoad(key: String, source: () -> Flow<T>): Pair<Load<T>, () -> Unit> {
  // Keyed, so that a new key never shows the previous key's value for a frame.
  return androidx.compose.runtime.key(key) {
    val model = viewModel(key = key) { LoadViewModel(source) }
    val state by model.state.collectAsStateWithLifecycle()
    state to model::retry
  }
}

/** Like [rememberLoad], for a value that changes often: only what reads the state is drawn again. */
@Composable
fun <T> rememberLoadState(key: String, source: () -> Flow<T>): State<Load<T>> =
  viewModel(key = key) { LoadViewModel(source) }.state.collectAsStateWithLifecycle()
