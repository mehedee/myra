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
import com.mehedee.myra.tv.ui.model.FixResult
import com.mehedee.myra.tv.ui.model.LibraryPages
import com.mehedee.myra.tv.ui.model.LibraryUiSource
import com.mehedee.myra.tv.ui.model.MatchFixer
import com.mehedee.myra.tv.ui.model.MatchOption
import com.mehedee.myra.tv.ui.model.TitleKind
import com.mehedee.myra.tv.ui.sample.SampleLibrary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The two pages behind Settings: Needs Attention and Insights. */
class AttentionInsightsTest : TvTest() {
  private class Fixer(val sample: SampleLibrary) : LibraryUiSource by sample, LibraryPages, MatchFixer {
    override val collections get() = sample.collections
    override val attention get() = sample.attention
    override val insights get() = sample.insights
    override suspend fun clearContinueWatching(titleId: String?) = sample.clearContinueWatching(titleId)
    override suspend fun canSearchMatches() = false
    override suspend fun searchMatches(name: String, year: String?, kind: TitleKind) = emptyList<MatchOption>()
    override suspend fun fixMatch(titleId: String, name: String, year: String?, kind: TitleKind, providerId: Int?): FixResult =
      FixResult.Updated("movie|other|2020", kind)
  }

  private fun focusedTag(): String = rule.onNode(isFocused()).fetchSemanticsNode().config[SemanticsProperties.TestTag]

  private fun back() {
    rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
    settle()
  }

  private fun open(row: String, source: LibraryUiSource) {
    launch(source)
    press(Key.DirectionLeft)
    press(Key.DirectionDown, 6)
    press(Key.DirectionCenter)
    rule.onNodeWithTag("settings:$row").performSemanticsAction(SemanticsActions.RequestFocus)
    settle()
    press(Key.DirectionCenter)
  }

  @Test fun theGroupsShowTheirTitlesAndBackReturnsToTheRow() {
    open("Needs Attention", Fixer(SampleLibrary(waiting = 1_284)))
    assertFocused("attention:UNMATCHED")
    rule.onNodeWithTag("attention:waiting").assertIsDisplayed()
    shot("attention_waiting")
    press(Key.DirectionDown)
    assertFocused("attention:WRONG_MATCH")
    press(Key.DirectionRight)
    assertTrue(focusedTag().startsWith("attention:movie|"))
    shot("attention")
    press(Key.DirectionLeft)
    assertFocused("attention:WRONG_MATCH")
    press(Key.DirectionDown, 2)
    assertFocused("attention:DUPLICATE")
    press(Key.DirectionRight)
    press(Key.DirectionCenter)
    // Duplicates are settled on the title page.
    assertFocused("btn:play")
    back()
    assertTrue(focusedTag().startsWith("attention:movie|"))
    back()
    assertFocused("settings:Needs Attention")
  }

  @Test fun aFixReturnsToTheList() {
    open("Needs Attention", Fixer(SampleLibrary()))
    press(Key.DirectionRight)
    val row = focusedTag()
    press(Key.DirectionCenter)
    assertFocused("fix:name")
    back()
    assertEquals("Back closes the form", row, focusedTag())
    press(Key.DirectionCenter)
    rule.onNodeWithTag("fix:save").performSemanticsAction(SemanticsActions.OnClick)
    settle()
    assertEquals(row, focusedTag())
  }

  @Test fun insightsShowOnePeriodAtATime() {
    open("Insights", SampleLibrary())
    assertFocused("insights:period")
    rule.onNodeWithText("Hours per month").assertIsDisplayed()
    shot("insights")
    press(Key.DirectionCenter)
    press(Key.DirectionDown, 2)
    press(Key.DirectionCenter)
    assertFocused("insights:period")
    rule.onNodeWithText("Monthly hours are shown for a single year.").assertIsDisplayed()
    back()
    assertFocused("settings:Insights")
  }

  @Test fun withoutHistoryInsightsSayWhatWillAppear() {
    open("Insights", SampleLibrary(history = false))
    rule.onNodeWithText("No watch history yet").assertIsDisplayed()
    assertFocused("insights:period")
    shot("insights_empty")
  }
}
