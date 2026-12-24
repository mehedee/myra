@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.mehedee.myra.tv.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The filter chips of Movies, Series and All titles, and the panels they open. */
class FiltersTest : TvTest() {
  private fun focusedTag(): String = rule.onNode(isFocused()).fetchSemanticsNode().config[SemanticsProperties.TestTag]
  private fun text(tag: String) = rule.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.Text].first().text
  private fun describe(tag: String) =
    rule.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.ContentDescription].first()

  private fun back() {
    rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
    settle()
  }

  private fun openMovies() {
    launch()
    press(Key.DirectionLeft)
    press(Key.DirectionDown)
    press(Key.DirectionCenter)
    assertFocused("facet:Genre")
  }

  private fun openAllTitles() {
    launch()
    press(Key.DirectionDown, 3)
    var steps = 0
    while (focusedTag() != "browse:all" && steps++ < 12) press(Key.DirectionRight)
    assertFocused("browse:all")
  }

  private fun pick(value: String) {
    var steps = 0
    while (focusedTag() != "value:$value" && steps++ < 30) press(Key.DirectionDown)
    assertFocused("value:$value")
    press(Key.DirectionCenter)
  }

  @Test fun togglingKeepsThePanelOpenAndTheFocusOnTheRow() {
    openMovies()
    val total = text("count")
    assertEquals("45 of 45 titles", total)
    press(Key.DirectionRight)
    press(Key.DirectionCenter)
    assertFocused("value:English")
    pick("Malayalam")
    assertFocused("value:Malayalam")
    rule.onNodeWithTag("facet:state").assertTextEquals("1 selected")
    // English keeps its own count: a facet does not narrow itself.
    assertEquals("Malayalam, 2 titles, selected", describe("value:Malayalam"))
    assertEquals("English, 40 titles", describe("value:English"))
    assertEquals("2 of 45 titles", text("count"))
    shot("filters_language_panel")
    press(Key.DirectionCenter)
    assertFocused("value:Malayalam")
    rule.onNodeWithTag("facet:state").assertTextEquals("Any")
    press(Key.DirectionCenter)
    back()
    assertFocused("facet:Language")
    rule.onNodeWithText("Language · Malayalam").assertExists()
    shot("filters_active")
  }

  @Test fun countsFollowTheOtherFiltersAndClearEmptiesOneFacet() {
    openMovies()
    press(Key.DirectionRight)
    press(Key.DirectionCenter)
    pick("Malayalam")
    back()
    // Both Malayalam films are of 2024.
    press(Key.DirectionRight)
    press(Key.DirectionCenter)
    assertFocused("value:2024")
    rule.onNodeWithTag("value:2024").assertContentDescriptionEquals("2024, 2 titles")
    rule.onNodeWithTag("value:2023").assertDoesNotExist()
    press(Key.DirectionCenter)
    press(Key.DirectionUp)
    assertFocused("facet:clear")
    press(Key.DirectionCenter)
    assertFocused("value:2024")
    rule.onNodeWithTag("facet:clear").assertDoesNotExist()
    back()
    assertFocused("facet:Year")
    rule.onNodeWithText("Language · Malayalam").assertExists()
    // Clear takes the rest off and leaves focus on the bar.
    press(Key.DirectionRight, 5)
    assertFocused("clear")
    press(Key.DirectionCenter)
    assertFocused("facet:Genre")
    assertEquals("45 of 45 titles", text("count"))
  }

  @Test fun titlesOfUnknownLanguageCanBeListed() {
    openMovies()
    press(Key.DirectionRight)
    press(Key.DirectionCenter)
    pick("Language unknown")
    back()
    assertEquals("1 of 45 titles", text("count"))
    rule.onNodeWithTag("grid:movie|thin ice society|2020").assertExists()
    rule.onNodeWithTag("grid:movie|the last orbit|2025").assertDoesNotExist()
  }

  @Test fun hideWatchedIsOneSwitch() {
    openMovies()
    press(Key.DirectionRight, 5)
    assertFocused("watched")
    press(Key.DirectionCenter)
    assertFocused("watched")
    assertEquals("43 of 45 titles", text("count"))
    press(Key.DirectionCenter)
    assertEquals("45 of 45 titles", text("count"))
  }

  @Test fun aLongListCanBeSearchedWithTheKeyboard() {
    openMovies()
    press(Key.DirectionRight, 2)
    press(Key.DirectionCenter)
    // Years are newest first.
    val first = focusedTag()
    press(Key.DirectionDown)
    assertTrue("$first ${focusedTag()}", first > focusedTag())
    press(Key.DirectionUp, 2)
    assertFocused("find")
    shot("filters_year_panel")
    press(Key.DirectionCenter)
    rule.onNodeWithTag("find:input").performTextInput("2013")
    settle()
    back()
    assertFocused("value:2013")
    rule.onNodeWithTag("value:2024").assertDoesNotExist()
    back()
    assertFocused("facet:Year")
  }

  @Test fun allTitlesListsFilmsAndSeriesOfEveryLanguage() {
    openAllTitles()
    shot("home_filters_tile")
    press(Key.DirectionCenter)
    assertFocused("facet:Genre")
    assertEquals("61 of 61 titles", text("count"))
    // World titles, a film and a series, are in it.
    rule.onNodeWithTag("grid:movie|monsoon letters|2024").assertExists()
    shot("all_titles")
    press(Key.DirectionUp)
    assertFocused("kind:All")
    press(Key.DirectionRight, 2)
    press(Key.DirectionCenter)
    assertFocused("kind:Series")
    assertEquals("16 of 61 titles", text("count"))
    rule.onNodeWithTag("grid:series|seoul after dark|").assertExists()
    press(Key.DirectionLeft)
    press(Key.DirectionCenter)
    assertEquals("45 of 61 titles", text("count"))
    press(Key.DirectionLeft, 2)
    // A page of its own, without the rail: focus stays on the first chip.
    assertFocused("kind:All")
    back()
    assertFocused("browse:all")
  }
}
