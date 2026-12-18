@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.mehedee.myra.tv.ui.pages

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.*
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.mehedee.myra.tv.ui.components.*
import com.mehedee.myra.tv.ui.model.TitleCard
import com.mehedee.myra.tv.ui.shell.*
import com.mehedee.myra.tv.ui.theme.*
import kotlinx.coroutines.flow.catch

@Composable
internal fun SearchScreen(
  micRequest: Int,
) {
  val shell = LocalShell.current
  val memory = rememberFocusMemory(if (micRequest > 0) "mic" else "A")
  var lastRequest by rememberSaveable { mutableIntStateOf(0) }
  var listening by remember { mutableStateOf(false) }
  var unavailable by remember { mutableStateOf(false) }
  var query by rememberSaveable { mutableStateOf("") }
  var numbers by rememberSaveable { mutableStateOf(false) }
  var editing by remember { mutableStateOf(false) }
  val mic = remember { FocusRequester() }
  val first = remember { FocusRequester() }
  val input = remember { FocusRequester() }
  val results = rememberFocusMemory("")
  val ime = LocalSoftwareKeyboardController.current
  var matches by remember { mutableStateOf<List<TitleCard>>(emptyList()) }
  var searching by remember { mutableStateOf(false) }
  var failed by remember { mutableStateOf(false) }
  var retry by remember { mutableIntStateOf(0) }
  var inGrid by remember { mutableStateOf(false) }
  var restoreResult by remember { mutableStateOf(memory.key.startsWith("result:")) }
  fun stop() { listening = false }
  fun editDone() {
    ime?.hide()
    editing = false
    first.requestFocus()
  }
  LaunchedEffect(micRequest) {
    if (micRequest > lastRequest) {
      lastRequest = micRequest
      withFrameNanos { }
      if (editing) { ime?.hide(); editing = false }
      mic.requestFocus()
      unavailable = false
      listening = true
    }
  }
  if (listening) VoiceInput({ query = it }) { ok ->
    if (!ok) unavailable = true
    stop()
  }
  BackHandler(listening || editing) { if (editing) editDone() else stop() }
  LaunchedEffect(query, retry, inGrid) {
    if (inGrid) return@LaunchedEffect
    searching = query.isNotBlank()
    failed = false
    shell.source.search(query).catch { failed = true; emit(emptyList()) }.collect {
      searching = false
      matches = it
      if (it.none { card -> card.id == results.key }) results.key = it.firstOrNull()?.id.orEmpty()
      if (restoreResult) {
        restoreResult = false
        if (it.none { card -> "result:${card.id}" == memory.key }) memory.key = "A"
      }
    }
  }
  Box(Modifier.fillMaxSize().drawBehind {
    drawRect(Brush.radialGradient(listOf(Color(0xFF17314D), MyraColors.bg),
      center = Offset(size.width * .1f, size.height * .04f), radius = size.width * .7f))
  }) {
    ReturnLabel("Search", Modifier.padding(start = 52.dp, top = 34.dp))
    Row(Modifier.padding(start = 58.dp, top = 95.dp), verticalAlignment = Alignment.CenterVertically) {
      PillButton(if (listening) "Listening…" else "Voice search", {
        unavailable = false
        listening = !listening
      }, Modifier.focusRequester(mic).remembersFocus(memory, "mic").testTag("mic")
        .onFocusChanged { if (!it.isFocused) stop() }
        .focusProperties {
          down = first
          if (listening) right = results.entry
        }, MyraIcons.mic)
      if (listening) {
        Spacer(Modifier.width(14.dp))
        listOf(6, 13, 23, 12, 31, 22, 7, 14, 25, 16, 7).forEach {
          Spacer(Modifier.padding(end = 4.dp).size(3.dp, it.dp).background(MyraColors.currentIcon, MyraShapes.pill))
        }
      } else {
        PillButton("System input", { editing = true }, Modifier.padding(start = 12.dp).remembersFocus(memory, "system"))
      }
    }
    val style = MyraType.body.copy(fontSize = 27.sp, lineHeight = 34.sp, color = MyraColors.text)
    Box(Modifier.padding(start = 53.dp, top = 158.dp).size(299.dp, 50.dp).drawBehind {
      drawLine(MyraColors.currentIcon, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
    }) {
      if (editing) {
        BasicTextField(query, { query = it }, Modifier.fillMaxWidth().focusRequester(input),
          singleLine = true, textStyle = style, cursorBrush = SolidColor(Color.White),
          keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
          keyboardActions = KeyboardActions(onSearch = { editDone() }))
        LaunchedEffect(Unit) { input.requestFocus(); ime?.show() }
      } else Text(query.ifBlank { "Search" }, style = style, maxLines = 1)
    }
    Column(Modifier.padding(start = 53.dp, top = 236.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
      val chars = if (numbers) "1234567890-'.&!?:/()@+#,=_" else "ABCDEFGHIJKLMNOPQRSTUVWXYZ"
      val keys = chars.map { it.toString() } + listOf(if (numbers) "ABC" else "123", "Delete")
      (keys.chunked(6) + listOf(listOf("Space", "Clear"))).forEachIndexed { row, labels ->
        Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
          labels.forEachIndexed { col, label ->
            val id = if (row == 0 && col == 0) "A" else if (label in listOf("ABC", "123")) "mode" else label
            val width = when (label) {
              "Space" -> 197
              "Clear", "Delete", "123", "ABC" -> 95
              else -> 44
            }
            FocusSurface({
              when (label) {
                "123", "ABC" -> numbers = !numbers
                "Delete" -> if (query.isNotEmpty()) query = query.substring(0, query.offsetByCodePoints(query.length, -1))
                "Space" -> query += " "
                "Clear" -> query = ""
                else -> query += label.lowercase()
              }
            }, label, RoundedCornerShape(8.dp),
              Modifier.size(width.dp, 39.dp).remembersFocus(memory, id).testTag("key:$label")
                .then(if (id == "A") Modifier.focusRequester(first) else Modifier)
                .focusProperties {
                  if (row == 0) up = mic
                  if (col == labels.lastIndex && matches.isNotEmpty()) right = results.entry
                },
              containerColor = Color(0xFF1B232E), focusedContainerColor = MyraColors.focusFill,
              focusedContentColor = MyraColors.ink,
            ) {
              if (label == "Delete") Icon(MyraIcons.delete, null, Modifier.align(Alignment.Center).size(16.dp))
              else Text(label, Modifier.align(Alignment.Center), style = MyraType.menu)
            }
          }
        }
      }
    }
    Column(Modifier.padding(start = 433.dp, top = 162.dp, end = 52.dp)) {
      val literal = query.trim()
      val match = matches.firstOrNull()?.title?.split(' ')?.firstOrNull { word ->
        literal.length >= 4 && word.length == literal.length &&
          word.indices.count { !word[it].equals(literal[it], true) } == 1
      }?.lowercase() ?: literal
      Text(if (literal.isBlank()) "Recent searches" else "Matches for “$match”", style = MyraType.title, maxLines = 1)
      Spacer(Modifier.height(13.dp))
      Text(when {
        searching -> "Searching…"
        failed -> "Search unavailable"
        literal.isBlank() -> if (shell.recent.isEmpty()) "Search by title" else "Select a previous query"
        matches.isEmpty() && literal.length < 3 -> "Type at least 3 characters"
        matches.isEmpty() -> "No titles found. Try another spelling."
        matches.size == 1 -> "1 title in your library"
        else -> "${matches.size} titles in your library"
      }, style = MyraType.label, color = MyraColors.text2)
      Spacer(Modifier.height(17.dp))
      if (searching) SkeletonCard()
      else if (failed) PillButton("Retry", { first.requestFocus(); retry++ })
      else if (literal.isBlank()) shell.recent.forEach { term ->
        PillButton(term, { query = term; first.requestFocus() }, Modifier.padding(vertical = 5.dp))
      } else key(query) {
        LazyVerticalGrid(GridCells.Fixed(3), Modifier.width(392.dp).height(245.dp)
          .onFocusChanged { inGrid = it.hasFocus }.focusGroup(),
          contentPadding = PaddingValues(vertical = 6.dp),
          horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
          items(matches, key = { it.id }) { card ->
            PosterCard(card, {
              shell.recent = (listOf(literal) + shell.recent).distinct().take(4)
              shell.open(card, "Search")
            }, Modifier.remembersFocus(memory, "result:${card.id}").testTag("result:${card.id}")
              .remembersFocus(results, card.id),
              { shell.showCardMenu(card) }, { shell.playCard(card) }, grow = false)
          }
        }
      }
    }
    Text(when {
      listening -> "Press OK to stop listening"
      unavailable -> "Voice unavailable. Use the keyboard."
      else -> ""
    }, Modifier.padding(start = 433.dp, top = 486.dp), style = MyraType.caption, color = MyraColors.text3)
  }
  if (!restoreResult) PageFocus(memory)
}
