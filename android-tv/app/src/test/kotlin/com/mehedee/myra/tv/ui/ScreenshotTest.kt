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
    press(Key.DirectionDown, 3)
    press(Key.DirectionRight, 2)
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
    press(Key.DirectionDown, 3)
    longPressOk()
    shot("context_menu")
  }

  @Test
  fun titlePage() {
    launch()
    press(Key.DirectionDown, 3)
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

  @Test
  fun emptyState() {
    val empty = object : LibraryUiSource by SampleLibrary() {
      override fun home() = flowOf(HomeFeed(null, emptyList()))
    }
    launch(empty)
    shot("empty_state")
  }
}
