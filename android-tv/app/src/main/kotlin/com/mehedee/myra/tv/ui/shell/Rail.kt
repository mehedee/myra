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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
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

enum class Destination(val route: String, val label: String, val icon: ImageVector) {
  Search("search", "Search", MyraIcons.search),
  Home("home", "Home", MyraIcons.home),
  Movies("movies", "Movies", MyraIcons.movie),
  Series("series", "Series", MyraIcons.series),
  Watchlist("watchlist", "Watchlist", MyraIcons.bookmark),
  Settings("settings", "Settings", MyraIcons.settings),
}

// Opaque enough under the icons and labels that cards and text never collide with them.
private val collapsedScrim = Brush.horizontalGradient(
  0f to MyraColors.bg, 0.84f to MyraColors.bg.copy(alpha = 0.94f), 1f to Color.Transparent,
)
private val expandedScrim = Brush.horizontalGradient(
  0f to MyraColors.bg, 0.8f to MyraColors.bg.copy(alpha = 0.98f), 1f to Color.Transparent,
)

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
    if (LocalReducedMotion.current) snap() else tween(150),
    label = "railWidth",
  )

  Box(
    modifier
      .fillMaxHeight()
      .width(if (expanded) Layout.railExpanded + 72.dp else Layout.contentStart)
      .background(if (expanded) expandedScrim else collapsedScrim),
  ) {
    // The logo and the items start at the overscan safe edge.
    Row(Modifier.padding(start = Layout.safeX + 4.dp, top = Layout.safeY), verticalAlignment = Alignment.CenterVertically) {
      Box(
        Modifier.size(32.dp).clip(MyraShapes.card).background(logoBrush),
        contentAlignment = Alignment.Center,
      ) { Text("M", style = MyraType.title) }
      if (expanded) Text("Myra", Modifier.padding(start = 12.dp), style = MyraType.title, maxLines = 1)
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
        .align(Alignment.CenterStart)
        .padding(start = Layout.safeX)
        .onFocusChanged {
          expanded = it.hasFocus
          onFocusChange(it.hasFocus)
        }
        .onPreviewKeyEvent { event ->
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
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Destination.entries.forEach { destination ->
        val selected = destination == current
        FocusSurface(
          onClick = { if (selected) scope.launch { shell.page?.restore() } else onSelect(destination) },
          description = destination.label,
          shape = MyraShapes.pill,
          focusedScale = 1f,
          containerColor = if (selected) MyraColors.accent.copy(alpha = 0.38f) else Color.Transparent,
          focusedContainerColor = MyraColors.text,
          focusedContentColor = MyraColors.bg,
          modifier = Modifier
            .width(itemWidth)
            .height(40.dp)
            .testTag("rail:${destination.route}")
            .then(if (selected) Modifier.focusRequester(shell.rail) else Modifier),
        ) {
          Row(Modifier.align(Alignment.CenterStart).padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(destination.icon, null, Modifier.size(20.dp))
            if (expanded) Text(destination.label, Modifier.padding(start = 14.dp), style = MyraType.label, maxLines = 1)
          }
        }
      }
    }
  }
}

private val logoBrush = Brush.verticalGradient(listOf(Color(0xFF1FB9C4), Color(0xFF2C4BD8)))
