package com.mehedee.myra.tv.player

import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerLogicTest {
  private val utc = TimeZone.getTimeZone("UTC")
  private val evening = 21 * 3_600_000L // 21:00 UTC

  @Test fun formatsDurations() {
    assertEquals("0:00", PlayerTime.duration(-5))
    assertEquals("4:05", PlayerTime.duration(245_900))
    assertEquals("1:02:03", PlayerTime.duration(3_723_000))
  }

  @Test fun formatsRemainingTime() {
    assertEquals("32:00 left", PlayerTime.remaining(8 * 60_000, 40 * 60_000))
    assertEquals("0:00 left", PlayerTime.remaining(50_000, 40_000))
    assertEquals("", PlayerTime.remaining(10_000, 0))
  }

  @Test fun formatsEndTime() {
    assertEquals("Ends at 22:41", PlayerTime.endsAt(evening, 0, 101 * 60_000, zone = utc))
    assertEquals("Ends at 21:30", PlayerTime.endsAt(evening, 0, 60 * 60_000, speed = 2f, zone = utc))
    assertEquals("Ends at 00:30", PlayerTime.endsAt(evening, 30 * 60_000, 240 * 60_000, zone = utc))
    assertEquals("", PlayerTime.endsAt(evening, 0, 0, zone = utc))
  }

  @Test fun completesWithinTenSecondsOfTheEnd() {
    assertFalse(PlayerTime.isCompleted(49_999, 60_000))
    assertTrue(PlayerTime.isCompleted(50_000, 60_000))
    assertFalse(PlayerTime.isCompleted(50_000, 0))
  }

  @Test fun showsUpNextInTheLastThirtySeconds() {
    val duration = 20 * 60_000L
    assertFalse(UpNext.inWindow(duration - 30_001, duration))
    assertTrue(UpNext.inWindow(duration - 30_000, duration))
    assertFalse(UpNext.inWindow(0, 0))
  }

  @Test fun showsUpNextInTheLastTenthOfAShortEpisode() {
    assertFalse(UpNext.inWindow(44_999, 50_000))
    assertTrue(UpNext.inWindow(45_000, 50_000))
  }

  @Test fun showsUpNextFromTheCredits() {
    val duration = 40 * 60_000L
    val credits = duration - 200_000
    assertFalse(UpNext.inWindow(credits - 1, duration, credits))
    assertTrue(UpNext.inWindow(credits, duration, credits))
    // Credits outside the item are ignored.
    assertFalse(UpNext.inWindow(duration - 30_001, duration, duration + 1))
    assertTrue(UpNext.inWindow(duration - 30_000, duration, 0))
  }

  @Test fun goingToTheNextItemEarlyDoesNotCompleteIt() {
    assertFalse(PlayerTime.marksCompleted(60_000, 600_000, ended = false, countdownFinished = false))
    assertTrue(PlayerTime.marksCompleted(590_000, 600_000, ended = false, countdownFinished = false))
    assertTrue(PlayerTime.marksCompleted(500_000, 600_000, ended = false, countdownFinished = true))
    assertTrue(PlayerTime.marksCompleted(0, 0, ended = true, countdownFinished = false))
  }

  @Test fun nudgesTheResyncSeek() {
    assertEquals(1_050, Seek.resyncTarget(1_000, 60_000))
    assertEquals(59_920, Seek.resyncTarget(59_970, 60_000))
    assertEquals(50, Seek.resyncTarget(0, 0))
  }

  @Test fun countsDownFromTen() {
    assertEquals(10, UpNext.secondsLeft(0))
    assertEquals(10, UpNext.secondsLeft(100))
    assertEquals(9, UpNext.secondsLeft(1_000))
    assertEquals(1, UpNext.secondsLeft(9_900))
    assertEquals(0, UpNext.secondsLeft(12_000))
  }

  @Test fun acceleratesAHeldSeekAndStaysInRange() {
    assertEquals(10_000, Seek.stepMs(0))
    assertTrue(Seek.stepMs(1) < Seek.stepMs(10))
    assertTrue(Seek.stepMs(10) < Seek.stepMs(30))
    assertEquals(0, Seek.target(5_000, -1, 0, 60_000))
    assertEquals(60_000, Seek.target(55_000, 1, 0, 60_000))
    assertEquals(65_000, Seek.target(55_000, 1, 0, 0))
  }

  @Test fun capsTheBufferByHeapSize() {
    assertEquals(24 * 1024 * 1024, Buffers.targetBytes(64))
    assertEquals(48 * 1024 * 1024, Buffers.targetBytes(192))
    assertEquals(64 * 1024 * 1024, Buffers.targetBytes(512))
  }
}

class SeekLabelsTest {
  @Test fun jumpShowsDirectionAndSize() {
    assertEquals("+4:28", PlayerTime.jump(1_302_000, 1_570_000))
    assertEquals("\u22121:05", PlayerTime.jump(100_000, 35_000))
  }

  @Test fun chapterNumberCountsTheMarksPassed() {
    val marks = listOf(100L, 200, 300)
    assertEquals(1, PlayerTime.chapterAt(50, marks))
    assertEquals(2, PlayerTime.chapterAt(100, marks))
    assertEquals(4, PlayerTime.chapterAt(999, marks))
  }
}
