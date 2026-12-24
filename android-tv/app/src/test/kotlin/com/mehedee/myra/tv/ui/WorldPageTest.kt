@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.mehedee.myra.tv.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import com.mehedee.myra.tv.core.home.WorldLanguage
import com.mehedee.myra.tv.ui.model.LibraryUiSource
import com.mehedee.myra.tv.ui.model.BrowseFilter
import com.mehedee.myra.tv.ui.model.BrowseOptions
import com.mehedee.myra.tv.ui.model.Facet
import com.mehedee.myra.tv.ui.model.FacetValue
import com.mehedee.myra.tv.ui.pages.offered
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

  @Test fun aFacetNeedsTwoValues() {
    fun options(vararg libraries: String) =
      BrowseOptions(1, 1, mapOf(Facet.Library to libraries.map { FacetValue(it, 1) }))
    assertFalse(offered(Facet.Library, null, BrowseFilter()))
    assertFalse(offered(Facet.Library, options("Hindi"), BrowseFilter()))
    assertTrue(offered(Facet.Library, options("Hindi", "IMDb Top 250"), BrowseFilter()))
    // One that is on can always be taken off.
    assertTrue(offered(Facet.Library, options("Hindi"), BrowseFilter(values = mapOf(Facet.Library to setOf("Hindi")))))
  }

  @Test fun aWorldTabOffersOnlyWhatItsTitlesDifferIn() {
    openWorld()
    press(Key.DirectionRight)
    assertFocused("tab:SOUTH_INDIAN")
    var steps = 0
    while (focusedTag() != "filter" && steps++ < 8) press(Key.DirectionRight)
    press(Key.DirectionCenter)
    assertFocused("panel:sort")
    // Each sample tab holds one library.
    rule.onNodeWithTag("panel:Library").assertDoesNotExist()
    rule.onNodeWithTag("panel:watched").assertExists()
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
    press(Key.DirectionDown)
    val card = focusedTag()
    assertTrue(card, card.startsWith("grid:"))
    press(Key.DirectionCenter)
    assertFocused("btn:play")
    back()
    assertFocused(card)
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
