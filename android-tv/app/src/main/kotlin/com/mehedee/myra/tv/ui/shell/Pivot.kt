@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.mehedee.myra.tv.ui.shell

import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp

/** Lazy lists inside keep the focused item [at] from the leading edge. */
@Composable
fun Pivot(at: Dp, content: @Composable () -> Unit) {
  val offsetPx = with(LocalDensity.current) { at.toPx() }
  val spec = remember(offsetPx) {
    object : BringIntoViewSpec {
      override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float) = offset - offsetPx
    }
  }
  CompositionLocalProvider(LocalBringIntoViewSpec provides spec, content = content)
}
