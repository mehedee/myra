package com.mehedee.myra.tv.player.viewing

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What the sleep timer can be set to. */
enum class SleepOption(val label: String, val minutes: Int?) {
  MINUTES_15("15 minutes", 15),
  MINUTES_30("30 minutes", 30),
  MINUTES_45("45 minutes", 45),
  MINUTES_60("60 minutes", 60),
  MINUTES_90("90 minutes", 90),
  END_OF_ITEM("End of this episode or film", null),
}

sealed interface SleepTimerState {
  data object Off : SleepTimerState

  /** [remainingMs] counts down in whole seconds. */
  data class Running(val option: SleepOption, val remainingMs: Long) : SleepTimerState

  /** Playback pauses and does not go on to the next item when [itemId] ends. */
  data class EndOfItem(val itemId: String) : SleepTimerState

  /** The timer paused playback. It stays until [SleepTimer.dismiss], a new timer or a key press. */
  data class Fired(val option: SleepOption) : SleepTimerState
}

/**
 * Pauses playback after a delay, or when the current item ends. Pure: the caller drives [tick] and
 * acts on its result, so the rules run in JVM tests.
 */
class SleepTimer(private val clock: () -> Long) {
  private val mutable = MutableStateFlow<SleepTimerState>(SleepTimerState.Off)
  val state: StateFlow<SleepTimerState> = mutable.asStateFlow()

  private var deadline = 0L
  private var option = SleepOption.MINUTES_15

  /** Starts the timer. [itemId] is the item now playing; it is needed for [SleepOption.END_OF_ITEM]. */
  fun start(choice: SleepOption, itemId: String) {
    option = choice
    val minutes = choice.minutes
    if (minutes == null) {
      mutable.value = SleepTimerState.EndOfItem(itemId)
    } else {
      deadline = clock() + minutes * 60_000L
      mutable.value = SleepTimerState.Running(choice, minutes * 60_000L)
    }
  }

  fun cancel() {
    mutable.value = SleepTimerState.Off
  }

  /** Clears the "fired" state; a running timer is not touched. */
  fun dismiss() {
    if (mutable.value is SleepTimerState.Fired) mutable.value = SleepTimerState.Off
  }

  /** True when the end of the current item must not go on to the next one. */
  val stopsAtEnd: Boolean get() = mutable.value is SleepTimerState.EndOfItem

  /** Call about twice a second. True when playback must pause now. */
  fun tick(): Boolean {
    val current = mutable.value as? SleepTimerState.Running ?: return false
    val left = deadline - clock()
    if (left <= 0) {
      mutable.value = SleepTimerState.Fired(current.option)
      return true
    }
    val whole = (left + 999) / 1000 * 1000
    if (whole != current.remainingMs) mutable.value = current.copy(remainingMs = whole)
    return false
  }

  /**
   * The item [itemId] reached its end. True when the timer was "end of this item": playback
   * must pause and must not go on.
   */
  fun onItemEnded(itemId: String): Boolean {
    val current = mutable.value as? SleepTimerState.EndOfItem ?: return false
    if (current.itemId != itemId) return false
    mutable.value = SleepTimerState.Fired(SleepOption.END_OF_ITEM)
    return true
  }

  /** Another item started that the user did not choose by waiting, so "end of this item" no longer applies. */
  fun onItemChanged(itemId: String) {
    val current = mutable.value as? SleepTimerState.EndOfItem ?: return
    if (current.itemId != itemId) mutable.value = SleepTimerState.Off
  }
}
