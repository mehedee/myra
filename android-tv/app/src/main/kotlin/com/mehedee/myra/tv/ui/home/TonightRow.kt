@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.mehedee.myra.tv.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewResponder
import androidx.compose.foundation.relocation.bringIntoViewResponder
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import com.mehedee.myra.tv.core.recommend.TonightPlanner
import com.mehedee.myra.tv.ui.components.CardArt
import com.mehedee.myra.tv.ui.components.Chip
import com.mehedee.myra.tv.ui.components.FocusSurface
import com.mehedee.myra.tv.ui.components.MyraIcons
import com.mehedee.myra.tv.ui.components.clockText
import com.mehedee.myra.tv.ui.components.duration
import com.mehedee.myra.tv.ui.components.hours24
import com.mehedee.myra.tv.ui.components.rememberPlaneColour
import com.mehedee.myra.tv.ui.model.HomeRow
import com.mehedee.myra.tv.ui.model.TonightBlock
import com.mehedee.myra.tv.ui.model.TonightChoice
import com.mehedee.myra.tv.ui.model.TonightFeed
import com.mehedee.myra.tv.ui.model.pickMoods
import com.mehedee.myra.tv.ui.shell.FocusMemory
import com.mehedee.myra.tv.ui.shell.LocalShell
import com.mehedee.myra.tv.ui.shell.MenuItem
import com.mehedee.myra.tv.ui.shell.MenuSpec
import com.mehedee.myra.tv.ui.shell.leftOpensRail
import com.mehedee.myra.tv.ui.shell.rememberFocusMemory
import com.mehedee.myra.tv.ui.shell.remembersFocus
import com.mehedee.myra.tv.ui.theme.Layout
import com.mehedee.myra.tv.ui.theme.MyraColors
import com.mehedee.myra.tv.ui.theme.MyraShapes
import com.mehedee.myra.tv.ui.theme.MyraType
import com.mehedee.myra.tv.ui.theme.PlaneColour
import java.time.LocalTime
import kotlinx.coroutines.launch

private const val FINISH = "finish"
private const val MOOD = "mood"
private const val SHUFFLE = "shuffle"
private const val PICK = "pick"
private const val VIEW = "view"
private val controls = listOf(FINISH, MOOD, SHUFFLE, PICK, VIEW)

private val blockHeight = 88.dp
private val lineHeight = 48.dp
/** From here a block has room for its picture beside its name; under [NAMED] it is a picture alone. */
private val WIDE = 200.dp
private val NAMED = 76.dp

internal fun HomeRow.tonightKeys(tonight: TonightFeed?) =
  tonight?.blocks.orEmpty().map { cardKey(id, it.card.id) } + controls.map { cardKey(id, it) }

/**
 * The evening as a line of four hours from now. Each block is as wide as the time it takes. Its controls stand
 * below it, so Down lands on the evening itself. Nothing here starts by itself.
 */
@Composable
internal fun TonightSection(row: HomeRow, tonight: State<TonightFeed?>?, page: FocusMemory) {
  val feed = tonight?.value
  val hours24 = hours24()
  fun clock(time: LocalTime) = clockText(time, hours24)
  val ends = feed?.blocks?.lastOrNull()?.let { clock(feed.time(it.end)) }
  Column(Modifier.padding(start = Layout.contentStart, end = Layout.safeX)) {
    Text(if (ends == null) "Tonight" else "Tonight, done by $ends", Modifier.testTag("tonight:title"), style = MyraType.title, maxLines = 1)
    // The whole section stays in view, whichever of its parts has the focus.
    Column(Modifier.padding(top = 11.dp).bringIntoViewResponder(WholeSection)) {
      when {
        feed == null -> Box(Modifier.fillMaxWidth().height(blockHeight).clip(MyraShapes.card).freeTime())
        feed.blocks.isEmpty() -> NothingFits(feed, ::clock)
        feed.choice.list -> BlockList(row.id, feed, page, ::clock)
        else -> Line(row.id, feed, page, ::clock)
      }
      Controls(row.id, feed, page, ::clock)
    }
  }
}

