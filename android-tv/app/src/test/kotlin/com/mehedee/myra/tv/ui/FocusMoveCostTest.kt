@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class, androidx.compose.runtime.InternalComposeTracingApi::class)

package com.mehedee.myra.tv.ui

import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionTracer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.isFocused
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What one press of the D-pad composes again. A slow TV has 16 ms for a frame, so only what changes may be drawn again. */
class FocusMoveCostTest : TvTest() {
  private val composed = ArrayList<String>()

  @After fun stopTracing() = Composer.setTracer(object : CompositionTracer {
    override fun isTraceInProgress() = false
    override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) {}
    override fun traceEventEnd() {}
  })

  private fun trace() = Composer.setTracer(object : CompositionTracer {
    override fun isTraceInProgress() = true
    override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) {
      composed.add(info)
    }
    override fun traceEventEnd() {}
  })

  private fun focusedTag(): String = rule.onNode(isFocused()).fetchSemanticsNode().config.getOrNull(SemanticsProperties.TestTag).orEmpty()

  /** The app's composables that a press ran, by name, with how often. */
  private fun cost(key: Key): Map<String, Int> {
    composed.clear()
    press(key)
    return composed.map { it.substringBefore(" (") }.filter { it.startsWith("com.mehedee") }
      .map { it.substringAfterLast("ui.") }.groupingBy { it }.eachCount()
  }

  private fun toRecent() {
    trace()
    launch()
    var steps = 0
    while (!focusedTag().startsWith("recent:") && steps++ < 20) press(Key.DirectionDown)
    press(Key.DirectionRight)
    assertTrue(focusedTag(), focusedTag().startsWith("recent:"))
  }

  /** The card that is left, the one that is reached, and one that scrolls in. */
  @Test fun aMoveAlongARowComposesItsCardsAndTheHeaderOnly() {
    toRecent()
    val cost = cost(Key.DirectionRight)
    assertTrue("$cost", cost.getValue("home.RowsHeader") > 0)
    assertEquals("$cost", null, cost["home.ShelfPage"])
    assertEquals("$cost", null, cost["home.RowSection"])
    // The hero's buttons are hidden here.
    assertEquals("$cost", null, cost["components.PillButton"])
    assertTrue("$cost", cost.getValue("components.FocusSurface") <= 3)
    assertTrue("$cost", (cost["components.PosterCard"] ?: 0) <= 1)
  }

  @Test fun aMoveToAnotherRowLeavesThePageAndTheOtherRowsAlone() {
    toRecent()
    val cost = cost(Key.DirectionDown)
    assertEquals("$cost", null, cost["home.ShelfPage"])
    assertTrue("$cost", (cost["home.RowSection"] ?: 0) <= 1)
    assertEquals("$cost", null, cost["components.PillButton"])
  }

  @Test fun aMoveBetweenTheButtonsOfTheHeroComposesThoseTwo() {
    trace()
    launch()
    val cost = cost(Key.DirectionRight)
    assertEquals("$cost", 2, cost["components.FocusSurface"])
    assertEquals("$cost", null, cost["components.PillButton"])
    assertEquals("$cost", null, cost["home.ShelfPage"])
  }
}
