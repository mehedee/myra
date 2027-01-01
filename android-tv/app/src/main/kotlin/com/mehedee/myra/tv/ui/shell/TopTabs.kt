@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.mehedee.myra.tv.ui.shell

import androidx.compose.foundation.Image
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import com.mehedee.myra.tv.ui.components.FocusSurface
import com.mehedee.myra.tv.ui.components.MyraIcons
import com.mehedee.myra.tv.ui.theme.Layout
import com.mehedee.myra.tv.ui.theme.MyraColors
import com.mehedee.myra.tv.ui.theme.MyraShapes
import com.mehedee.myra.tv.ui.theme.MyraType
import kotlinx.coroutines.launch

/** Myra's mark and the four pages. Down returns to the page. */
@Composable
internal fun TopTabs(current: Tab, onSelect: (Tab) -> Unit, modifier: Modifier = Modifier) {
  val shell = LocalShell.current
  val scope = rememberCoroutineScope()
  DisposableEffect(Unit) { onDispose { shell.tabsFocused = false } }
  Row(
    modifier.padding(start = Layout.safeX, top = Layout.safeY)
      .onFocusChanged { shell.tabsFocused = it.hasFocus }
      .onPreviewKeyEvent { event ->
        if (event.type == KeyEventType.KeyDown) shell.entering = false
        if (event.key != Key.DirectionDown) return@onPreviewKeyEvent false
        if (event.type == KeyEventType.KeyDown) scope.launch { shell.page?.restore() }
        true
      }
      .focusProperties {
        enter = { shell.tabs }
        exit = { if (it == FocusDirection.Up || it == FocusDirection.Left || it == FocusDirection.Right) FocusRequester.Cancel else FocusRequester.Default }
      }
      .focusGroup(),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    Image(MyraIcons.mark, "Myra", Modifier.padding(end = 14.dp).size(27.dp, 23.dp))
    Tab.entries.forEach { tab ->
      val selected = tab == current
      FocusSurface(
        onClick = { if (selected) scope.launch { shell.page?.restore() } else onSelect(tab) },
        description = if (selected) "${tab.label}, selected" else tab.label,
        shape = MyraShapes.pill,
        containerColor = if (selected) Color.White.copy(alpha = .18f) else Color.Transparent,
        contentColor = if (selected) Color.White else Color.White.copy(alpha = .86f),
        focusedContainerColor = MyraColors.focusFill, focusedContentColor = MyraColors.ink,
        modifier = Modifier.height(32.dp).testTag("tab:${tab.route}").then(if (selected) Modifier.focusRequester(shell.tabs) else Modifier),
      ) {
        Text(tab.label, Modifier.align(Alignment.Center).padding(horizontal = 13.dp), style = MyraType.action, maxLines = 1)
      }
    }
  }
}
