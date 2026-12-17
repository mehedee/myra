@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.mehedee.myra.tv.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Focus rules from DESIGN.md: focus is never lost and Back returns to where it was. */
class NavigationTest : TvTest() {
  private val recommended = "recommended:movie|saffron station|2014"

  private fun focusedTag(): String = rule.onNode(isFocused()).fetchSemanticsNode().config[SemanticsProperties.TestTag]

  private fun back() {
    rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
    settle()
  }

  @Test
  fun backFromTitlePageRestoresTheCardAndRowScroll() {
    launch()
    press(Key.DirectionDown, 3)
    press(Key.DirectionRight, 6)
    val tag = focusedTag()
    val left = rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.left
    press(Key.DirectionCenter)
    assertFocused("btn:play")
    back()
    assertFocused(tag)
    assertEquals(left, rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.left, 1f)
  }

  @Test
  fun rowsRememberTheirOwnPosition() {
    launch()
    press(Key.DirectionDown, 3)
    press(Key.DirectionRight, 2)
    press(Key.DirectionDown)
    press(Key.DirectionUp)
    press(Key.DirectionLeft, 2)
    assertFocused(recommended)
  }

  @Test
  fun upFromTheFirstRowReturnsToResume() {
    launch()
    press(Key.DirectionDown)
    press(Key.DirectionRight, 2)
    press(Key.DirectionUp)
    assertFocused("hero:play")
  }

  @Test
  fun backStepsFromRowsToHeroToRailToExitQuestion() {
    launch()
    press(Key.DirectionDown, 4)
    back()
    assertFocused("hero:play")
    back()
    assertFocused("rail:home")
    back()
    rule.onNodeWithText("Exit Myra?").assertExists()
    press(Key.DirectionCenter)
    assertFocused("rail:home")
    press(Key.DirectionRight)
    assertFocused("hero:play")
    back()
    back()
    press(Key.DirectionDown)
    press(Key.DirectionCenter)
    assertEquals(1, exits)
  }

  @Test
  fun longOkOpensTheMenuWithoutChoosingAndReturnsFocus() {
    launch()
    press(Key.DirectionDown, 3)
    longPressOk()
    rule.onNodeWithText("Add to Watchlist").assertExists()
    assertFocused("menu:0")
    back()
    assertFocused(recommended)
    assertTrue(played.isEmpty())
  }

  @Test
  fun leftFromTheFirstCardOpensTheRailAndRightReturns() {
    launch()
    press(Key.DirectionDown, 3)
    press(Key.DirectionLeft)
    assertFocused("rail:home")
    press(Key.DirectionRight)
    assertFocused(recommended)
  }

  @Test
  fun railOpensAPageAndBackReturnsHome() {
    launch()
    press(Key.DirectionLeft)
    press(Key.DirectionDown, 3)
    press(Key.DirectionCenter)
    rule.onNodeWithText("Watchlist").assertExists()
    back()
    assertFocused("hero:play")
  }

  @Test
  fun seriesStartsOnTheNextEpisodeAndPlaysIt() {
    launch()
    press(Key.DirectionRight)
    press(Key.DirectionCenter)
    assertFocused("ep:series|harbour nine|#s2e5")
    press(Key.DirectionDown)
    // The missing sixth episode is skipped.
    assertFocused("ep:series|harbour nine|#s2e7")
    press(Key.DirectionUp, 6)
    assertFocused("season:2")
    press(Key.DirectionRight)
    assertFocused("season:3")
    press(Key.DirectionDown)
    assertFocused("ep:series|harbour nine|#s3e1")
    press(Key.DirectionCenter)
    assertEquals("series|harbour nine|" to "series|harbour nine|#s3e1", played.single())
  }

  @Test
  fun removingTheFocusedCardKeepsFocusInItsRow() {
    launch()
    press(Key.DirectionDown, 5)
    press(Key.DirectionRight, 4)
    val removed = focusedTag()
    longPressOk()
    press(Key.DirectionCenter) // Remove from Watchlist
    rule.onNodeWithTag(removed).assertDoesNotExist()
    assertTrue(focusedTag().startsWith("watchlist:"))
    press(Key.DirectionUp)
    press(Key.DirectionDown)
    assertTrue(focusedTag().startsWith("watchlist:"))
  }

  @Test
  fun playPauseOnAnUpNextTileResumesIt() {
    launch()
    press(Key.DirectionDown)
    press(Key.MediaPlayPause)
    assertEquals("series|harbour nine|" to "series|harbour nine|#s2e5", played.single())
  }
}
