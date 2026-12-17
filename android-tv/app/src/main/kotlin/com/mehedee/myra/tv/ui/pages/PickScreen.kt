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
  Box(Modifier.fillMaxSize()) {
    Backdrop(item?.card?.backdrop, pick = true)
    ReturnLabel("Pick for Me", Modifier.padding(start = 52.dp, top = 34.dp))
    Row(Modifier.padding(start = 49.dp, end = 48.dp, top = 76.dp)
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
          containerColor = if (chosen) MyraColors.selected else MyraColors.mood,
          contentColor = if (chosen) MyraColors.selectedText else MyraColors.text,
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
      Column(Modifier.padding(start = 56.dp, top = 205.dp)) {
        Text(if (failed) "Could not load a pick" else "No more picks for this mood", style = MyraType.headline)
        PillButton(if (failed) "Retry" else "Start again", {
          seen = emptyList()
          retry++
        }, Modifier.padding(top = 22.dp).then(action("play")))
      }
    } else {
      val card = item.card
      Column(Modifier.padding(start = 55.dp, top = 169.dp).width(600.dp).height(203.dp)) {
        Text("TONIGHT’S PICK", style = MyraType.section, color = MyraColors.section)
        Spacer(Modifier.height(10.dp))
        Text(card.title, style = if (card.title.length > 26) MyraType.compact else MyraType.display,
          maxLines = 2, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(15.dp))
        MetadataLine(listOfNotNull(card.year?.toString(), card.lengthLabel, card.language, card.genre), score = card.score)
        Spacer(Modifier.height(25.dp))
        Text(card.synopsis, Modifier.width(340.dp).heightIn(max = if (card.title.length > 26) 22.dp else 66.dp),
          style = MyraType.body, color = MyraColors.body, overflow = TextOverflow.Ellipsis)
      }
      Column(Modifier.padding(start = 56.dp, top = 379.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Icon(MyraIcons.similar, null, Modifier.size(16.dp), tint = MyraColors.currentIcon)
          Text(item.reason, Modifier.padding(start = 7.dp), style = MyraType.menu, color = MyraColors.text2, maxLines = 1)
        }
        item.minutes?.let {
          Row(Modifier.padding(top = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(MyraIcons.clock, null, Modifier.size(15.dp), tint = MyraColors.currentIcon)
            TvClock(Modifier.padding(start = 7.dp), it, finishOnly = true)
          }
        }
      }
      Row(Modifier.padding(start = 56.dp, top = 461.dp).focusGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        PillButton("Play", { shell.playCard(card) }, action("play"), MyraIcons.play)
        PillButton("Suggest Another", { seen = seen + card.id }, action("another"), MyraIcons.shuffle)
        PillButton("Details", { shell.open(card, "Pick for Me") }, action("details"), MyraIcons.info)
        PillButton("Not Tonight", {
          seen = seen + card.id
          scope.launch { shell.source.deferPick(card.id) }
        }, action("defer"), MyraIcons.moon)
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