private object WholeSection : BringIntoViewResponder {
  override fun calculateRectForParent(localRect: Rect) = Rect(localRect.left, 0f, localRect.right, 1f)
  override suspend fun bringChildIntoView(localRect: () -> Rect?) {}
}

/** One line of focus targets. It returns to its last one when entered from above or below. */
@Composable
private fun Modifier.focusLine(memory: FocusMemory, keys: List<String>): Modifier {
  val rail = LocalShell.current.rail
  return focusProperties {
    enter = {
      if ((it == FocusDirection.Up || it == FocusDirection.Down) && memory.key in keys) memory.entry else FocusRequester.Default
    }
    exit = {
      when (it) {
        FocusDirection.Left -> rail
        FocusDirection.Right -> FocusRequester.Cancel
        else -> FocusRequester.Default
      }
    }
  }.focusGroup()
}

@Composable
private fun Line(row: String, feed: TonightFeed, page: FocusMemory, clock: (LocalTime) -> String) {
  val keys = feed.blocks.map { cardKey(row, it.card.id) }
  val inLine = rememberFocusMemory(keys.first())
  // A block that left hands its place to the first one.
  LaunchedEffect(keys) { if (inLine.key !in keys) inLine.key = keys.first() }
  BoxWithConstraints(Modifier.fillMaxWidth()) {
    val whole = maxWidth
    val minute = whole / TonightPlanner.LINE_MINUTES
    Column {
      Box(Modifier.fillMaxWidth().height(blockHeight).focusLine(inLine, keys)) {
        val end = minute * feed.blocks.last().end
        if (whole - end > 4.dp) {
          Box(Modifier.offset(x = end).width(whole - end).fillMaxHeight().clip(MyraShapes.card).freeTime())
        }
        if (feed.finish != null) {
          Spacer(Modifier.offset(x = minute * feed.limit - 1.dp).width(2.dp).fillMaxHeight().background(MyraColors.accent).testTag("tonight:limit"))
        }
        feed.blocks.forEachIndexed { index, block ->
          // Keyed, so that the focus stays with its title when the others move up.
          key(block.card.id) {
            Block(
              block, clock(feed.time(block.end)), (minute * block.minutes - 3.dp).coerceAtLeast(8.dp),
              Modifier.offset(x = minute * block.start).leftOpensRail(index == 0)
                .remembersFocus(page, keys[index]).remembersFocus(inLine, keys[index]).testTag("$row:${block.card.id}"),
            )
          }
        }
      }
      Ticks(feed, minute, clock)
    }
  }
}

/** "Now", and a mark at each full and half hour. */
@Composable
private fun Ticks(feed: TonightFeed, minute: Dp, clock: (LocalTime) -> String) {
  Box(Modifier.fillMaxWidth().padding(top = 5.dp).height(22.dp)) {
    Text("Now", Modifier.padding(top = 5.dp), style = MyraType.detail, color = MyraColors.text3)
    val first = 30 - feed.now.minute % 30
    for (at in first..TonightPlanner.LINE_MINUTES step 30) {
      val x = minute * at
      // Neither over "Now" nor past the end of the line.
      if (x < 66.dp || at > TonightPlanner.LINE_MINUTES - 9) continue
      Spacer(Modifier.offset(x = x).size(1.dp, 5.dp).background(MyraColors.text3))
      Text(
        clock(feed.time(at)), Modifier.offset(x = x - 40.dp).padding(top = 5.dp).width(80.dp),
        style = MyraType.detail, color = MyraColors.text3, textAlign = TextAlign.Center, maxLines = 1,
      )
    }
  }
}

/** The picture ends at the right on the diagonal of the heroes. */
private val cutRight = GenericShape { size, _ ->
  lineTo(size.width, 0f)
  lineTo(size.width - size.height * 78f / 318f, size.height)
  lineTo(0f, size.height)
  close()
}

