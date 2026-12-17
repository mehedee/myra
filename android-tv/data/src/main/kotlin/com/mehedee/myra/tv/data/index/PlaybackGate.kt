package com.mehedee.myra.tv.data.index

import kotlinx.coroutines.delay

/**
 * Holds background work while something plays: a TV with little memory and one network link
 * stalls a film when indexing runs beside it.
 */
class PlaybackGate(private val clock: () -> Long = System::currentTimeMillis) {
  @Volatile private var player = false
  @Volatile private var externalUntil = 0L

  val isPlaying: Boolean get() = player || clock() < externalUntil

  /** The Myra player holds its media. */
  fun player(active: Boolean) {
    player = active
  }

  /**
   * Another app plays, started at [since]. It may never report back, so the hold ends by itself
   * after [EXTERNAL_LIMIT].
   */
  fun external(active: Boolean, since: Long = clock()) {
    externalUntil = if (active) since + EXTERNAL_LIMIT else 0
  }

  suspend fun awaitIdle() {
    while (isPlaying) delay(POLL)
  }

  companion object {
    const val EXTERNAL_LIMIT = 5 * 60 * 60 * 1000L
    private const val POLL = 2_000L
    /** The one gate of the app process, shared with the background workers. */
    val shared = PlaybackGate()
  }
}
