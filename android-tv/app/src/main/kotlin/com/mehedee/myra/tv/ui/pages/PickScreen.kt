package com.mehedee.myra.tv.ui.pages

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.mehedee.myra.tv.ui.components.*
import com.mehedee.myra.tv.ui.model.Pick
import com.mehedee.myra.tv.ui.model.pickMoods
import com.mehedee.myra.tv.ui.shell.*
import com.mehedee.myra.tv.ui.theme.*
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch

@Composable
fun PickScreen(initialMood: String) {
  val shell = LocalShell.current
  val scope = rememberCoroutineScope()
  val memory = rememberFocusMemory("play")
  val actions = rememberFocusMemory("play")
  val selected = remember { FocusRequester() }
  var mood by rememberSaveable { mutableStateOf(initialMood) }
  var seen by rememberSaveable { mutableStateOf(listOf<String>()) }
  var pick by remember { mutableStateOf<Pick?>(null) }
  var loading by remember { mutableStateOf(true) }
  var failed by remember { mutableStateOf(false) }
  var retry by remember { mutableIntStateOf(0) }
  LaunchedEffect(mood) { shell.source.selectMood(mood.takeUnless { it == "any" }) }
  LaunchedEffect(mood, seen, retry) {
    failed = false
    val filter = mood.takeUnless { it == "any" }
    shell.source.pick(filter, seen.toSet()).catch { failed = true; emit(null) }.collect {
      pick = it
      loading = false
    }
  }
  if (loading) {
    PageSkeleton(52.dp)
    return
  }
  val item = pick
  fun action(id: String) = Modifier.remembersFocus(memory, id).remembersFocus(actions, id)
    .testTag("pick:$id").focusProperties { up = selected }
  val plane = rememberPlane(item?.card?.backdrop)
  Box(Modifier.fillMaxSize()) {
    HeroPlane(plane, Modifier.fillMaxSize())
    OnPlane(plane) {
      ReturnLabel("Pick for Me", Modifier.padding(start = Layout.titleStart, top = 34.dp))
      Row(Modifier.padding(start = Layout.titleStart - 6.dp, end = 48.dp, top = 76.dp)
        .horizontalScroll(rememberScrollState()).padding(6.dp).focusGroup(),
        horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        pickMoods.forEach { option ->
          val chosen = mood == option.id
          FocusSurface({
            if (!chosen) { mood = option.id; seen = emptyList() }
          }, option.label + if (chosen) ", selected" else "", MyraShapes.pill,
            Modifier.height(33.dp).remembersFocus(memory, "mood:${option.id}")
              .then(if (chosen) Modifier.focusRequester(selected) else Modifier)
              .focusProperties { down = actions.entry },
            // Solid, because the row runs over the picture.
            containerColor = if (chosen) Color.White else MyraColors.overlay,
            contentColor = if (chosen) MyraColors.ink else Color.White,
            focusedContainerColor = MyraColors.focusFill, focusedContentColor = MyraColors.ink,
          ) {
            Row(Modifier.align(Alignment.Center).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
              if (chosen) Icon(MyraIcons.check, null, Modifier.padding(end = 6.dp).size(13.dp))
              Text(option.label, style = MyraType.poster, maxLines = 1)
            }
          }
        }
      }
      if (item == null) {
        Column(Modifier.padding(start = Layout.titleStart, top = 205.dp)) {
          Text(if (failed) "Could not load a pick" else "No more picks for this mood", style = MyraType.headline)
          PillButton(if (failed) "Retry" else "Start again", {
            seen = emptyList()
            retry++
          }, Modifier.padding(top = 22.dp).then(action("play")))
        }
      } else {
        val card = item.card
        HeroContent(
          "A good one for tonight", card, null, item.reason, Modifier.padding(start = Layout.titleStart, top = 176.dp),
        ) {
          val menu = { shell.showCardMenu(card) }
          Row(Modifier.focusGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton(if (card.resume != null) "Resume" else "Play", { shell.playCard(card) }, action("play"), MyraIcons.play, prominent = true, onLongClick = menu)
            PillButton("Suggest another", { seen = seen + card.id }, action("another"), onLongClick = menu)
            PillButton("Details", { shell.open(card, "Pick for Me") }, action("details"), onLongClick = menu)
          }
        }
      }
    }
  }
  LaunchedEffect(item == null) {
    if (item == null) actions.key = "play"
    if (!memory.key.startsWith("mood:")) {
      if (item == null) memory.key = "play"
      memory.restore()
    }
  }
  PageFocus(memory)
}
