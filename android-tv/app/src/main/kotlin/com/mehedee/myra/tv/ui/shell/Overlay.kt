@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.mehedee.myra.tv.ui.shell

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.key.*
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.runtime.key
import com.mehedee.myra.tv.ui.components.MyraIcons
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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

private val veil = Brush.horizontalGradient(
  .49f to Color(0x08080C12), .6f to Color(0xC9080C12), 1f to Color(0xDC080C12),
)

/** Each layer owns its focus group. Closing Versions restores the parent option. */
@Composable
fun SidePanel(menu: MenuSpec, onDismiss: () -> Unit) = key(menu) {
  BackHandler(onBack = onDismiss)
  val first = remember { FocusRequester() }
  val initial = remember { menu.initialIndex }
  LaunchedEffect(menu) {
    repeat(5) {
      withFrameNanos { }
      if (runCatching { first.requestFocus() }.isSuccess) return@LaunchedEffect
    }
  }
  Box(Modifier.fillMaxSize()) {
    // Only a card's menu, and what opens from it, covers a row of posters.
    if (generateSequence(menu) { it.parent }.last().section != null) {
      // Conceal the trailing posters without moving the underlying list or its focus anchor.
      Box(Modifier.padding(start = 510.dp, top = 275.dp).fillMaxSize().background(MyraColors.bg))
      Box(Modifier.fillMaxSize().background(veil))
    } else {
      Box(Modifier.fillMaxSize().background(Color(0x99000000)))
    }
    Column(
      Modifier
        .align(Alignment.CenterEnd)
        .padding(top = Layout.safeY + 8.dp, bottom = Layout.safeY, end = 53.dp)
        .width(307.dp)
        .clip(MyraShapes.panel)
        .background(MyraColors.menu)
        .border(1.dp, MyraColors.line, MyraShapes.panel)
        .padding(25.dp)
        .testTag("panel")
        .onPreviewKeyEvent {
          if (menu.parent != null && it.key == Key.DirectionLeft) {
            if (it.type == KeyEventType.KeyDown) onDismiss()
            true
          } else false
        }
        .focusProperties { exit = { FocusRequester.Cancel } }
        .focusGroup(),
    ) {
      menu.section?.let {
        Text(it, style = MyraType.section, color = MyraColors.section)
        Spacer(Modifier.height(7.dp))
      }
      Text(menu.title, style = MyraType.headline, maxLines = 2, overflow = TextOverflow.Ellipsis)
      menu.subtitle?.let {
        Text(it, Modifier.padding(top = 8.dp), style = MyraType.detail, color = MyraColors.text3, maxLines = 3)
      }
      Spacer(Modifier.height(18.dp))
      if (menu.body != null) menu.body.invoke(this, first)
      else Column(
        Modifier.verticalScroll(rememberScrollState()).padding(vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        menu.items.forEachIndexed { index, item ->
          FocusSurface(
            onClick = item.onSelect,
            description = listOfNotNull(item.label, item.count, item.detail).joinToString(", "),
            shape = MyraShapes.option,
            focusedContainerColor = MyraColors.focusFill,
            focusedContentColor = MyraColors.ink,
            modifier = Modifier
              .fillMaxWidth()
              .height(if (item.detail == null) 42.dp else 56.dp)
              .testTag("menu:$index")
              .onFocusChanged { if (it.isFocused) menu.initialIndex = index }
              .onPreviewKeyEvent {
                if (item.count != null && it.key == Key.DirectionRight) {
                  if (it.type == KeyEventType.KeyDown) item.onSelect()
                  true
                } else false
              }
              .then(if (index == initial) Modifier.focusRequester(first) else Modifier),
          ) {
            Row(Modifier.align(Alignment.CenterStart).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
              item.icon?.let {
                Icon(it, null, Modifier.size(16.dp))
                Spacer(Modifier.width(12.dp))
              }
              Column(Modifier.weight(1f)) {
                Text(item.label, style = MyraType.menu, maxLines = 1, overflow = TextOverflow.Ellipsis)
                item.detail?.let { Text(it, style = MyraType.caption, maxLines = 1) }
              }
              item.count?.let {
                Text(it.toString(), style = MyraType.menu)
                Icon(MyraIcons.next, null, Modifier.padding(start = 7.dp, end = 8.dp).size(13.dp))
              }
            }
          }
        }
      }
    }
  }
}
