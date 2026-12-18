package com.mehedee.myra.tv.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SkipOffersTest {
  private val intro = 30_000L..90_000L
  private val duration = 3_000_000L

  private fun offer(position: Long, credits: Long? = null, marks: List<Long> = emptyList(), upNext: Boolean = false) =
    Skip.offer(position, duration, intro, credits, marks, upNext)

  @Test fun skipIntroRunsFromTheStartToTheEndOfTheIntro() {
    assertNull(offer(29_999))
    assertEquals(SkipOffer(SkipKind.INTRO, 90_000), offer(30_000))
    assertEquals(SkipOffer(SkipKind.INTRO, 90_000), offer(89_999))
    assertNull(offer(90_000))
  }

  @Test fun noIntroMarkMeansNoButton() {
    assertNull(Skip.offer(40_000, duration, null, null, emptyList(), false))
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

  @Test fun anUpNextCardTakesThePlaceOfSkipCredits() {
    assertNull(offer(2_850_000, 2_800_000, listOf(2_900_000L), upNext = true))
    // It never hides Skip Intro: the intro is long over when the credits roll.
    assertEquals(SkipKind.INTRO, offer(40_000, 2_800_000, listOf(2_900_000L), upNext = true)?.kind)
  }

  @Test fun theKeyChangesWithTheTarget() {
    assertEquals(false, SkipOffer(SkipKind.INTRO, 1).key == SkipOffer(SkipKind.INTRO, 2).key)
    assertEquals(false, SkipOffer(SkipKind.INTRO, 1).key == SkipOffer(SkipKind.CREDITS, 1).key)
  }
}
