package com.mehedee.myra.tv.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class BackdropTreatmentTest {
  private fun treatment(blurred: Boolean, settled: Boolean, sdk: Int) = BackdropTreatment.of(blurred, settled, sdk)

  @Test fun aRealBackdropIsNeverBlurredOrDimmed() {
    for (settled in listOf(true, false)) for (sdk in listOf(26, 30, 31, 35)) {
      assertEquals(PosterTreatment.NONE, treatment(false, settled, sdk))
    }
  }

  @Test fun onlyTheSettledPosterIsBlurred() {
    assertEquals(PosterTreatment.BLUR, treatment(true, settled = true, sdk = 31))
    assertEquals(PosterTreatment.BLUR, treatment(true, settled = true, sdk = 34))
  }

  @Test fun neitherLayerOfACrossfadeIsBlurred() {
    // During the fade the outgoing and the incoming layer are both "not settled".
    assertEquals(PosterTreatment.NONE, treatment(true, settled = false, sdk = 31))
    assertEquals(PosterTreatment.NONE, treatment(true, settled = false, sdk = 34))
  }

  @Test fun belowApi31ThePosterGetsADarkScrimInsteadOfBlur() {
    assertEquals(PosterTreatment.SCRIM, treatment(true, settled = true, sdk = 30))
    assertEquals(PosterTreatment.SCRIM, treatment(true, settled = false, sdk = 26))
  }
}
