@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.mehedee.myra.tv.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import com.mehedee.myra.tv.ui.model.HomeChoice
import com.mehedee.myra.tv.ui.model.HomeChoices
import com.mehedee.myra.tv.ui.model.HomeCustomiser
import com.mehedee.myra.tv.ui.model.LibraryUiSource
import com.mehedee.myra.tv.ui.sample.SampleLibrary
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Test

class CustomiseHomeTest : TvTest() {
  private class Source(sample: SampleLibrary = SampleLibrary()) : LibraryUiSource by sample, HomeCustomiser {
    val choices = MutableStateFlow(
      HomeChoices(
        listOf(
          HomeChoice("tonight", "Tonight", false, true),
          HomeChoice("continueWatching", "Continue Watching", false, true, canMoveDown = true),
          HomeChoice("recent", "Recently Added", false, false, canMoveUp = true),
        ),
        listOf(
          HomeChoice("anime", "Anime", true, true, pinned = true),
          HomeChoice("english-movies", "English Movies", true, true, canMoveDown = true),
          HomeChoice("tv-series", "TV Series", true, true, canMoveUp = true),
        ),
      ),
    )
    val done = ArrayList<String>()
    override fun homeChoices() = choices
    override suspend fun setHomeShown(choice: HomeChoice, shown: Boolean) { done.add("shown ${choice.id} $shown") }
    override suspend fun moveHomeChoice(choice: HomeChoice, offset: Int) { done.add("move ${choice.id} $offset") }
    override suspend fun setHomePinned(id: String, pinned: Boolean) { done.add("pin $id $pinned") }
    override suspend fun resetHome() { done.add("reset") }
  }

  @Test
  fun customiseHomeWithTheRemote() {
    val source = Source()
    launch(source)
    // Home, then the rail down to Settings.
    press(Key.DirectionLeft)
    press(Key.DirectionDown, 6)
    press(Key.DirectionCenter)
    press(Key.DirectionRight)
    rule.onNodeWithTag("settings:Home").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
    settle()
    press(Key.DirectionCenter)
    assertFocused("home:section:tonight")
    press(Key.DirectionDown)
    press(Key.DirectionCenter)
    press(Key.DirectionDown)
    press(Key.DirectionCenter)
    assertFocused("home:section:continueWatching")
    press(Key.DirectionDown, 2)
    press(Key.DirectionCenter)
    rule.onNodeWithText("Unpin").assertExists()
    press(Key.DirectionDown)
    press(Key.DirectionCenter)
    assertEquals(listOf("move continueWatching 1", "pin anime false"), source.done)
    shot("customise_home")
  }
}
