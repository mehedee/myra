@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.mehedee.myra.tv.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import com.mehedee.myra.tv.R
import com.mehedee.myra.tv.ui.model.artOf
import com.mehedee.myra.tv.ui.model.LibraryUiSource
import com.mehedee.myra.tv.ui.sample.SampleLibrary
import kotlinx.coroutines.flow.map
import org.junit.Assert.assertEquals
import org.junit.Test

/** Home with one backdrop, the poster fallback, the focused card, language badges and the title page. */
class HomeHeroTest : TvTest() {
  private val orbit = "recent:movie|the last orbit|2025"

  /** A hero without a backdrop: its poster stands sharp in the place of the picture, cropped to it. */
  private fun posterOnly(): LibraryUiSource {
    val base = SampleLibrary()
    val poster = artOf("The Last Orbit", drawable = R.drawable.sample_orbit_poster)
    return object : LibraryUiSource by base {
      override fun home() = base.home().map { feed ->
        feed.copy(hero = feed.hero?.let { hero ->
          hero.copy(card = hero.card.copy(poster = poster, backdrop = poster))
        })
      }
    }
  }

  private fun withoutTrailer(): LibraryUiSource {
    val base = SampleLibrary()
    return object : LibraryUiSource by base {
      override fun title(titleId: String) = base.title(titleId).map { it?.copy(hasTrailer = false) }
    }
  }

  @Test fun homeDrawsOneBackdropPicture() {
    launch()
    assertFocused("hero:play")
    // One region, also while focus moves down and the picture changes.
    assertEquals(1, rule.onAllNodes(hasTestTag("hero:art")).fetchSemanticsNodes().size)
    press(Key.DirectionDown, 2)
    press(Key.DirectionRight)
    assertEquals(1, rule.onAllNodes(hasTestTag("hero:art")).fetchSemanticsNodes().size)
  }

  @Test fun heroWithOnlyAPosterShowsItSharp() {
    launch(posterOnly())
    assertFocused("hero:play")
    shot("home_hero_poster_fallback")
  }

  @Test fun theFocusedPosterIsRingedAndItsRowStaysPut() {
    launch()
    press(Key.DirectionDown, 6)
    assertFocused(orbit)
    shot("home_card_focus")
  }

  /** Posters stay clean: the languages are on the title page, and only the focused poster shows its name. */
  @Test fun aRowOfPostersHasNoBadgesAndOneName() {
    launch()
    press(Key.DirectionDown, 6)
    rule.onNodeWithTag(orbit).assertIsFocused()
    rule.onAllNodesWithText("English · Hindi").assertCountEquals(0)
    rule.onAllNodesWithText("Dual audio").assertCountEquals(0)
    // The header and the caption of the focused poster.
    rule.onAllNodesWithText("The Last Orbit").assertCountEquals(2)
    press(Key.DirectionRight)
    rule.onAllNodesWithText("The Last Orbit").assertCountEquals(0)
  }

  @Test fun theTitlePageNamesTheLanguagesAndWhatPlays() {
    launch()
    press(Key.DirectionDown, 6)
    press(Key.DirectionCenter)
    assertFocused("btn:play")
    rule.onNodeWithTag("languages").assertExists()
    rule.onNodeWithText("English · Hindi").assertExists()
    rule.onNodeWithText("English · Bangla").assertExists()
    rule.onNodeWithText("Plays in English").assertExists()
    rule.onNodeWithText("Dual audio").assertExists()
    shot("title_page_languages")
  }

  @Test fun noTrailerLinkMeansNoTrailerButton() {
    launch(withoutTrailer())
    press(Key.DirectionDown, 6)
    press(Key.DirectionCenter)
    assertFocused("btn:play")
    rule.onNodeWithText("Trailer").assertDoesNotExist()
    // The other buttons close the gap: Right from Play reaches Versions, then Watchlist.
    press(Key.DirectionRight, 2)
    rule.onNodeWithText("Watchlist").assertIsFocused()
  }

  @Test fun aTrailerLinkShowsTheButton() {
    launch()
    press(Key.DirectionDown, 6)
    press(Key.DirectionCenter)
    rule.onNodeWithText("Trailer").assertExists()
  }
}
