package com.mehedee.myra.tv.ui.pages

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import com.mehedee.myra.tv.ui.components.FocusSurface
import com.mehedee.myra.tv.ui.components.PillButton
import com.mehedee.myra.tv.ui.theme.Layout
import com.mehedee.myra.tv.ui.theme.MyraColors
import com.mehedee.myra.tv.ui.theme.MyraShapes
import com.mehedee.myra.tv.ui.theme.MyraType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** The note of one title, in the style of the side panel. OK on the text opens the TV keyboard. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun NotePanel(title: String, saved: String, onDismiss: () -> Unit, onSave: suspend (String) -> Unit) {
  var text by remember { mutableStateOf(TextFieldValue(saved, TextRange(saved.length))) }
  var editing by remember { mutableStateOf(false) }
  var problem by remember { mutableStateOf<String?>(null) }
  var busy by remember { mutableStateOf(false) }
  val scope = rememberCoroutineScope()
  val field = remember { FocusRequester() }
  val input = remember { FocusRequester() }
  val save = remember { FocusRequester() }
  val keyboard = LocalSoftwareKeyboardController.current
  BackHandler { if (editing) editing = false else onDismiss() }
  // The first run places focus on the text; closing the keyboard moves on to Save.
  var typed by remember { mutableStateOf(false) }
  LaunchedEffect(editing) {
    withFrameNanos { }
    if (editing) {
      typed = true
      runCatching { input.requestFocus() }
      keyboard?.show()
    } else {
      keyboard?.hide()
      runCatching { (if (typed) save else field).requestFocus() }
    }
  }
  fun store(value: String) {
    if (busy) return
    busy = true
    scope.launch {
      try {
        onSave(value)
      } catch (error: CancellationException) {
        throw error
      } catch (error: Exception) {
        problem = error.message ?: "The note could not be saved."
      } finally {
        busy = false
      }
    }
  }
  Box(Modifier.fillMaxSize().background(Color(0x99000000))) {
    Column(
      Modifier
        .align(Alignment.CenterEnd)
        .padding(end = 53.dp)
        .width(400.dp)
        .clip(MyraShapes.panel)
        .background(MyraColors.menu)
        .border(1.dp, MyraColors.line, MyraShapes.panel)
        .padding(25.dp)
        .testTag("note:panel")
        .focusProperties { exit = { FocusRequester.Cancel } }
        .focusGroup(),
    ) {
      Text("Private note", style = MyraType.headline)
      Text(title, Modifier.padding(top = 4.dp), style = MyraType.detail, color = MyraColors.text3, maxLines = 1, overflow = TextOverflow.Ellipsis)
      Spacer(Modifier.height(16.dp))
      val height = Modifier.fillMaxWidth().height(150.dp)
      if (editing) {
        Box(height.border(1.dp, MyraColors.currentIcon, MyraShapes.option).padding(12.dp)) {
          BasicTextField(
            text, { text = it }, Modifier.fillMaxSize().focusRequester(input).testTag("note:input"),
            textStyle = MyraType.menu.copy(color = MyraColors.text), cursorBrush = SolidColor(Color.White),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { editing = false }),
          )
        }
      } else {
        FocusSurface(
          { editing = true }, "Note, ${text.text.ifEmpty { "empty" }}", MyraShapes.option,
          height.focusRequester(field).testTag("note:text"), containerColor = MyraColors.surfaceRaised,
          focusedContainerColor = MyraColors.episodeFocus,
        ) {
          Text(
            text.text.ifEmpty { "Press OK to write. Only you see this." }, Modifier.padding(12.dp), style = MyraType.menu,
            color = if (text.text.isEmpty()) MyraColors.text3 else MyraColors.text, maxLines = 6, overflow = TextOverflow.Ellipsis,
          )
        }
      }
      problem?.let { Text(it, Modifier.padding(top = 8.dp), style = MyraType.detail, color = MyraColors.warning) }
      Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        PillButton("Save", { store(text.text) }, Modifier.focusRequester(save).testTag("note:save"))
        if (saved.isNotEmpty()) PillButton("Delete note", { store("") }, Modifier.testTag("note:delete"))
      }
    }
  }
}
