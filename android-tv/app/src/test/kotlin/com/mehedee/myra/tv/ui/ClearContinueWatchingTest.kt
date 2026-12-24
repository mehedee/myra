@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.mehedee.myra.tv.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import com.mehedee.myra.tv.ui.model.TitleCard
import com.mehedee.myra.tv.ui.sample.SampleLibrary
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Clear Continue Watching in Settings, one title's removal in its menu, and the groups of Settings. */
class ClearContinueWatchingTest : TvTest() {
  private val source = SampleLibrary()
  private fun started(): List<TitleCard> =
    runBlocking { source.home().first() }.rows.flatMap { it.items }.filter { it.resume != null }.distinctBy { it.id }

  private fun openSettings() {
    launch(source)
    press(Key.DirectionLeft)
    press(Key.DirectionDown, 6)
    press(Key.DirectionCenter)
    assertFocused("settings:Sources")
  }

  @Test fun settingsAreGroupedAndEveryRowIsReachable() {
    openSettings()
    val rows = listOf(
      "Sources", "Metadata", "Needs Attention", "Player", "Subtitles", "Home", "Import from Mac", "Back up to phone",
      "Insights", "Clear Continue Watching", "About",
    )
    for (row in rows.drop(1)) {
      press(Key.DirectionDown)
      assertFocused("settings:$row")
      if (row == "Insights") {
        rule.onNodeWithText("Data").assertIsDisplayed()
        shot("settings_data")
      }
    }
    press(Key.DirectionUp, rows.size - 1)
    assertFocused("settings:Sources")
    rule.onNodeWithText("Library").assertIsDisplayed()
  }

  @Test fun clearingAsksFirst() {
    val before = started()
    assertTrue(before.isNotEmpty())
    openSettings()
    rule.onNodeWithTag("settings:Clear Continue Watching").performSemanticsAction(SemanticsActions.RequestFocus)
    settle()
    press(Key.DirectionCenter)
    rule.onNodeWithText("Your files, watched marks, watchlist and collections stay.").assertIsDisplayed()
    shot("clear_continue_watching")
    press(Key.DirectionCenter)
    assertEquals("Keep comes first", before, started())
    assertFocused("settings:Clear Continue Watching")
    press(Key.DirectionCenter)
    press(Key.DirectionDown)
    press(Key.DirectionCenter)
    assertTrue(started().isEmpty())
    assertFocused("settings:Clear Continue Watching")
  }

  @Test fun oneTitleIsRemovedFromItsMenu() {
    launch(source)
    val before = started()
    // Down the page to the first card that was started.
    var tag = ""
    for (step in 0..12) {
      press(Key.DirectionDown)
      tag = rule.onNode(isFocused()).fetchSemanticsNode().config.getOrElse(SemanticsProperties.TestTag) { "" }
      if (before.any { tag.endsWith(it.id) }) break
    }
    val card = before.first { tag.endsWith(it.id) }
    longPressOk()
    rule.onNodeWithText("Remove from Continue Watching").performSemanticsAction(SemanticsActions.OnClick)
    settle()
    assertFalse(started().any { it.id == card.id })
    assertEquals(before.size - 1, started().size)
    rule.onNode(isFocused()).assertExists()
  }
}
