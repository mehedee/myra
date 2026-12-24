@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.mehedee.myra.tv.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import com.mehedee.myra.tv.ui.shell.PlaybackHost
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Focus rules from DESIGN.md: focus is never lost and Back returns to where it was. */
class NavigationTest : TvTest() {
  private val firstPoster = "recent:movie|the last orbit|2025"

  private fun focusedTag(): String = rule.onNode(isFocused()).fetchSemanticsNode().config[SemanticsProperties.TestTag]

  private fun back() {
    rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
    settle()
  }

  @Test
  fun backFromTitlePageRestoresTheCardAndRowScroll() {
    launch()
    press(Key.DirectionDown, 5)
    press(Key.DirectionRight, 6)
    val tag = focusedTag()
    val left = rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.left
    press(Key.DirectionCenter)
    assertFocused("btn:play")
    back()
    assertFocused(tag)
    assertEquals(left, rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.left, 1f)
  }

  /** Opens a page from the rail: Left opens the rail, then Down [down] times to the entry. */
  private fun backFromTitleKeepsGridPlace(down: Int) {
    launch()
    press(Key.DirectionLeft)
    press(Key.DirectionDown, down)
    press(Key.DirectionCenter)
    var steps = 0
    while (!focusedTag().startsWith("grid:") && steps++ < 6) press(Key.DirectionDown)
    // Far enough to scroll the grid.
    press(Key.DirectionDown, 3)
    val tag = focusedTag()
    assertTrue(tag, tag.startsWith("grid:"))
    val top = rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.top
    press(Key.DirectionCenter)
    assertFalse("the title page is open", focusedTag().startsWith("grid:"))
    back()
    assertFocused(tag)
    assertEquals(top, rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.top, 1f)
  }

  @Test
  fun backFromATitleKeepsTheMoviesGridPlaceAndCard() = backFromTitleKeepsGridPlace(1)

  @Test
  fun backFromATitleKeepsTheSeriesGridPlaceAndCard() = backFromTitleKeepsGridPlace(2)

  @Test
  fun thePlayerCoversThePageAndReturnsFocus() {
    val player = object : PlaybackHost {
      override var active by mutableStateOf(false)
      override val titleRequest = null
      override fun titleShown() = Unit
      @Composable override fun Screen() = Box(Modifier.testTag("player"))
    }
    launch(playback = player)
    press(Key.DirectionDown, 5)
    press(Key.DirectionRight, 2)
    val tag = focusedTag()
    rule.runOnUiThread { player.active = true }
    settle()
    rule.onNodeWithTag("player").assertExists()
    rule.runOnUiThread { player.active = false }
    settle()
    rule.onNodeWithTag("player").assertDoesNotExist()
    assertFocused(tag)
  }

  @Test
  fun rowsRememberTheirOwnPosition() {
    launch()
    press(Key.DirectionDown, 5)
    press(Key.DirectionRight, 2)
    press(Key.DirectionDown)
    press(Key.DirectionUp)
    press(Key.DirectionLeft, 2)
    assertFocused(firstPoster)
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
    press(Key.DirectionDown, 5)
    longPressOk()
    rule.onNodeWithText("Add to Watchlist").assertExists()
    assertFocused("menu:0")
    back()
    assertFocused(firstPoster)
    assertTrue(played.isEmpty())
  }

  @Test
  fun leftFromTheFirstCardOpensTheRailAndRightReturns() {
    launch()
    press(Key.DirectionDown, 5)
    press(Key.DirectionLeft)
    assertFocused("rail:home")
    press(Key.DirectionRight)
    assertFocused(firstPoster)
  }

  @Test
  fun railOpensAPageAndBackReturnsHome() {
    launch()
    press(Key.DirectionLeft)
    press(Key.DirectionDown, 4)
    press(Key.DirectionCenter)
    rule.onNodeWithText("Watchlist").assertExists()
    back()
    assertFocused("hero:play")
  }

  @Test
  fun seriesStartsOnTheNextEpisodeAndPlaysIt() {
    launch()
    press(Key.DirectionRight, 5)
    press(Key.DirectionCenter)
    assertFocused("ep:series|ember tide|#s4e5")
    press(Key.DirectionDown)
    // The missing sixth episode is skipped.
    assertFocused("ep:series|ember tide|#s4e7")
    press(Key.DirectionUp, 6)
    assertFocused("season:4")
    press(Key.DirectionRight)
    assertFocused("season:5")
    press(Key.DirectionDown)
    assertFocused("ep:series|ember tide|#s5e1")
    press(Key.DirectionCenter)
    assertEquals("series|ember tide|" to "series|ember tide|#s5e1", played.single())
  }

  @Test
  fun removingTheFocusedCardKeepsFocusInItsRow() {
    launch()
    // The watchlist follows New on your servers.
    press(Key.DirectionDown, 6)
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
    assertEquals("movie|monsoon letters|2024" to "movie|monsoon letters|2024#v1", played.single())
  }

  @Test
  fun versionsIsAChildMenuAndRestoresThePoster() {
    launch()
    press(Key.DirectionDown, 5)
    longPressOk()
    press(Key.DirectionDown, 2)
    press(Key.DirectionRight)
    rule.onNodeWithText("4K · HDR · WEB-DL").assertExists()
    assertFocused("menu:0")
    press(Key.DirectionLeft)
    assertFocused("menu:2")
    press(Key.DirectionCenter)
    back()
    assertFocused("menu:2")
    back()
    assertFocused(firstPoster)
    assertTrue(played.isEmpty())
  }

  @Test
  fun leftJumpsToSeasonAndDownRestoresTheEpisode() {
    launch()
    press(Key.DirectionRight, 5)
    press(Key.DirectionCenter)
    rule.onNodeWithText("4 of 10 watched").assertExists()
    rule.onNodeWithText("E6   ·   Missing from your library").assertExists()
    press(Key.DirectionLeft)
    assertFocused("season:4")
    press(Key.DirectionDown)
    assertFocused("ep:series|ember tide|#s4e5")
    press(Key.DirectionCenter)
    assertEquals("series|ember tide|" to "series|ember tide|#s4e5", played.single())
  }

  @Test
  fun titleRatingAndNoteReturnToTheOpeningControl() {
    launch()
    press(Key.DirectionDown, 5)
    press(Key.DirectionCenter)
    press(Key.DirectionUp)
    assertFocused("rating")
    press(Key.DirectionCenter)
    press(Key.DirectionCenter)
    assertFocused("rating")
    press(Key.DirectionRight)
    assertFocused("note")
    press(Key.DirectionCenter)
    assertFocused("note:text")
    rule.onNodeWithText("Watch again with the family.").assertExists()
    back()
    assertFocused("note")
    press(Key.DirectionDown)
    assertFocused("btn:play")
    press(Key.DirectionDown)
    press(Key.DirectionUp)
    assertFocused("btn:play")
  }
}
