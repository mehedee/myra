package com.mehedee.myra.tv.library

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingCommand
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.transformLatest

/**
 * Like `WhileSubscribed`, which keeps the work for a while after the last collector leaves, but once
 * [replace] was called it stops with the last collector. A page that still collects keeps its work.
 */
internal class UntilReplaced(private val keep: Long = 5_000) : SharingStarted {
  private val replaced = MutableStateFlow(false)

  fun replace() {
    replaced.value = true
  }

  @OptIn(ExperimentalCoroutinesApi::class)
  override fun command(subscriptionCount: StateFlow<Int>): Flow<SharingCommand> =
    combine(subscriptionCount, replaced, ::Pair).transformLatest { (collectors, replaced) ->
      if (collectors > 0) emit(SharingCommand.START)
      else {
        if (!replaced) delay(keep)
        emit(SharingCommand.STOP_AND_RESET_REPLAY_CACHE)
      }
    }.dropWhile { it != SharingCommand.START }.distinctUntilChanged()
}
