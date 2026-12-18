package com.mehedee.myra.tv.player.viewing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SleepTimerTest {
  private var now = 1_000_000L
  private val timer = SleepTimer { now }

  @Test fun theOptionsAreFifteenToNinetyMinutesAndEndOfItem() {
    assertEquals(listOf(15, 30, 45, 60, 90), SleepOption.entries.mapNotNull { it.minutes })
    assertEquals(SleepOption.END_OF_ITEM, SleepOption.entries.last())
  }

  @Test fun aTimedTimerCountsDownAndPausesOnce() {
    timer.start(SleepOption.MINUTES_15, "film")
    assertEquals(SleepTimerState.Running(SleepOption.MINUTES_15, 15 * 60_000L), timer.state.value)
    now += 5 * 60_000L
    assertFalse(timer.tick())
    assertEquals(SleepTimerState.Running(SleepOption.MINUTES_15, 10 * 60_000L), timer.state.value)
    now += 10 * 60_000L - 1
    assertFalse(timer.tick())
    assertEquals(1_000L, (timer.state.value as SleepTimerState.Running).remainingMs)
    now += 1
    assertTrue(timer.tick())
    assertEquals(SleepTimerState.Fired(SleepOption.MINUTES_15), timer.state.value)
    assertFalse("fires once", timer.tick())
  }

  @Test fun everyTimedOptionFiresAfterItsMinutes() {
    for (option in SleepOption.entries.filter { it.minutes != null }) {
      val start = now
      timer.start(option, "film")
      now = start + option.minutes!! * 60_000L - 1
      assertFalse(option.name, timer.tick())
      now += 1
      assertTrue(option.name, timer.tick())
      timer.cancel()
    }
  }

  @Test fun cancelAndDismissClearTheState() {
    timer.start(SleepOption.MINUTES_30, "film")
    timer.cancel()
    assertEquals(SleepTimerState.Off, timer.state.value)
    now += 99 * 60_000L
    assertFalse(timer.tick())
    timer.start(SleepOption.MINUTES_15, "film")
    now += 16 * 60_000L
    timer.tick()
    timer.dismiss()
    assertEquals(SleepTimerState.Off, timer.state.value)
  }

  @Test fun dismissLeavesARunningTimerAlone() {
    timer.start(SleepOption.MINUTES_30, "film")
    timer.dismiss()
    assertTrue(timer.state.value is SleepTimerState.Running)
  }

  @Test fun endOfEpisodeWaitsForTheItemToEndAndStopsTheChain() {
    timer.start(SleepOption.END_OF_ITEM, "ep1")
    assertEquals(SleepTimerState.EndOfItem("ep1"), timer.state.value)
    assertTrue(timer.stopsAtEnd)
    now += 3 * 60 * 60_000L
    assertFalse("never fires by the clock", timer.tick())
    assertTrue(timer.onItemEnded("ep1"))
    assertEquals(SleepTimerState.Fired(SleepOption.END_OF_ITEM), timer.state.value)
    assertFalse(timer.stopsAtEnd)
  }

  @Test fun endOfEpisodeIgnoresAnotherItemEndingAndEndsWhenTheUserMovesOn() {
    timer.start(SleepOption.END_OF_ITEM, "ep1")
    assertFalse(timer.onItemEnded("ep2"))
    timer.onItemChanged("ep1")
    assertTrue(timer.state.value is SleepTimerState.EndOfItem)
    timer.onItemChanged("ep2")
    assertEquals(SleepTimerState.Off, timer.state.value)
  }

  @Test fun aTimedTimerDoesNotStopTheChainAtTheEndOfAnItem() {
    timer.start(SleepOption.MINUTES_45, "ep1")
    assertFalse(timer.stopsAtEnd)
    assertFalse(timer.onItemEnded("ep1"))
  }
}
