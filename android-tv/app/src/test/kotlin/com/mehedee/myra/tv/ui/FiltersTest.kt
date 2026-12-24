@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.mehedee.myra.tv.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import com.mehedee.myra.tv.ui.model.BrowseSort
import com.mehedee.myra.tv.ui.model.LibraryUiSource
import com.mehedee.myra.tv.ui.model.TitleKind
import com.mehedee.myra.tv.ui.sample.SampleLibrary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val LAST_ORBIT = "grid:movie|the last orbit|2025"

/** The grid of All movies and All titles, its one button, and the panel behind it. */
class FiltersTest : TvTest() {
  private fun focusedTag(): String = rule.onNode(isFocused()).fetchSemanticsNode().config[SemanticsProperties.TestTag]
  private fun text(tag: String) = rule.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.Text].first().text
  private fun describe(tag: String) =
    rule.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.ContentDescription].first()

  private fun back() {
    rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
    settle()
  }

  /** From Movies: past the first row to the tiles, whose first one is the whole list. */
  private fun openAllMovies(source: LibraryUiSource = SampleLibrary()) {
    launch(source)
    press(Key.DirectionLeft)
    press(Key.DirectionDown)
    press(Key.DirectionCenter)
    press(Key.DirectionDown, 2)
    assertFocused("genres:all")
    press(Key.DirectionCenter)
    assertFocused(LAST_ORBIT)
  }

  /** Up and to the right leads to the button from any poster of the first row. */
  private fun openPanel() {
    if (focusedTag() != "filter") press(Key.DirectionUp)
    assertFocused("filter")
    press(Key.DirectionCenter)
    assertFocused("panel:sort")
  }

  private fun down(tag: String) {
    var steps = 0
    while (focusedTag() != tag && steps++ < 40) press(Key.DirectionDown)
    assertFocused(tag)
  }

  private fun openFacet(name: String) {
    down("panel:$name")
    press(Key.DirectionCenter)
  }

  private fun pick(value: String) {
    down("value:$value")
    press(Key.DirectionCenter)
  }

  @Test fun allMoviesHasOneLineOneButtonAndPostersRightUnderIt() {
    openAllMovies()
    assertEquals("All movies", text("page:title"))
    assertEquals("45 titles", text("count"))
    val top = rule.onNodeWithTag(LAST_ORBIT).getUnclippedBoundsInRoot().top
    assertTrue("$top", top <= 100.dp)
    shot("all_movies")
    press(Key.DirectionUp)
    assertFocused("filter")
    press(Key.DirectionDown)
    assertTrue(focusedTag(), focusedTag().startsWith("grid:"))
  }

  @Test fun togglingKeepsThePanelOpenAndTheFocusOnTheRow() {
    openAllMovies()
    openPanel()
    shot("filter_panel")
    openFacet("Language")
    assertFocused("value:English")
    pick("Malayalam")
    assertFocused("value:Malayalam")
    assertEquals("1 selected", text("facet:state"))
    // English keeps its own count: a facet does not narrow itself.
    assertEquals("Malayalam, 2 titles, selected", describe("value:Malayalam"))
    assertEquals("English, 40 titles", describe("value:English"))
    assertEquals("2 of 45 · Malayalam", text("count"))
    shot("filter_language")
    press(Key.DirectionCenter)
    assertFocused("value:Malayalam")
    assertEquals("Any", text("facet:state"))
    press(Key.DirectionCenter)
    // Back to the row the list was opened from, then to the button.
    back()
    assertFocused("panel:Language")
    assertEquals("Language, Malayalam", describe("panel:Language"))
    back()
    assertFocused("filter")
    rule.onNodeWithText("Filter and sort · 1").assertExists()
  }

  @Test fun countsFollowTheOtherFiltersAndClearEmptiesOneFacet() {
    openAllMovies()
    openPanel()
    openFacet("Language")
    pick("Malayalam")
    back()
    // Both Malayalam films are of 2024. A decade stands before its years.
    openFacet("Year")
    assertFocused("value:2020s")
    assertEquals("2024, 2 titles", describe("value:2024"))
    rule.onNodeWithTag("value:2023").assertDoesNotExist()
    pick("2024")
    assertEquals("2 of 45 · Malayalam, 2024", text("count"))
    press(Key.DirectionUp, 2)
    assertFocused("facet:clear")
    press(Key.DirectionCenter)
    assertTrue(focusedTag(), focusedTag().startsWith("value:"))
    rule.onNodeWithTag("facet:clear").assertDoesNotExist()
    back()
    assertFocused("panel:Year")
    assertEquals("Language, Malayalam", describe("panel:Language"))
  }

  @Test fun clearAllEmptiesEverythingAndMovesToTheFirstRow() {
    openAllMovies()
    openPanel()
    rule.onNodeWithTag("panel:clear").assertDoesNotExist()
    openFacet("Genre")
    pick("Drama")
    back()
    down("panel:watched")
    press(Key.DirectionCenter)
    assertFocused("panel:watched")
    down("panel:clear")
    press(Key.DirectionCenter)
    assertFocused("panel:sort")
    rule.onNodeWithTag("panel:clear").assertDoesNotExist()
    assertEquals("45 titles", text("count"))
    back()
    assertFocused("filter")
    rule.onNodeWithText("Filter and sort").assertExists()
  }

  @Test fun titlesOfUnknownLanguageCanBeListed() {
    openAllMovies()
    openPanel()
    openFacet("Language")
    pick("Language unknown")
    back()
    back()
    assertEquals("1 of 45 · Language unknown", text("count"))
    rule.onNodeWithTag("grid:movie|thin ice society|2020").assertExists()
    rule.onNodeWithTag(LAST_ORBIT).assertDoesNotExist()
  }

  @Test fun hideWatchedIsOneSwitch() {
    openAllMovies()
    openPanel()
    down("panel:watched")
    press(Key.DirectionCenter)
    assertFocused("panel:watched")
    assertEquals("43 of 45 · not watched", text("count"))
    press(Key.DirectionCenter)
    assertEquals("45 titles", text("count"))
  }

  @Test fun aLongListCanBeSearchedWithTheKeyboard() {
    openAllMovies()
    openPanel()
    openFacet("Year")
    assertFocused("value:2020s")
    press(Key.DirectionDown)
    assertFocused("value:2025")
    press(Key.DirectionUp, 2)
    assertFocused("find")
    press(Key.DirectionCenter)
    rule.onNodeWithTag("find:input").performTextInput("2013")
    settle()
    back()
    assertFocused("value:2013")
    rule.onNodeWithTag("value:2024").assertDoesNotExist()
    back()
    assertFocused("panel:Year")
  }

  @Test fun theSortIsChosenInThePanelAndRemembered() {
    val saved = ArrayList<Triple<TitleKind, BrowseSort, Boolean>>()
    openAllMovies(object : LibraryUiSource by SampleLibrary() {
      override suspend fun browseSort(kind: TitleKind) = saved.lastOrNull()?.second ?: BrowseSort.RECENT
      override suspend fun saveBrowseSort(kind: TitleKind, sort: BrowseSort, reverse: Boolean) {
        saved += Triple(kind, sort, reverse)
      }
    })
    openPanel()
    press(Key.DirectionCenter)
    assertFocused("panel:sort:RECENT")
    down("panel:sort:NAME")
    press(Key.DirectionCenter)
    assertFocused("panel:sort:NAME")
    assertEquals(Triple(TitleKind.Movie, BrowseSort.NAME, false), saved.last())
    press(Key.DirectionDown)
    press(Key.DirectionCenter)
    assertEquals(Triple(TitleKind.Movie, BrowseSort.NAME, true), saved.last())
    back()
    assertFocused("panel:sort")
    assertEquals("Sort, A–Z, reversed", describe("panel:sort"))
    // The order is not a filter.
    back()
    rule.onNodeWithText("Filter and sort").assertExists()
  }

  @Test fun filtersEndWithThePageButSurviveATitlePage() {
    openAllMovies()
    openPanel()
    openFacet("Genre")
    pick("Drama")
    back()
    back()
    press(Key.DirectionDown)
    val card = focusedTag()
    press(Key.DirectionCenter)
    assertFocused("btn:play")
    back()
    assertFocused(card)
    rule.onNodeWithText("Filter and sort · 1").assertExists()
    back()
    assertFocused("genres:all")
    press(Key.DirectionCenter)
    assertEquals("45 titles", text("count"))
    rule.onNodeWithText("Filter and sort").assertExists()
  }

  @Test fun aFilterThatFindsNothingOffersToClearIt() {
    openAllMovies()
    openPanel()
    openFacet("Language")
    pick("Malayalam")
    back()
    // The other facets list only what is left, so a dead end needs a second viewer: mark both watched.
    down("panel:watched")
    press(Key.DirectionCenter)
    back()
    listOf("movie|winter song|2024", "movie|paper boats|2024").forEach { rule.onNodeWithTag("grid:$it").assertExists() }
    repeat(2) {
      press(Key.DirectionDown)
      if (focusedTag().startsWith("grid:")) {
        longPressOk()
        choose("Mark watched")
      }
    }
    rule.onNodeWithText("No matches").assertExists()
    assertTrue(focusedTag(), focusedTag() == "filter" || focusedTag() == "clear")
    if (focusedTag() == "filter") press(Key.DirectionDown)
    assertFocused("clear")
    press(Key.DirectionCenter)
    assertEquals("45 titles", text("count"))
    assertFocused("filter")
  }

  @Test fun allTitlesListsFilmsAndSeriesOfEveryLanguage() {
    launch()
    press(Key.DirectionDown, 3)
    var steps = 0
    while (focusedTag() != "browse:all" && steps++ < 12) press(Key.DirectionRight)
    assertFocused("browse:all")
    press(Key.DirectionCenter)
    assertFocused(LAST_ORBIT)
    assertEquals("61 titles", text("count"))
    // World titles, a film and a series, are in it.
    rule.onNodeWithTag("grid:movie|monsoon letters|2024").assertExists()
    openPanel()
    openFacet("Kind")
    pick("Series")
    assertEquals("16 of 61 · Series", text("count"))
    // One at a time.
    press(Key.DirectionUp)
    press(Key.DirectionCenter)
    assertEquals("45 of 61 · Movies", text("count"))
    back()
    back()
    back()
    assertFocused("browse:all")
  }

  @Test fun aGenrePageCountsWhatItsTileSays() {
    launch()
    press(Key.DirectionLeft)
    press(Key.DirectionDown)
    press(Key.DirectionCenter)
    press(Key.DirectionDown, 2)
    press(Key.DirectionRight)
    val tile = describe(focusedTag())
    press(Key.DirectionCenter)
    assertEquals(tile, "${text("page:title")}, ${text("count")}")
    // The genre is the page, so nothing is on.
    rule.onNodeWithText("Filter and sort").assertExists()
    openPanel()
    // Films only: there is nothing to choose between.
    assertFalse(rule.onAllNodesWithTag("panel:Kind").fetchSemanticsNodes().isNotEmpty())
  }
}
