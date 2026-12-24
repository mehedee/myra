package com.mehedee.myra.tv.ui.pages

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import com.mehedee.myra.tv.core.COLLECTION_NAME
import com.mehedee.myra.tv.ui.components.PillButton
import com.mehedee.myra.tv.ui.shell.NameRequest
import com.mehedee.myra.tv.ui.theme.MyraColors
import com.mehedee.myra.tv.ui.theme.MyraShapes
import com.mehedee.myra.tv.ui.theme.MyraType

/** Asks for the name of a collection, in the style of the side panel. OK on the name opens the TV keyboard. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun NamePanel(request: NameRequest) = key(request) {
  var name by remember { mutableStateOf(request.initial) }
  var problem by remember { mutableStateOf<String?>(null) }
  val first = remember { FocusRequester() }
  BackHandler(onBack = request.onDismiss)
  LaunchedEffect(Unit) {
    repeat(5) {
      withFrameNanos { }
      if (runCatching { first.requestFocus() }.isSuccess) return@LaunchedEffect
    }
  }
  Box(Modifier.fillMaxSize().background(Color(0x99000000))) {
    Column(
      Modifier
        .align(Alignment.CenterEnd)
        .padding(end = 53.dp)
        .width(340.dp)
        .clip(MyraShapes.panel)
        .background(MyraColors.menu)
        .border(1.dp, MyraColors.line, MyraShapes.panel)
        .padding(25.dp)
        .testTag("name:panel")
        .focusProperties { exit = { FocusRequester.Cancel } }
        .focusGroup(),
    ) {
      Text(request.title, style = MyraType.headline)
      Spacer(Modifier.height(16.dp))
      Field("Name", name, "name:text", Modifier.focusRequester(first), placeholder = "Press OK to type") {
        name = it.take(COLLECTION_NAME)
        problem = null
      }
      problem?.let { Text(it, Modifier.padding(top = 8.dp).testTag("name:problem"), style = MyraType.detail, color = MyraColors.warning) }
      Spacer(Modifier.height(16.dp))
      PillButton("Save", { if (name.isBlank()) problem = "Enter a name." else request.onSave(name.trim()) }, Modifier.testTag("name:save"))
    }
  }
}
