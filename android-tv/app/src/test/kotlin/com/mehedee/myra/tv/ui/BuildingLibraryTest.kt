@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.mehedee.myra.tv.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import com.mehedee.myra.tv.ui.model.HomeFeed
import com.mehedee.myra.tv.ui.model.LibraryBuild
import com.mehedee.myra.tv.ui.model.LibraryUiSource
import com.mehedee.myra.tv.ui.sample.SampleLibrary
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import org.junit.Test

/** Home on the first launch after an install or update, before anything is ready to draw. */
class BuildingLibraryTest : TvTest() {
  private val never: Flow<HomeFeed> = flow { awaitCancellation() }

  private fun source(
    home: Flow<HomeFeed>,
    build: LibraryBuild? = LibraryBuild(12_400, 27_453),
    indexing: String? = null,
  ) = object : LibraryUiSource by SampleLibrary() {
    override fun home() = home
    override fun libraryBuild() = flowOf(build)
    override fun indexingStatus() = flowOf(indexing)
  }

  @Test
  fun saysWhatIsHappeningAndHowFarItHasGot() {
    launch(source(never, indexing = "Indexing 1,240 files"))
    rule.onNodeWithTag("building").assertIsDisplayed()
    rule.onNodeWithText("Building your library…").assertIsDisplayed()
    rule.onNodeWithText("Reading 12,400 of 27,453 titles").assertIsDisplayed()
    rule.onNodeWithText("This only happens once. Next time Home opens straight away.").assertIsDisplayed()
    // The network scan shows its own label beside the build.
    rule.onNodeWithText("Indexing 1,240 files").assertIsDisplayed()
    shot("building_library")
  }

  @Test
  fun beforeTheFirstCountItStillSaysSo() {
    launch(source(never, LibraryBuild(0, 0)))
    rule.onNodeWithText("Building your library…").assertIsDisplayed()
    rule.onNodeWithText("Getting ready…").assertIsDisplayed()
  }

  @Test
  fun theRailStaysUsable() {
    launch(source(never))
    press(Key.DirectionLeft)
    assertFocused("rail:home")
    press(Key.DirectionDown)
    assertFocused("rail:movies")
  }

  @Test
  fun neverShownOnceHomeHasRows() {
    launch(source(SampleLibrary().home()))
    rule.onNodeWithText("Building your library…").assertDoesNotExist()
    assertFocused("hero:play")
  }

  @Test
  fun neverShownWhenNoBuildRuns() {
    launch(source(never, build = null))
    rule.onNodeWithText("Building your library…").assertDoesNotExist()
  }

  @Test
  fun withoutSourcesTheAddSourcesStateStays() {
    launch(source(flowOf(HomeFeed(null, emptyList()))))
    rule.onNodeWithText("Building your library…").assertDoesNotExist()
    rule.onNodeWithText("Your library is empty").assertIsDisplayed()
  }
}
