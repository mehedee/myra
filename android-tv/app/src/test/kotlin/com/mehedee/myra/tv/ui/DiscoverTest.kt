@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.mehedee.myra.tv.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import com.mehedee.myra.tv.ui.model.FranchiseCard
import com.mehedee.myra.tv.ui.model.KindFeed
import com.mehedee.myra.tv.ui.model.LibraryUiSource
import com.mehedee.myra.tv.ui.model.TitleKind
import com.mehedee.myra.tv.ui.sample.SampleLibrary
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Movies and Series: one suggestion, and rows below it. */
class DiscoverTest : TvTest() {
  private fun focusedTag(): String = rule.onNode(isFocused()).fetchSemanticsNode().config[SemanticsProperties.TestTag]

  private fun heroTitle() = rule.onNodeWithTag("hero:title").fetchSemanticsNode().config[SemanticsProperties.Text].single().text

  private fun back() {
    rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
    settle()
  }

  private fun open(kind: TitleKind, source: LibraryUiSource = SampleLibrary()) {
    launch(source)
    press(Key.DirectionLeft)
    press(Key.DirectionDown, if (kind == TitleKind.Movie) 1 else 2)
    press(Key.DirectionCenter)
  }

  /** Only the first [count] picks. */
  private fun picks(count: Int) = SampleLibrary().let { sample ->
    object : LibraryUiSource by sample {
      override fun discover(kind: TitleKind) = sample.discover(kind).map { it.copy(picks = it.picks.take(count)) }
    }
  }

  @Test fun moviesOpensOnPlayWithOneReasonAndNoFilters() {
    open(TitleKind.Movie)
    assertFocused("hero:play")
    rule.onNodeWithText("A film for tonight").assertExists()
    assertEquals("The Last Orbit", heroTitle())
    rule.onNodeWithTag("hero:reason").assertExists()
    rule.onNodeWithTag("filter").assertDoesNotExist()
    shot("movies_discovery")
    press(Key.DirectionCenter)
    assertEquals("movie|the last orbit|2025" to null, played.single())
  }

  @Test fun theRowsFollowUnderTheHero() {
    open(TitleKind.Movie)
    press(Key.DirectionDown)
    assertTrue(focusedTag(), focusedTag().startsWith("topPicks:"))
    press(Key.DirectionDown)
    assertFocused("genres:all")
    press(Key.DirectionRight)
    shot("movies_discovery_rows")
    press(Key.DirectionDown)
    assertTrue(focusedTag(), focusedTag().startsWith("because:"))
    back()
    assertFocused("hero:play")
    // From the hero, Back leaves for Home.
    back()
    assertEquals("Ember Tide", heroTitle())
  }

  @Test fun suggestAnotherKeepsItsFocusAndShowsEveryPickBeforeOneComesBack() {
    open(TitleKind.Movie, picks(3))
    press(Key.DirectionRight)
    assertFocused("hero:another")
    val all = runBlocking { SampleLibrary().discover(TitleKind.Movie).first().picks.take(3).map { it.title } }
    val shown = ArrayList<String>()
    repeat(3) {
      shown += heroTitle()
      press(Key.DirectionCenter)
      assertFocused("hero:another")
    }
    assertEquals(all, shown)
    assertEquals(all.first(), heroTitle())
    rule.onNodeWithText("You have seen every suggestion, so from the start").assertExists()
    // The next one is not the same again.
    press(Key.DirectionCenter)
    assertNotEquals(all.first(), heroTitle())
  }

  @Test fun theSuggestionStaysAfterItsPage() {
    open(TitleKind.Movie)
    press(Key.DirectionRight)
    press(Key.DirectionCenter)
    assertNotEquals("The Last Orbit", heroTitle())
    press(Key.DirectionRight)
    assertFocused("hero:details")
    press(Key.DirectionCenter)
    assertFocused("btn:play")
    back()
    assertFocused("hero:details")
    assertNotEquals("The Last Orbit", heroTitle())
  }

  @Test fun aSinglePickHasNoOther() {
    open(TitleKind.Movie, picks(1))
    rule.onNodeWithTag("hero:another").assertDoesNotExist()
    press(Key.DirectionRight)
    assertFocused("hero:details")
  }

  @Test fun notTonightMovesToTheNextSuggestion() {
    open(TitleKind.Movie)
    longPressOk()
    choose("Not tonight")
    assertFocused("hero:play")
    assertNotEquals("The Last Orbit", heroTitle())
  }

  @Test fun withoutAPickThePageStartsOnItsTiles() {
    val sample = SampleLibrary()
    open(TitleKind.Movie, object : LibraryUiSource by sample {
      override fun discover(kind: TitleKind) = sample.discover(kind).map { feed -> KindFeed(emptyList(), feed.rows.filter { it.id == "genres" }) }
    })
    assertFocused("genres:all")
    press(Key.DirectionLeft)
    assertFocused("rail:movies")
  }

  @Test fun anEmptyLibrarySaysSo() {
    open(TitleKind.Series, object : LibraryUiSource by SampleLibrary() {
      override fun discover(kind: TitleKind) = flowOf(KindFeed(emptyList(), emptyList()))
    })
    rule.onNodeWithText("No series yet").assertExists()
    assertFocused("discover:empty")
  }

  @Test fun seriesHasItsOwnSuggestionAndNoFranchises() {
    open(TitleKind.Series, SampleLibrary(withFranchises = true))
    assertFocused("hero:play")
    rule.onNodeWithText("A series for tonight").assertExists()
    shot("series_discovery")
    var last = ""
    while (focusedTag() != last) {
      last = focusedTag()
      press(Key.DirectionDown)
      assertNotEquals("franchises", focusedTag().substringBefore(':'))
    }
  }

  @Test fun seeAllOpensTheTitlesOfTheRow() {
    open(TitleKind.Movie)
    press(Key.DirectionDown)
    var steps = 0
    while (focusedTag() != "topPicks:all" && steps++ < 24) press(Key.DirectionRight)
    press(Key.DirectionCenter)
    rule.onNodeWithTag("page:title").assertExists()
    rule.onNodeWithText("Top picks for you").assertExists()
    rule.onNodeWithText("Filter and sort").assertExists()
    back()
    assertFocused("topPicks:all")
  }

  @Test fun franchisesNeedSixForARow() {
    fun source(count: Int) = SampleLibrary(withFranchises = true).let { sample ->
      object : LibraryUiSource by sample {
        override fun homeFranchises() = sample.franchises().map { it.take(count) }
        override fun hiddenFranchises() = flowOf(emptyList<FranchiseCard>())
      }
    }
    open(TitleKind.Movie, source(5))
    press(Key.DirectionDown, 12)
    rule.onNodeWithTag("franchises:orbital").assertDoesNotExist()
  }

  @Test fun theFranchisesRowIsTheLastOne() {
    open(TitleKind.Movie, SampleLibrary(withFranchises = true))
    press(Key.DirectionDown, 12)
    assertFocused("franchises:orbital")
  }
}
