@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.mehedee.myra.tv.ui.shell

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.tv.material3.LocalContentColor
import com.mehedee.myra.tv.ui.theme.Motion
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.mehedee.myra.tv.ui.components.FocusSurface
import com.mehedee.myra.tv.ui.components.MyraIcons
import com.mehedee.myra.tv.ui.theme.Layout
import com.mehedee.myra.tv.ui.theme.LocalReducedMotion
import com.mehedee.myra.tv.ui.theme.MyraColors
import com.mehedee.myra.tv.ui.theme.MyraShapes
import com.mehedee.myra.tv.ui.theme.MyraType
import kotlinx.coroutines.launch

enum class Destination(
  val route: String, val label: String, val icon: ImageVector,
  /** The rail opens it as new: its first element has the focus, and no filter is left from the last time. */
  val startsClean: Boolean = false,
) {
  Search("search", "Search", MyraIcons.search),
  Home("home", "Home", MyraIcons.home),
  Movies("movies", "Movies", MyraIcons.movie, startsClean = true),
  Series("series", "Series", MyraIcons.series, startsClean = true),
  World("world", "World", MyraIcons.globe, startsClean = true),
  Watchlist("watchlist", "Watchlist", MyraIcons.bookmark),
  Collections("collections", "Collections", PageIcons.collection),
  Settings("settings", "Settings", MyraIcons.settings),
}

// The collapsed rail has no ground of its own: it sits on the hero's plane, and rows end at [Layout.railEdge].

/**
 * For the leftmost element of a row: Left opens the rail on the first press. Geometric focus
 * search alone sometimes found another target, or nothing, and needed a second press.
 */
@Composable
fun Modifier.leftOpensRail(leftmost: Boolean = true): Modifier {
  val shell = LocalShell.current
  if (!leftmost) return this
  return onPreviewKeyEvent { event ->
    if (event.key != Key.DirectionLeft) return@onPreviewKeyEvent false
    // Without a rail the key stays with the focus system.
    if (event.type != KeyEventType.KeyDown) true
    else runCatching { shell.rail.requestFocus() }.isSuccess
  }
}

/** The floating left rail: icons when collapsed, icons and labels while it has focus. */
@Composable
fun Rail(
  current: Destination,
  status: String?,
  onSelect: (Destination) -> Unit,
  onFocusChange: (Boolean) -> Unit,
  modifier: Modifier = Modifier,
) {
  val shell = LocalShell.current
  val scope = rememberCoroutineScope()
  var expanded by remember { mutableStateOf(false) }
  val itemWidth by animateDpAsState(
    if (expanded) 180.dp else Layout.railItem,
    if (LocalReducedMotion.current) snap() else tween(Motion.focus),
    label = "railWidth",
  )

  // A page without the rail finds no focus in it.
  DisposableEffect(Unit) { onDispose { onFocusChange(false) } }

  Box(
    modifier
      .fillMaxHeight()
      .width(if (expanded) Layout.railExpanded + 72.dp else 150.dp),
  ) {
    if (expanded) Box(Modifier.fillMaxHeight().width(Layout.railExpanded).background(MyraColors.menu))
    Row(Modifier.padding(start = 50.dp, top = 29.dp), verticalAlignment = Alignment.CenterVertically) {
      Icon(MyraIcons.mark, "Myra", tint = Color.Unspecified)
      // Without its name the mark stays clear of the hero's text.
      if (expanded) Text("Myra", Modifier.padding(start = 7.dp), style = MyraType.wordmark)
    }
    if (status != null) {
      if (expanded) {
        Text(
          status,
          Modifier.padding(start = Layout.safeX, top = 66.dp).clip(MyraShapes.pill)
            .background(MyraColors.surfaceRaised).padding(horizontal = 10.dp, vertical = 2.dp),
          style = MyraType.caption,
          color = MyraColors.text2,
        )
      } else {
        Box(
          Modifier.padding(start = Layout.safeX + 34.dp, top = Layout.safeY).size(8.dp)
            .clip(MyraShapes.pill).background(MyraColors.accent),
        )
      }
    }
    Column(
      Modifier
        .padding(start = if (expanded) 53.dp else 50.dp, top = 135.dp)
        .onFocusChanged {
          expanded = it.hasFocus
          onFocusChange(it.hasFocus)
        }
        .onPreviewKeyEvent { event ->
          if (event.type == KeyEventType.KeyDown) shell.entering = false
          if (event.key != Key.DirectionRight) return@onPreviewKeyEvent false
          if (event.type == KeyEventType.KeyDown) scope.launch { shell.page?.restore() }
          true
        }
        .focusProperties {
          enter = { shell.rail }
          // Only remote keys are held in; a page may still take focus back.
          exit = {
            if (it == FocusDirection.Up || it == FocusDirection.Down || it == FocusDirection.Left) FocusRequester.Cancel
            else FocusRequester.Default
          }
        }
        .focusGroup(),
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      Destination.entries.forEach { destination ->
        val selected = destination == current
        FocusSurface(
          onClick = { if (selected) scope.launch { shell.page?.restore() } else onSelect(destination) },
          description = destination.label,
          shape = MyraShapes.pill,
          contentColor = if (selected) Color.White else Color.White.copy(alpha = .62f),
          focusedContainerColor = MyraColors.focusFill,
          focusedContentColor = MyraColors.ink,
          modifier = Modifier
            .width(itemWidth)
            .height(Layout.railItem)
            .testTag("rail:${destination.route}")
            .then(if (selected) Modifier.focusRequester(shell.rail) else Modifier),
        ) {
          Row(Modifier.align(Alignment.CenterStart).padding(start = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(destination.icon, null, Modifier.size(18.dp), tint = LocalContentColor.current)
            if (expanded) Text(destination.label, Modifier.padding(start = 14.dp), style = MyraType.label, maxLines = 1)
          }
        }
      }
    }
  }
}
