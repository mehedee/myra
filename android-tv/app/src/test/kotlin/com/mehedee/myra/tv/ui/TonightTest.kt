@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.mehedee.myra.tv.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import com.mehedee.myra.tv.core.recommend.TonightPlanner
import com.mehedee.myra.tv.ui.model.LibraryUiSource
import com.mehedee.myra.tv.ui.model.TitleKind
import com.mehedee.myra.tv.ui.model.TonightChoice
import com.mehedee.myra.tv.ui.model.feed
import com.mehedee.myra.tv.ui.sample.SampleLibrary
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Tonight line on Home. It is the second row, after Continue Watching. */
class TonightTest : TvTest() {
  private fun focusedTag(): String = rule.onNode(isFocused()).fetchSemanticsNode().config[SemanticsProperties.TestTag]
  private fun text(tag: String) = rule.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.Text].single().text
  private fun blocks(source: LibraryUiSource) = runBlocking { source.tonight().first()!!.blocks.map { it.card.id } }

  private fun open(source: LibraryUiSource = SampleLibrary()) {
    launch(source)
    press(Key.DirectionDown, 2)
  }

  /** From the first block to a control. */
  private fun control(name: String) {
    press(Key.DirectionDown)
    press(Key.DirectionRight, listOf("finish", "mood", "shuffle", "pick", "view").indexOf(name))
    assertFocused("tonight:$name")
  }

  @Test fun theLineStartsWithWhatIsHalfWatchedAndSaysWhenItEnds() {
    val source = SampleLibrary()
    open(source)
    val ids = blocks(source)
    assertEquals("series|ember tide|", ids.first())
    assertFocused("tonight:${ids.first()}")
    assertTrue(text("tonight:title"), text("tonight:title").startsWith("Tonight, done by "))
    shot("tonight_line")
    press(Key.DirectionRight)
    assertFocused("tonight:${ids[1]}")
    press(Key.DirectionRight, 5)
    assertFocused("tonight:${ids.last()}")
    press(Key.DirectionLeft, ids.size)
    assertTrue(focusedTag(), focusedTag().startsWith("rail:"))
  }

  @Test fun okOpensTheTitleAndThePlayKeyPlays() {
    val source = SampleLibrary()
    open(source)
    press(Key.DirectionRight)
    val second = blocks(source)[1]
    press(Key.MediaPlayPause)
    assertEquals(second, played.single().first)
    press(Key.DirectionCenter)
    rule.onNodeWithTag("tonight:title").assertDoesNotExist()
    rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
    settle()
    assertFocused("tonight:$second")
  }

  @Test fun notTonightTakesATitleOffTheLine() {
    val source = SampleLibrary()
    open(source)
    press(Key.DirectionRight)
    val before = blocks(source)
    longPressOk()
    choose("Not tonight")
    val after = blocks(source)
    assertTrue(before[1] !in after)
    assertEquals(before[0], after[0])
    assertFocused("tonight:${after[1]}")
  }

  @Test fun aFinishTimeLimitsTheLineAndNamesWhatWouldFit() {
    open()
    control("finish")
    press(Key.DirectionCenter)
    shot("tonight_finish_by")
    choose("9:15 PM")
    assertFocused("tonight:finish")
    rule.onNodeWithText("Finish by 9:15 PM").assertExists()
    assertEquals("Tonight, done by 8:46 PM", text("tonight:title"))
    // Back to any time, the first entry.
    press(Key.DirectionCenter)
    press(Key.DirectionUp, 20)
    press(Key.DirectionCenter)
    rule.onNodeWithText("Finish any time").assertExists()
  }

  @Test fun whenNothingFitsTheLineSaysWhatWould() {
    val source = SampleLibrary()
    runBlocking {
      val home = source.home().first()
      (listOf(home.hero!!.card) + home.rows.first { it.id == "upnext" }.items).forEach { source.deferPick(it.id) }
      val times = source.tonight().first()!!.finishTimes
      source.changeTonight { it.copy(finishBy = times.first().at) }
    }
    open(source)
    // The hero and Continue Watching stay; the line has no block, so its controls come next.
    assertFocused("tonight:finish")
    assertEquals("Tonight", text("tonight:title"))
    rule.onNodeWithText("Nothing fits before 9:00 PM").assertExists()
    rule.onNodeWithTag("tonight:empty").assertExists()
    shot("tonight_nothing_fits")
  }

  @Test fun moodAndShuffleChangeTheLineAndKeepTheFocus() {
    val source = SampleLibrary()
    open(source)
    val before = blocks(source)
    control("mood")
    press(Key.DirectionCenter)
    choose("Thrilling")
    assertFocused("tonight:mood")
    val thrilling = blocks(source)
    assertNotEquals(before, thrilling)
    press(Key.DirectionRight)
    press(Key.DirectionCenter)
    assertFocused("tonight:shuffle")
    assertNotEquals(thrilling, blocks(source))
    assertEquals(before.first(), blocks(source).first())
    // Pick for Me starts with the same mood.
    press(Key.DirectionRight)
    press(Key.DirectionCenter)
    rule.onNodeWithText("Pick for Me").assertExists()
    rule.onNodeWithContentDescription("Thrilling, selected").assertExists()
  }

  @Test fun theListShowsTheSameTitles() {
    val source = SampleLibrary()
    open(source)
    control("view")
    press(Key.DirectionCenter)
    assertFocused("tonight:view")
    val ids = blocks(source)
    press(Key.DirectionUp)
    assertFocused("tonight:${ids.last()}")
    shot("tonight_list")
    press(Key.DirectionUp, ids.size - 1)
    assertFocused("tonight:${ids.first()}")
    press(Key.DirectionUp)
    assertTrue(focusedTag(), focusedTag().startsWith("upnext:"))
  }

  @Test fun homeStandsWithoutAPlan() {
    val sample = SampleLibrary()
    open(object : LibraryUiSource by sample {
      override fun tonight() = flowOf(null)
    })
    assertFocused("tonight:finish")
    assertEquals("Tonight", text("tonight:title"))
  }

  @Test fun noWorldTitleIsOnTheSampleLine() = runBlocking {
    assertTrue(SampleLibrary().tonight().first()!!.blocks.none { it.card.language == "Hindi" || it.card.kind == TitleKind.Series && it.start > 0 })
  }

  /** The clocks go back at 2 in the morning of 2 November 2025 in New York, and forward on 8 March 2026. */
  @Test fun theTimesAreRightAcrossAChangeOfTheClocks() {
    val zone = java.time.ZoneId.of("America/New_York")
    fun ends(start: String): List<String> {
      val now = java.time.Instant.parse(start).toEpochMilli()
      val plan = TonightPlanner.fit(listOf(TonightPlanner.Candidate("a", 90, false)), now, now + 120 * 60_000)
      val feed = plan.feed(TonightChoice(finishBy = now + 120 * 60_000), zone, emptyMap())
      return listOf(feed.time(90), feed.finish!!).map { it.toString() }
    }
    assertEquals(listOf("01:30", "02:00"), ends("2025-11-02T05:00:00Z"))
    assertEquals(listOf("04:00", "04:30"), ends("2026-03-08T06:30:00Z"))
  }
}
