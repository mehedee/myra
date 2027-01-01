@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.mehedee.myra.tv.ui.pages

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import com.mehedee.myra.tv.ui.components.FocusSurface
import com.mehedee.myra.tv.ui.components.PillButton
import com.mehedee.myra.tv.ui.components.PosterCard
import com.mehedee.myra.tv.ui.shell.Load
import com.mehedee.myra.tv.ui.shell.LocalShell
import com.mehedee.myra.tv.ui.shell.PageFocus
import com.mehedee.myra.tv.ui.shell.Pivot
import com.mehedee.myra.tv.ui.shell.rememberFocusMemory
import com.mehedee.myra.tv.ui.shell.rememberLoad
import com.mehedee.myra.tv.ui.shell.remembersFocus
import com.mehedee.myra.tv.ui.theme.Layout
import com.mehedee.myra.tv.ui.theme.MyraColors
import com.mehedee.myra.tv.ui.theme.MyraShapes
import com.mehedee.myra.tv.ui.theme.MyraType
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map

private const val COLUMNS = 4
private val posterSize = DpSize(116.dp, 174.dp)
/** A short wait while letters are typed, so that not each one is searched. */
private const val TYPING = 150L

/** A keyboard for the remote at the left, and what matches at the right. It finds the start of words. */
@Composable
internal fun SearchScreen(micRequest: Int) {
  val shell = LocalShell.current
  val memory = rememberFocusMemory("key:A")
  val grid = rememberFocusMemory("")
  var query by rememberSaveable { mutableStateOf("") }
  var numbers by rememberSaveable { mutableStateOf(false) }
  var listening by remember { mutableStateOf(false) }
  var unavailable by remember { mutableStateOf(false) }
  var lastRequest by rememberSaveable { mutableIntStateOf(0) }
  val first = remember { FocusRequester() }
  var asked by remember { mutableStateOf(query) }
  LaunchedEffect(query) {
    if (query != asked) delay(TYPING)
    asked = query
  }
  LaunchedEffect(micRequest) {
    if (micRequest > lastRequest) {
      lastRequest = micRequest
      unavailable = false
      listening = true
    }
  }
  if (listening) VoiceInput({ query = it }) { ok ->
    if (!ok) unavailable = true
    listening = false
  }
  BackHandler(listening) { listening = false }
  val (load, retry) = rememberLoad("search:$asked") { shell.library.search(asked) }
  val matches = (load as? Load.Ready)?.value.orEmpty()
  LaunchedEffect(matches) {
    if (load !is Load.Ready) return@LaunchedEffect
    if (matches.none { it.id == grid.key }) grid.key = matches.firstOrNull()?.id.orEmpty()
    if (memory.key.startsWith("result:") && matches.none { "result:${it.id}" == memory.key }) {
      memory.key = "key:A"
      if (shell.menu == null && !shell.tabsFocused) memory.restore()
    }
  }
  Column(Modifier.padding(start = Layout.safeX, top = 84.dp).width(292.dp)) {
    Box(Modifier.fillMaxWidth().height(48.dp).clip(MyraShapes.card).background(MyraColors.surface), contentAlignment = Alignment.CenterStart) {
      Text(
        if (listening) "Listening" else query.ifEmpty { "Type a title" }, Modifier.padding(horizontal = 15.dp).testTag("query"), style = MyraType.title,
        color = if (query.isEmpty() || listening) MyraColors.text3 else MyraColors.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
      )
    }
    Spacer(Modifier.height(18.dp))
    val letters = (if (numbers) "1234567890-'.&!?:,+()@#=/_" else "ABCDEFGHIJKLMNOPQRSTUVWXYZ").map { it.toString() }
    val rows = (letters + listOf("Space", "Delete", if (numbers) "ABC" else "123", "Speak")).let { it.take(24).chunked(6) + listOf(it.drop(24).take(4)) + listOf(it.drop(28)) }
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
      rows.forEachIndexed { index, labels ->
        Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
          labels.forEachIndexed { column, label ->
            val tag = if (index == 0 && column == 0) "key:A" else "key:$label"
            FocusSurface(
              {
                when (label) {
                  "123", "ABC" -> numbers = !numbers
                  "Delete" -> if (query.isNotEmpty()) query = query.substring(0, query.offsetByCodePoints(query.length, -1))
                  "Space" -> if (query.isNotEmpty() && !query.endsWith(' ')) query += " "
                  "Speak" -> {
                    unavailable = false
                    listening = !listening
                  }
                  else -> query += label.lowercase()
                }
              },
              label, RoundedCornerShape(8.dp),
              (if (label.length > 1) Modifier.weight(if (index == rows.lastIndex) 1f else 2f) else Modifier.width(42.dp)).height(39.dp)
                .remembersFocus(memory, tag).testTag("key:$label")
                .then(if (index == 0 && column == 0) Modifier.focusRequester(first) else Modifier)
                .focusProperties {
                  if (index == 0) up = shell.tabs
                  if (column == labels.lastIndex) right = if (matches.isEmpty()) FocusRequester.Cancel else grid.entry
                },
              onLongClick = { query = "" }.takeIf { label == "Delete" },
              containerColor = MyraColors.surface, focusedContainerColor = MyraColors.focusFill, focusedContentColor = MyraColors.ink,
            ) { Text(label, Modifier.align(Alignment.Center), style = if (label.length > 1) MyraType.action else MyraType.menu, maxLines = 1) }
          }
        }
      }
    }
    Text(
      if (unavailable) "Voice is not available on this TV. Use the keyboard." else "Hold Delete to clear.",
      Modifier.padding(top = 12.dp), style = MyraType.caption, color = MyraColors.text3,
    )
  }
  Column(Modifier.padding(start = 372.dp, top = 84.dp, end = 34.dp).fillMaxSize()) {
    Row(Modifier.padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      Text(
        if (asked.isBlank()) "Recently added" else if (load is Load.Ready && matches.isEmpty()) "No title matches" else "Results",
        style = MyraType.compact,
      )
      Text(
        when {
          asked.isBlank() || load !is Load.Ready -> ""
          matches.isEmpty() -> "Check the spelling, or try fewer letters"
          else -> "${matches.size} found"
        },
        Modifier.testTag("found"), style = MyraType.body, color = MyraColors.text2,
      )
    }
    if (load is Load.Failed) PillButton("Retry", retry, Modifier.padding(14.dp).remembersFocus(memory, "retry"))
    key(asked) {
      Pivot(20.dp) {
        LazyVerticalGrid(
          GridCells.Fixed(COLUMNS), Modifier.fillMaxSize().focusGroup(), contentPadding = PaddingValues(14.dp, 14.dp, 14.dp, 60.dp),
          horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
          gridItemsIndexed(matches, key = { _, card -> card.id }) { index, card ->
            PosterCard(
              card, { shell.open(card) },
              Modifier.remembersFocus(memory, "result:${card.id}").remembersFocus(grid, card.id).testTag("result:${card.id}")
                .focusProperties { if (index % COLUMNS == 0) left = first; if (index < COLUMNS) up = shell.tabs },
              { shell.showCardMenu(card) }, { shell.playCard(card) }, grow = false, grid = true, size = posterSize,
            )
          }
        }
      }
    }
  }
  PageFocus(memory)
}
