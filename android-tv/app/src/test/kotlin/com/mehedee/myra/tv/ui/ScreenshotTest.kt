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
    shot("home")
  }

  @Test
  fun homeRows() {
    launch()
    press(Key.DirectionDown, 8)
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
    press(Key.DirectionDown, 8)
    longPressOk()
    shot("context_menu")
  }

  @Test
  fun titlePage() {
    launch()
    press(Key.DirectionDown, 8)
    press(Key.DirectionCenter)
    assertFocused("btn:play")
    shot("title_page")
  }

  @Test
  fun seriesPage() {
    launch()
    press(Key.DirectionRight)
    press(Key.DirectionCenter)
    shot("series_page")
  }

  /** The Browse tiles, a tile's page, and the category rows further down. */
  @Test
  fun homeCategories() {
    launch()
    press(Key.DirectionDown, 4)
    assertFocused("browse:english-movies")
    press(Key.DirectionRight)
    shot("home_browse_tiles")
    press(Key.DirectionCenter)
    shot("category_page")
    press(Key.DirectionUp)
    press(Key.DirectionCenter)
    // Its rule stands in the panel.
    shot("category_panel")
    rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
    settle()
    rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
    settle()
    press(Key.DirectionDown, 8)
    shot("home_category_rows")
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
