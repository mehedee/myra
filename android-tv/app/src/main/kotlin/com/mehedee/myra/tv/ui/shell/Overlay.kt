@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.mehedee.myra.tv.ui.shell

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.mehedee.myra.tv.ui.components.FocusSurface
import com.mehedee.myra.tv.ui.theme.Layout
import com.mehedee.myra.tv.ui.theme.MyraColors
import com.mehedee.myra.tv.ui.theme.MyraShapes
import com.mehedee.myra.tv.ui.theme.MyraType
import com.mehedee.myra.tv.ui.theme.Spacing

private val dim = Color(0x99000000)
/** Side panel on the right. Focus stays inside it until it closes. */
@Composable
fun SidePanel(menu: MenuSpec, onDismiss: () -> Unit) {
  BackHandler(onBack = onDismiss)
  val first = remember(menu) { FocusRequester() }
  // Items click only for an OK press that starts on them, so the long press that opened the
  // panel does not choose one.
  LaunchedEffect(menu) {
    repeat(5) {
      withFrameNanos { }
      if (runCatching { first.requestFocus() }.isSuccess) return@LaunchedEffect
    }
  }
  Box(Modifier.fillMaxSize().background(dim)) {
    Column(
      Modifier
        .align(Alignment.CenterEnd)
        .fillMaxHeight()
        .padding(top = Layout.safeY, bottom = Layout.safeY, end = Layout.safeX)
        .width(320.dp)
        .clip(MyraShapes.panel)
        .background(MyraColors.surfaceRaised)
        .padding(Spacing.l)
        .testTag("panel")
        .focusProperties { exit = { FocusRequester.Cancel } }
        .focusGroup(),
    ) {
      Text(menu.title, style = MyraType.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
      menu.subtitle?.let { Text(it, style = MyraType.label, color = MyraColors.text2, maxLines = 1) }
      Spacer(Modifier.height(Spacing.l))
      Column(
        // The padding keeps the scaled focus ring from being clipped by the scroll bounds.
        Modifier.verticalScroll(rememberScrollState()).padding(4.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
      ) {
        menu.items.forEachIndexed { index, item ->
          FocusSurface(
            onClick = item.onSelect,
            description = item.label,
            shape = MyraShapes.card,
            focusedScale = 1.02f,
            focusedContainerColor = MyraColors.text,
            focusedContentColor = MyraColors.bg,
            modifier = Modifier
              .fillMaxWidth()
              .height(if (item.detail == null) 44.dp else 56.dp)
              .testTag("menu:$index")
              .then(if (index == 0) Modifier.focusRequester(first) else Modifier),
          ) {
            Row(Modifier.align(Alignment.CenterStart).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
              item.icon?.let {
                Icon(it, null, Modifier.size(18.dp))
                Spacer(Modifier.width(12.dp))
              }
              Column {
                Text(item.label, style = MyraType.label, maxLines = 1)
                item.detail?.let { Text(it, style = MyraType.caption, maxLines = 1) }
              }
            }
          }
        }
      }
    }
  }
}
