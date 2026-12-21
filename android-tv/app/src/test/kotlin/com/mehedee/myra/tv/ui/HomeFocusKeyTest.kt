package com.mehedee.myra.tv.ui

import com.mehedee.myra.tv.ui.home.cardKey
import com.mehedee.myra.tv.ui.home.rowOfKey
import com.mehedee.myra.tv.ui.home.SEE_ALL
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeFocusKeyTest {
  @Test fun aKeyGivesBackItsRowEvenWithColonsInTheIds() {
    val rows = listOf(
      "recommended", "recommended:because:movie|dune|2021", "recommended:genre:science fiction",
      "recommended:shortOnTime", "upNext",
    )
    for (row in rows) for (item in listOf("movie|the last orbit|2025", "series|show: part two|", SEE_ALL)) {
      assertEquals(row, rowOfKey(cardKey(row, item)))
    }
    assertEquals("hero", rowOfKey("hero:thumb:up"))
  }
}