@Composable
private fun Block(block: TonightBlock, ends: String, width: Dp, modifier: Modifier) {
  val shell = LocalShell.current
  val card = block.card
  val colour = rememberPlaneColour(card.backdrop)
  FocusSurface(
    onClick = { shell.open(card) },
    description = "${card.title}, ${length(block)}, ends $ends",
    shape = MyraShapes.card,
    modifier = modifier.size(width, blockHeight),
    onLongClick = { shell.showCardMenu(card) },
    onPlayKey = { shell.playCard(card) },
    contentColor = Color.White,
  ) {
    val quiet = Color.White.copy(alpha = PlaneColour.QUIET)
    if (width >= WIDE) Row(Modifier.fillMaxSize().drawBehind { drawRect(colour.value) }) {
      val picture = DpSize((width * .42f).coerceAtMost(170.dp), blockHeight)
      CardArt(card.backdrop, picture, Modifier.size(picture).clip(cutRight))
      Column(Modifier.weight(1f).fillMaxHeight().padding(start = 8.dp, end = 10.dp, top = 10.dp, bottom = 9.dp)) {
        Text(card.title, Modifier.weight(1f), style = MyraType.action, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(length(block), style = MyraType.detail, color = quiet, maxLines = 1)
        Text("Ends $ends", style = MyraType.detail, color = quiet, maxLines = 1)
      }
    } else Column(Modifier.fillMaxSize().drawBehind { drawRect(colour.value) }) {
      val named = width >= NAMED
      val picture = DpSize(width, if (named) blockHeight - 40.dp else blockHeight)
      CardArt(card.backdrop, picture, Modifier.size(picture))
      if (named) Column(Modifier.fillMaxSize().padding(horizontal = 7.dp, vertical = 3.dp)) {
        Text(card.title, style = MyraType.similar.copy(lineHeight = MyraType.detail.lineHeight), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(ends, style = MyraType.detail, color = quiet, maxLines = 1)
      }
    }
  }
}

private fun length(block: TonightBlock) = duration(block.minutes) + if (block.resume) " left" else ""

@Composable
private fun BlockList(row: String, feed: TonightFeed, page: FocusMemory, clock: (LocalTime) -> String) {
  val shell = LocalShell.current
  Column(Modifier.fillMaxWidth().focusGroup(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
    feed.blocks.forEach { block -> key(block.card.id) {
      val card = block.card
      val ends = "${length(block)}, ends ${clock(feed.time(block.end))}"
      FocusSurface(
        onClick = { shell.open(card) }, description = "${card.title}, $ends", shape = MyraShapes.card,
        modifier = Modifier.fillMaxWidth().height(lineHeight).leftOpensRail()
          .remembersFocus(page, cardKey(row, card.id)).testTag("$row:${card.id}"),
        onLongClick = { shell.showCardMenu(card) }, onPlayKey = { shell.playCard(card) },
        containerColor = MyraColors.surface, focusedContainerColor = MyraColors.focusFill, focusedContentColor = MyraColors.ink,
      ) {
        Row(Modifier.fillMaxSize().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
          val picture = DpSize(64.dp, 36.dp)
          CardArt(card.backdrop, picture, Modifier.size(picture).clip(MyraShapes.still))
          Text(clock(feed.time(block.start)), Modifier.padding(start = 14.dp).width(76.dp), style = MyraType.label, maxLines = 1)
          Text(card.title, Modifier.weight(1f), style = MyraType.action, maxLines = 1, overflow = TextOverflow.Ellipsis)
          Text(ends, Modifier.padding(horizontal = 10.dp), style = MyraType.label, maxLines = 1)
        }
      }
    } }
  }
}

/** Says why the line is empty, and what would fit. */
@Composable
private fun NothingFits(feed: TonightFeed, clock: (LocalTime) -> String) {
  val blocked = feed.blocked
  val (what, why) = when {
    blocked != null && feed.finish != null -> "Nothing fits before ${clock(feed.finish)}" to
      "${blocked.card.title} is the shortest: ${duration(blocked.minutes)}. It would end at ${clock(feed.time(blocked.minutes))}."
    blocked != null -> "Nothing fits into four hours" to "${blocked.card.title} is the shortest: ${duration(blocked.minutes)}."
    feed.choice.mood != null -> "Nothing for this mood" to "Choose another mood below."
    else -> "Nothing to plan yet" to "Myra needs the running times of your films. They come with the film details."
  }
  Box(Modifier.fillMaxWidth().height(blockHeight).clip(MyraShapes.card).freeTime(), contentAlignment = Alignment.CenterStart) {
    Column(Modifier.padding(horizontal = 18.dp).testTag("tonight:empty")) {
      Text(what, style = MyraType.action, maxLines = 1)
      Text(why, Modifier.padding(top = 3.dp), style = MyraType.label, color = MyraColors.text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
  }
}

@Composable
private fun Controls(row: String, feed: TonightFeed?, page: FocusMemory, clock: (LocalTime) -> String) {
  val shell = LocalShell.current
  val scope = rememberCoroutineScope()
  val keys = remember(row) { controls.map { cardKey(row, it) } }
  val memory = rememberFocusMemory(keys.first())
  val choice = feed?.choice ?: TonightChoice()
  fun change(edit: (TonightChoice) -> TonightChoice) = scope.launch { shell.source.changeTonight(edit) }
  fun control(id: String) = cardKey(row, id).let {
    Modifier.remembersFocus(page, it).remembersFocus(memory, it).testTag("$row:$id")
  }
  fun <T> choose(title: String, options: List<Pair<T, String>>, chosen: T, edit: (TonightChoice, T) -> TonightChoice) {
    shell.showMenu(MenuSpec(
      title,
      items = options.map { (value, label) ->
        MenuItem(label, if (value == chosen) MyraIcons.check else null) {
          change { edit(it, value) }
          shell.close(false, scope)
        }
      },
      initialIndex = options.indexOfFirst { it.first == chosen }.coerceAtLeast(0),
    ))
  }
  Row(Modifier.padding(top = 12.dp).focusLine(memory, keys), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Chip(
      if (feed?.finish == null) "Finish any time" else "Finish by ${clock(feed.finish)}", feed?.finish != null,
      {
        choose<Long?>(
          "Finish by", listOf(null to "Any time") + feed?.finishTimes.orEmpty().map { it.at to clock(it.time) },
          choice.finishBy.takeIf { feed?.finish != null },
        ) { now, at -> now.copy(finishBy = at) }
      },
      control(FINISH).leftOpensRail(), opens = true,
    )
    Chip(
      pickMoods.firstOrNull { it.id == choice.mood }?.label ?: "Any mood", choice.mood != null,
      {
        choose("Mood", pickMoods.map { it.id to it.label }, choice.mood ?: ANY_MOOD) { now, mood ->
          now.copy(mood = mood.takeUnless { it == ANY_MOOD })
        }
      },
      control(MOOD), opens = true,
    )
    Chip("Shuffle", false, { change { it.copy(shuffle = it.shuffle + 1) } }, control(SHUFFLE))
    Chip("Pick for Me", false, { shell.showPick(choice.mood ?: ANY_MOOD) }, control(PICK))
    Chip(if (choice.list) "Show as a line" else "Show as a list", false, { change { it.copy(list = !it.list) } }, control(VIEW))
  }
}

private const val ANY_MOOD = "any"

/** Diagonal hairlines for time that is still free. */
private fun Modifier.freeTime() = drawWithCache {
  val step = 11.dp.toPx()
  val lines = Path().apply {
    var x = -size.height
    while (x < size.width) {
      moveTo(x, size.height)
      lineTo(x + size.height / 2, 0f)
      x += step
    }
  }
  val stroke = Stroke(1.dp.toPx())
  onDrawBehind {
    drawRect(MyraColors.surface)
    clipRect { drawPath(lines, MyraColors.line, style = stroke) }
  }
}
