@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.mehedee.myra.tv.ui

import androidx.compose.ui.input.key.Key
import com.mehedee.myra.tv.ui.model.HomeFeed
import com.mehedee.myra.tv.ui.model.LibraryUiSource
import com.mehedee.myra.tv.ui.sample.SampleLibrary
import kotlinx.coroutines.flow.flowOf
import org.junit.Test

class ScreenshotTest : TvTest() {
  @Test
  fun homeHero() {
    launch()
    assertFocused("hero:play")
    shot("home_hero")
  }

  @Test
  fun homeRows() {
    launch()
    press(Key.DirectionDown, 7)
    shot("home_row_focus")
  }

  @Test
  fun homeUpNext() {
    launch()
    press(Key.DirectionDown)
    press(Key.DirectionRight)
    shot("home_up_next")
  }

  @Test
  fun rail() {
    launch()
    press(Key.DirectionLeft)
    assertFocused("rail:home")
    shot("home_rail")
  }

  @Test
  fun contextMenu() {
    launch()
    press(Key.DirectionDown, 7)
    longPressOk()
    shot("context_menu")
  }

  @Test
  fun titlePage() {
    launch()
    press(Key.DirectionDown, 7)
    press(Key.DirectionCenter)
    assertFocused("btn:play")
    shot("title_page")
  }

  @Test
  fun seriesPage() {
    launch()
    press(Key.DirectionRight, 5)
    press(Key.DirectionCenter)
    shot("series_page")
  }

  /** The Browse tiles, a tile's page, and the category rows further down. */
  @Test
  fun homeCategories() {
    launch()
    press(Key.DirectionDown, 3)
    assertFocused("browse:english-movies")
    press(Key.DirectionRight)
    shot("home_browse_tiles")
    press(Key.DirectionCenter)
    shot("category_page")
    rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
    settle()
    press(Key.DirectionDown, 7)
    shot("home_category_rows")
  }

  @Test
  fun moviesChipsAndSort() {
    launch()
    press(Key.DirectionLeft)
    press(Key.DirectionDown)
    press(Key.DirectionCenter)
    shot("movies_chips")
    press(Key.DirectionUp, 3)
    press(Key.DirectionRight, 6)
    press(Key.DirectionLeft)
    assertFocused("sort")
    press(Key.DirectionCenter)
    shot("movies_sort")
  }

  @Test
  fun emptyState() {
    val empty = object : LibraryUiSource by SampleLibrary() {
      override fun home() = flowOf(HomeFeed(null, emptyList()))
    }
    launch(empty)
    shot("empty_state")
  }
}
