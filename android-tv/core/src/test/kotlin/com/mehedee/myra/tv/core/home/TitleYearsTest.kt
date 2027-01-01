package com.mehedee.myra.tv.core.home

import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull

class TitleYearsTest {
  @Test
  fun aNumberAfterNextYearIsPartOfTheName() {
    assertEquals("2017", TitleYears.valid("2017", now = 2027))
    assertEquals("2028", TitleYears.valid("2028", now = 2027))
    assertNull(TitleYears.valid("2049", now = 2027))
    assertNull(TitleYears.valid("20x7", now = 2027))
    assertNull(TitleYears.valid(null, now = 2027))
  }
}
