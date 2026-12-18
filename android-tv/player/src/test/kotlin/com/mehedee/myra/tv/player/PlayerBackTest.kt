package com.mehedee.myra.tv.player

import org.junit.Assert.assertEquals
import org.junit.Test

class PlayerBackTest {
  private fun step(
    error: Boolean = false, upNext: Boolean = false, versions: Boolean = false, info: Boolean = false,
    options: Boolean = false, scrub: Boolean = false, skip: Boolean = false, controls: Boolean = false,
  ) = PlayerBack.step(error, upNext, versions, info, options, scrub, skip, controls)

  @Test fun backWithNothingOpenLeavesThePlayer() {
    assertEquals(BackStep.EXIT, step())
  }

  @Test fun aVisibleSkipButtonHidesFirstAndDoesNotLeave() {
    assertEquals(BackStep.HIDE_SKIP, step(skip = true))
    // Then the controls, then Back leaves.
    assertEquals(BackStep.HIDE_SKIP, step(skip = true, controls = true))
    assertEquals(BackStep.HIDE_CONTROLS, step(controls = true))
  }

  @Test fun upNextStopsLikeWatchCredits() {
    assertEquals(BackStep.CANCEL_UP_NEXT, step(upNext = true, skip = true, controls = true))
  }

  @Test fun eachSheetClosesOneStepAtATime() {
    assertEquals(BackStep.CLOSE_VERSIONS, step(versions = true, info = true, controls = true))
    assertEquals(BackStep.CLOSE_INFO, step(info = true, controls = true))
    assertEquals(BackStep.CLOSE_OPTIONS, step(options = true, skip = true))
  }

  @Test fun anErrorLeavesAtOnce() {
    assertEquals(BackStep.EXIT, step(error = true, info = true, skip = true))
  }

  @Test fun aScrubIsDroppedBeforeAnythingIsHidden() {
    assertEquals(BackStep.CANCEL_SCRUB, step(scrub = true, skip = true, controls = true))
  }
}
