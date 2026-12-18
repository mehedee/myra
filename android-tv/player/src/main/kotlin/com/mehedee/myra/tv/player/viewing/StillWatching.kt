package com.mehedee.myra.tv.player.viewing

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class StillWatchingState { WATCHING, PROMPT }

/**
 * Asks "Still watching?" when episodes play one after another and nobody touches the remote. The
 * end of an episode counts as the transition that it starts: after [EPISODES] transitions without a
 * key press, the last one included, and [IDLE_MS] of silence, the prompt shows instead of the next
 * episode and [state] becomes [StillWatchingState.PROMPT]. Any key press ends the prompt and resumes playback.
 * Pure: the caller drives [tick] and acts on its result.
 */
class StillWatching(private val clock: () -> Long) {
  private val mutable = MutableStateFlow(StillWatchingState.WATCHING)
  val state: StateFlow<StillWatchingState> = mutable.asStateFlow()

  private var autoPlayed = 0
  private var lastKeyAt = clock()

  /** How many episodes went on by themselves since the last key press. */
  val autoPlayedEpisodes: Int get() = autoPlayed

  /**
   * A key press on the remote. True when it only answered the prompt: the caller then resumes
   * playback and does not act on the key.
   */
  fun onKeyPress(): Boolean {
    val wasPrompt = mutable.value == StillWatchingState.PROMPT
    autoPlayed = 0
    lastKeyAt = clock()
    mutable.value = StillWatchingState.WATCHING
    return wasPrompt
  }

  /** The next episode began after the Up Next countdown, without a press. */
  fun onAutoPlayed() {
    autoPlayed++
  }

  /** The player was closed or the app went to the background: the person is not watching in a way to measure. */
  fun reset() {
    autoPlayed = 0
    lastKeyAt = clock()
    mutable.value = StillWatchingState.WATCHING
  }

  /** The episode that ends next would be the [EPISODES]th transition without a key press, after [IDLE_MS] of silence. */
  private fun due(): Boolean = autoPlayed + 1 >= EPISODES && clock() - lastKeyAt >= IDLE_MS

  /** Call about twice a second while playing. True when playback must pause now. */
  fun tick(): Boolean {
    if (mutable.value == StillWatchingState.PROMPT) return false
    if (!due()) return false
    mutable.value = StillWatchingState.PROMPT
    return true
  }

  /**
   * The Up Next countdown ran out at the end of an episode. True when the prompt must show instead
   * of the next episode: the caller then does not start it. False counts nothing: the caller starts
   * the next episode and calls [onAutoPlayed].
   */
  fun askBeforeAutoPlay(): Boolean {
    if (mutable.value == StillWatchingState.PROMPT) return true
    if (!due()) return false
    mutable.value = StillWatchingState.PROMPT
    return true
  }

  companion object {
    /** Auto-played episodes in a row before the prompt can show. */
    const val EPISODES = 3

    /** Milliseconds without a key press before the prompt can show. */
    const val IDLE_MS = 90 * 60_000L
  }
}
