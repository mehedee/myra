@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.mehedee.myra.tv.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import com.mehedee.myra.tv.ui.model.FixResult
import com.mehedee.myra.tv.ui.model.LibraryUiSource
import com.mehedee.myra.tv.ui.model.MatchFixer
import com.mehedee.myra.tv.ui.model.MatchOption
import com.mehedee.myra.tv.ui.model.TitleKind
import com.mehedee.myra.tv.ui.pages.FixForm
import com.mehedee.myra.tv.ui.pages.FoundMatches
import com.mehedee.myra.tv.ui.sample.SampleLibrary
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class FixMatchTest : TvTest() {
  private val orbit = "movie|the last orbit|2025"

  private class Fixer(private val sample: SampleLibrary = SampleLibrary()) : LibraryUiSource by sample, MatchFixer {
    var result: FixResult = FixResult.Rejected("These files would split into 2 titles.")
    var token = true
    val saved = ArrayList<List<Any?>>()
    val asked = ArrayList<String>()
    /** Holds search answers back while set. */
    var gate: CompletableDeferred<Unit>? = null
    override fun title(titleId: String) = sample.title(if (titleId == NEW) "movie|the last orbit|2025" else titleId)
    override suspend fun canSearchMatches() = token
    override suspend fun searchMatches(name: String, year: String?, kind: TitleKind): List<MatchOption> {
      asked.add(name)
      gate?.await()
      return (1..8).map { MatchOption(it, if (it == 1) name else "$name $it", "2025", kind, null) }
    }
    override suspend fun fixMatch(titleId: String, name: String, year: String?, kind: TitleKind, providerId: Int?): FixResult {
      saved.add(listOf(titleId, name, year, kind, providerId))
      return result
    }
  }

  private fun click(tag: String) {
    rule.onNodeWithTag(tag).requestFocusAndSettle()
    press(Key.DirectionCenter)
  }

  private fun androidx.compose.ui.test.SemanticsNodeInteraction.requestFocusAndSettle() {
    performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.RequestFocus)
    settle()
  }

  private fun openForm(fixer: Fixer) {
    launch(fixer)
    press(Key.DirectionDown, 7)
    press(Key.DirectionCenter)
    assertFocused("btn:play")
    rule.onNodeWithTag("btn:fix").requestFocusAndSettle()
    press(Key.DirectionCenter)
    assertFocused("fix:name")
  }

  @Test
  fun yearMustBeFourDigitsOrEmpty() {
    assertNull(FixForm("Dune", "", TitleKind.Movie).problem)
    assertNull(FixForm("Dune", "2021", TitleKind.Movie).problem)
    assertNotNull(FixForm("Dune", "21", TitleKind.Movie).problem)
    assertNotNull(FixForm("Dune", "3021", TitleKind.Movie).problem)
    assertNotNull(FixForm(" ", "2021", TitleKind.Movie).problem)
  }

  @Test
  fun aSplitKeepsTheFormOpenAndBackClosesIt() {
    val fixer = Fixer()
    openForm(fixer)
    press(Key.DirectionDown, 3)
    assertFocused("fix:find")
    press(Key.DirectionCenter)
    rule.onNodeWithTag("fix:option:5").assertExists()
    rule.onNodeWithTag("fix:option:6").assertDoesNotExist()
    shot("correct_match")
    click("fix:save")
    rule.onNodeWithText("These files would split into 2 titles.").assertExists()
    assertEquals(listOf(orbit, "The Last Orbit", "2025", TitleKind.Movie, null), fixer.saved.single())
    rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
    settle()
    rule.onNodeWithTag("fix").assertDoesNotExist()
    assertFocused("btn:fix")
  }

  @Test
  fun choosingATitleSavesItsIdAndOpensTheNewPage() {
    val fixer = Fixer()
    fixer.result = FixResult.Updated(NEW, TitleKind.Movie)
    openForm(fixer)
    click("fix:find")
    click("fix:option:0")
    assertEquals(listOf(orbit, "The Last Orbit", "2025", TitleKind.Movie, 1), fixer.saved.single())
    rule.onNodeWithTag("fix").assertDoesNotExist()
    rule.onNodeWithTag("btn:play").assertIsDisplayed()
    assertEquals("Match updated", org.robolectric.shadows.ShadowToast.getTextOfLatestToast())
  }

  @Test
  fun aLateAnswerForAChangedFormIsDropped() {
    val fixer = Fixer()
    val gate = CompletableDeferred<Unit>()
    fixer.gate = gate
    openForm(fixer)
    click("fix:find")
    click("fix:type")
    rule.runOnUiThread { gate.complete(Unit) }
    settle()
    rule.onNodeWithTag("fix:option:0").assertDoesNotExist()
  }

  @Test
  fun resultsBelongToTheFormThatAskedForThem() {
    val form = FixForm("Dune", "2021", TitleKind.Movie)
    val found = FoundMatches(form, emptyList())
    assertEquals(emptyList<MatchOption>(), found.optionsFor(form.copy(name = "Dune ")))
    assertNull(found.optionsFor(form.copy(name = "Dun")))
    assertNull(found.optionsFor(form.copy(year = "")))
    assertNull(found.optionsFor(form.copy(kind = TitleKind.Series)))
  }

  @Test
  fun withoutATokenThereIsNoSearch() {
    val fixer = Fixer()
    fixer.token = false
    openForm(fixer)
    rule.onNodeWithText("Add a TMDB token in Settings to search").assertExists()
    rule.onNodeWithTag("fix:find").assertDoesNotExist()
  }

  @Test
  fun theSeriesPageReachesTheFormWithTheRemote() {
    launch(Fixer())
    press(Key.DirectionRight, 5)
    press(Key.DirectionCenter)
    // Up from the episodes reaches the season tabs, and Up again the button.
    press(Key.DirectionUp, 5)
    assertFocused("season:4")
    press(Key.DirectionUp)
    assertFocused("btn:more")
    press(Key.DirectionCenter)
    // Note, quality, then Fix match.
    press(Key.DirectionDown, 2)
    shot("series_fix_match")
    press(Key.DirectionCenter)
    assertFocused("fix:name")
  }

  private companion object {
    const val NEW = "movie|renamed|2025"
  }
}
