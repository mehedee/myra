package com.mehedee.myra.tv.player

import org.junit.Assert.assertEquals
import org.junit.Test

class PlayerBackTest {
  private fun step(
    error: Boolean = false, still: Boolean = false, upNext: Boolean = false, versions: Boolean = false,
    sheet: Boolean = false, scrub: Boolean = false, skip: Boolean = false, controls: Boolean = false,
  ) = PlayerBack.step(error, still, upNext, versions, sheet, scrub, skip, controls)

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

  @Test fun stillWatchingBackIsStopHere() {
    assertEquals(BackStep.EXIT, step(still = true, controls = true))
  }

  @Test fun theVersionListClosesBeforeTheMenuBeneathIt() {
    assertEquals(BackStep.CLOSE_VERSIONS, step(versions = true, sheet = true, controls = true))
    assertEquals(BackStep.CLOSE_SHEET, step(sheet = true, skip = true, controls = true))
  }

  @Test fun anErrorLeavesAtOnce() {
    assertEquals(BackStep.EXIT, step(error = true, sheet = true, skip = true))
  }

  @Test fun aScrubIsDroppedBeforeAnythingIsHidden() {
    assertEquals(BackStep.CANCEL_SCRUB, step(scrub = true, skip = true, controls = true))
  }
}
