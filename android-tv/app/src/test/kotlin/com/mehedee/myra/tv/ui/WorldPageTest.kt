@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.mehedee.myra.tv.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import com.mehedee.myra.tv.core.home.WorldLanguage
import com.mehedee.myra.tv.ui.model.LibraryUiSource
import com.mehedee.myra.tv.ui.sample.SampleLibrary
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The World page: one tab per language, each with its films and series. */
class WorldPageTest : TvTest() {
  private fun focusedTag(): String = rule.onNode(isFocused()).fetchSemanticsNode().config[SemanticsProperties.TestTag]

  private fun back() {
    rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
    settle()
  }

  private fun openWorld(source: LibraryUiSource = SampleLibrary()) {
    launch(source)
    // Home, Movies, Series, then World.
    press(Key.DirectionLeft)
    press(Key.DirectionDown, 3)
    press(Key.DirectionCenter)
  }

  @Test fun theRailOpensWorldOnTheHindiTab() {
    openWorld()
    assertFocused("tab:HINDI")
    for (language in listOf("tab:SOUTH_INDIAN", "tab:BANGLA", "tab:KOREAN")) rule.onNodeWithTag(language).assertExists()
    shot("world_hindi")
  }

  @Test fun theLibraryRowNeedsTwoLibrariesInAWorldTab() {
    assertFalse(com.mehedee.myra.tv.ui.pages.showLibraryRow(WorldLanguage.HINDI, listOf("All")))
    assertFalse(com.mehedee.myra.tv.ui.pages.showLibraryRow(WorldLanguage.HINDI, listOf("All", "Hindi")))
    assertTrue(com.mehedee.myra.tv.ui.pages.showLibraryRow(WorldLanguage.HINDI, listOf("All", "Hindi", "IMDb Top 250")))
    // Movies and Series keep the row whatever it holds.
    assertTrue(com.mehedee.myra.tv.ui.pages.showLibraryRow(null, listOf("All")))
  }

  @Test fun aWorldTabListsOnlyTheLibrariesOfItsTitles() {
    openWorld()
    press(Key.DirectionRight)
    assertFocused("tab:SOUTH_INDIAN")
    // Each sample tab holds one library, so its row is gone; Movies keeps its row.
    rule.onNodeWithTag("library:All").assertDoesNotExist()
    rule.onNodeWithTag("library:English").assertDoesNotExist()
  }

  @Test fun leftAndRightPageThroughTheLanguages() {
    openWorld()
    press(Key.DirectionRight)
    assertFocused("tab:SOUTH_INDIAN")
    rule.onNodeWithTag("grid:movie|winter song|2024").assertExists()
    rule.onNodeWithTag("grid:movie|the last orbit|2025").assertDoesNotExist()
    shot("world_south_indian")
    press(Key.DirectionRight, 2)
    assertFocused("tab:KOREAN")
    // Films and series together: Korean has a series here.
    rule.onNodeWithTag("grid:series|seoul after dark|").assertExists()
    shot("world_korean")
    press(Key.DirectionLeft, 3)
    assertFocused("tab:HINDI")
    // Left on the first tab opens the rail.
    press(Key.DirectionLeft)
    assertFocused("rail:world")
  }

  @Test fun focusReturnsToTheCardAfterATitlePage() {
    openWorld()
    press(Key.DirectionRight, 2)
    assertFocused("tab:BANGLA")
    var steps = 0
    while (!focusedTag().startsWith("grid:") && steps++ < 6) press(Key.DirectionDown)
    val card = focusedTag()
    assertTrue(card, card.startsWith("grid:"))
    press(Key.DirectionCenter)
    assertFocused("btn:play")
    back()
    assertFocused(card)
  }

  @Test fun moviesAndSeriesStillListWorldTitles() {
    launch()
    press(Key.DirectionLeft)
    press(Key.DirectionDown)
    press(Key.DirectionCenter)
    // Monsoon Letters is Bangla; the Movies page keeps it.
    rule.onNodeWithText("Movies").assertExists()
    rule.onNodeWithTag("grid:movie|monsoon letters|2024").assertExists()
  }

  @Test fun noWorldTitlesShowsAnEmptyState() {
    val empty = object : LibraryUiSource by SampleLibrary() {
      override fun worlds() = flowOf(emptyList<WorldLanguage>())
    }
    openWorld(empty)
    rule.onNodeWithText("No world-language titles").assertExists()
    assertFocused("world:empty")
    shot("world_empty")
  }
}
