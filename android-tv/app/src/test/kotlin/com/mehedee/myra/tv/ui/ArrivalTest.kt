@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.mehedee.myra.tv.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import com.mehedee.myra.tv.ui.model.FranchiseLink
import com.mehedee.myra.tv.ui.model.HomeFeed
import com.mehedee.myra.tv.ui.model.KindFeed
import com.mehedee.myra.tv.ui.model.LibraryBuild
import com.mehedee.myra.tv.ui.model.LibraryUiSource
import com.mehedee.myra.tv.ui.model.ResumeInfo
import com.mehedee.myra.tv.ui.model.TitleKind
import com.mehedee.myra.tv.ui.sample.SampleLibrary
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a page shows when it opens, and who has the focus then. */
class ArrivalTest : TvTest() {
  private val sample = SampleLibrary()
  private val orbit = "movie|the last orbit|2025"
  private val long = "The Assassination of Jesse James by the Coward Robert Ford"
  private val words = "One astronaut has a final chance to bring the lost crew of the Kepler home. ".repeat(6)

  private fun focusedTag(): String = rule.onNode(isFocused()).fetchSemanticsNode().config.getOrNull(SemanticsProperties.TestTag).orEmpty()

  private fun until(key: Key, limit: Int = 30, holds: () -> Boolean) {
    var steps = 0
    while (!holds() && steps++ < limit) press(key)
    assertTrue(focusedTag(), holds())
  }

  private fun assertInView(what: String, bounds: DpRect) =
    assertTrue("$what at ${bounds.top} to ${bounds.bottom}", bounds.top >= 27.dp && bounds.bottom <= 513.dp)

  // Title page

  private fun openFilm(source: LibraryUiSource) {
    launch(source)
    until(Key.DirectionDown) { focusedTag() == "recent:$orbit" }
    press(Key.DirectionCenter)
    assertFocused("btn:play")
  }

  /** The hero as it stands at rest: nothing of it is cut off. */
  private fun assertHeroIsWhole(title: String) {
    assertInView("label", rule.onAllNodesWithText("New on your servers")[0].getUnclippedBoundsInRoot())
    assertInView("title", rule.onNodeWithText(title).getUnclippedBoundsInRoot())
    assertInView("play", rule.onNodeWithTag("btn:play").getUnclippedBoundsInRoot())
    assertInView("end", rule.onNodeWithText("ends", substring = true).getUnclippedBoundsInRoot())
  }

  @Test fun aFilmOpensWithItsWholeHero() {
    openFilm(sample)
    assertHeroIsWhole("The Last Orbit")
  }

  /** A title of two lines, both lines of facts, a reason, a franchise, a tagline and a long overview. */
  @Test fun theLongestHeroOfAFilmFitsToo() {
    openFilm(object : LibraryUiSource by sample {
      override fun title(titleId: String) = sample.title(titleId).map { detail ->
        detail?.copy(
          card = detail.card.copy(title = long, synopsis = words, resume = ResumeInfo(detail.versions.first().id, .4f, 74)), description = words,
        )
      }
      override fun titleFranchises(titleId: String) = flowOf(listOf(FranchiseLink("orbital", "Orbital Universe", 5, 12)))
    })
    rule.onNodeWithTag("franchise:link").assertExists()
    assertHeroIsWhole(long)
    shot("title_page_longest")
  }

  @Test fun backUpFromTheRowsShowsTheWholeHeroAgain() {
    openFilm(sample)
    press(Key.DirectionDown, 2)
    assertEquals("a tile of More like this", "", focusedTag())
    until(Key.DirectionUp) { focusedTag() == "btn:play" }
    assertHeroIsWhole("The Last Orbit")
  }

  @Test fun aSeriesOpensWithItsWholeHeroAndItsEpisode() {
    launch(object : LibraryUiSource by sample {
      override fun title(titleId: String) = sample.title(titleId).map { detail ->
        detail?.copy(card = detail.card.copy(title = long, synopsis = words), description = words)
      }
    })
    // Details of the hero, a series.
    press(Key.DirectionRight)
    press(Key.DirectionCenter)
    assertTrue(focusedTag(), focusedTag().startsWith("ep:"))
    assertInView("title", rule.onNodeWithText(long).getUnclippedBoundsInRoot())
    assertInView("episode", rule.onNode(isFocused()).getUnclippedBoundsInRoot())
  }

  // Waiting screens

  private inner class Building : LibraryUiSource by sample {
    val home = MutableStateFlow<HomeFeed?>(null)
    val movies = MutableStateFlow<KindFeed?>(null)
    val build = MutableStateFlow<LibraryBuild?>(LibraryBuild(12_400, 31_498))
    override fun home() = home.filterNotNull()
    override fun discover(kind: TitleKind) = if (kind == TitleKind.Movie) movies.filterNotNull() else sample.discover(kind)
    override fun libraryBuild() = build
    fun finish() {
      rule.runOnUiThread {
        build.value = null
        home.value = runBlocking { sample.home().first() }
        movies.value = runBlocking { sample.discover(TitleKind.Movie).first() }
      }
      settle()
    }
  }

  @Test fun aPageThatReplacesTheBuildingScreenLeavesTheFocusInTheRail() {
    val source = Building()
    launch(source)
    press(Key.DirectionLeft)
    press(Key.DirectionDown)
    press(Key.DirectionCenter)
    rule.onNodeWithTag("building").assertIsDisplayed()
    assertFocused("rail:movies")
    source.finish()
    assertFocused("rail:movies")
    press(Key.DirectionCenter)
    // OK on the open page enters it, and plays nothing.
    assertEquals(emptyList<Any>(), played)
    assertFocused("hero:play")
  }

  @Test fun homeLeavesTheFocusInTheRailToo() {
    val source = Building()
    launch(source)
    press(Key.DirectionLeft)
    press(Key.DirectionDown)
    source.finish()
    assertFocused("rail:movies")
    press(Key.DirectionRight)
    assertFocused("hero:play")
  }

  /** A page that is only slow takes the focus when it comes, unless the viewer went on in the rail. */
  @Test fun aSlowPageTakesTheFocusOnlyFromAViewerWhoWaits() {
    val gate = MutableStateFlow(false)
    launch(object : LibraryUiSource by sample {
      override fun discover(kind: TitleKind) = flow {
        gate.first { it }
        emitAll(sample.discover(kind))
      }
    })
    press(Key.DirectionLeft)
    press(Key.DirectionDown)
    press(Key.DirectionCenter)
    press(Key.DirectionDown)
    rule.runOnUiThread { gate.value = true }
    settle()
    assertFocused("rail:series")
    rule.runOnUiThread { gate.value = false }
    press(Key.DirectionCenter)
    assertFocused("rail:series")
    rule.runOnUiThread { gate.value = true }
    settle()
    assertFocused("hero:play")
  }

  // Menus

  @Test fun noLabelOfACardMenuIsCutOff() {
    launch(sample)
    until(Key.DirectionDown) { focusedTag().startsWith("upnext:") }
    longPressOk()
    val menu = rule.onNode(androidx.compose.ui.test.hasText("Remove from Continue Watching", substring = true), useUnmergedTree = true)
    val layouts = ArrayList<androidx.compose.ui.text.TextLayoutResult>()
    menu.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action!!(layouts)
    assertTrue(!layouts.first().hasVisualOverflow)
    shot("context_menu_started")
  }
}
