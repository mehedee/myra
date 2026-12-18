package com.mehedee.myra.tv.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SkipOffersTest {
  private val intro = 30_000L..90_000L
  private val duration = 3_000_000L

  private fun offer(position: Long, credits: Long? = null, marks: List<Long> = emptyList()) =
    Skip.offer(position, duration, intro, credits, marks)

  @Test fun skipIntroRunsFromTheStartToTheEndOfTheIntro() {
    assertNull(offer(29_999))
    assertEquals(SkipOffer(SkipKind.INTRO, 90_000), offer(30_000))
    assertEquals(SkipOffer(SkipKind.INTRO, 90_000), offer(89_999))
    assertNull(offer(90_000))
  }

  @Test fun noIntroMarkMeansNoButton() {
    assertNull(Skip.offer(40_000, duration, null, null, emptyList()))
  }

  @Test fun aSceneAfterTheCreditsIsTheFirstChapterBeyondTheCredits() {
    val marks = listOf(600_000L, 2_700_000L, 2_900_000L)
    assertEquals(2_900_000L, Skip.sceneAfterCredits(2_800_000, marks, duration))
    assertEquals(2_700_000L, Skip.sceneAfterCredits(2_600_000, marks, duration))
  }

  @Test fun aChapterRightAfterTheCreditsStartIsNotAScene() {
    assertNull(Skip.sceneAfterCredits(2_800_000, listOf(2_805_000L), duration))
  }

  @Test fun aChapterAtTheVeryEndIsNotAScene() {
    assertNull(Skip.sceneAfterCredits(2_800_000, listOf(2_999_000L), duration))
  }

  @Test fun withoutAMarkedSceneThereIsNoSkipCredits() {
    assertNull(Skip.sceneAfterCredits(2_800_000, emptyList(), duration))
    assertNull(offer(2_850_000, credits = 2_800_000, marks = listOf(600_000L)))
    assertNull(offer(2_850_000, credits = null, marks = listOf(2_900_000L)))
  }

  @Test fun skipCreditsRunsFromTheCreditsToTheScene() {
    val marks = listOf(2_900_000L)
    assertNull(offer(2_799_999, 2_800_000, marks))
    assertEquals(SkipOffer(SkipKind.CREDITS, 2_900_000), offer(2_800_000, 2_800_000, marks))
    assertEquals(SkipOffer(SkipKind.CREDITS, 2_900_000), offer(2_899_999, 2_800_000, marks))
    assertNull(offer(2_900_000, 2_800_000, marks))
  }

  @Test fun skipCreditsWinsOverUpNextUntilTheMarkedScene() {
    val marks = listOf(2_900_000L)
    assertEquals(false, Skip.holdsUpNext(2_799_999, duration, 2_800_000, marks))
    assertEquals(true, Skip.holdsUpNext(2_800_000, duration, 2_800_000, marks))
    assertEquals(true, Skip.holdsUpNext(2_899_999, duration, 2_800_000, marks))
    // From the scene on, the card may show.
    assertEquals(false, Skip.holdsUpNext(2_900_000, duration, 2_800_000, marks))
    // Skip Credits is offered through the whole held range, and Skip Intro is unaffected.
    assertEquals(SkipKind.CREDITS, offer(2_850_000, 2_800_000, marks)?.kind)
    assertEquals(SkipKind.INTRO, offer(40_000, 2_800_000, marks)?.kind)
  }

  @Test fun withoutAMarkedSceneUpNextIsNeverHeld() {
    assertEquals(false, Skip.holdsUpNext(2_850_000, duration, 2_800_000, emptyList()))
    assertEquals(false, Skip.holdsUpNext(2_850_000, duration, null, listOf(2_900_000L)))
  }

  @Test fun theKeyChangesWithTheTarget() {
    assertEquals(false, SkipOffer(SkipKind.INTRO, 1).key == SkipOffer(SkipKind.INTRO, 2).key)
    assertEquals(false, SkipOffer(SkipKind.INTRO, 1).key == SkipOffer(SkipKind.CREDITS, 1).key)
  }
}
