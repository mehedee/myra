package com.mehedee.myra.tv.ui.pages

import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.paging.LoadState
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.Text
import com.mehedee.myra.tv.ui.components.CardArt
import com.mehedee.myra.tv.ui.components.EmptyState
import com.mehedee.myra.tv.ui.components.ErrorState
import com.mehedee.myra.tv.ui.components.FocusSurface
import com.mehedee.myra.tv.ui.components.MyraIcons
import com.mehedee.myra.tv.ui.components.PageSkeleton
import com.mehedee.myra.tv.ui.components.PillButton
import com.mehedee.myra.tv.ui.components.ReturnLabel
import com.mehedee.myra.tv.ui.components.titles
import com.mehedee.myra.tv.ui.model.CollectionInfo
import com.mehedee.myra.tv.ui.model.CollectionLibrary
import com.mehedee.myra.tv.ui.model.CollectionShelf
import com.mehedee.myra.tv.ui.model.LibraryPages
import com.mehedee.myra.tv.ui.shell.FocusMemory
import com.mehedee.myra.tv.ui.shell.Load
import com.mehedee.myra.tv.ui.shell.LocalShell
import com.mehedee.myra.tv.ui.shell.PageFocus
import com.mehedee.myra.tv.ui.shell.PageIcons
import com.mehedee.myra.tv.ui.shell.leftOpensRail
import com.mehedee.myra.tv.ui.shell.rememberFocusMemory
import com.mehedee.myra.tv.ui.shell.rememberLoad
import com.mehedee.myra.tv.ui.shell.remembersFocus
import com.mehedee.myra.tv.ui.theme.Layout
import com.mehedee.myra.tv.ui.theme.MyraColors
import com.mehedee.myra.tv.ui.theme.MyraShapes
import com.mehedee.myra.tv.ui.theme.MyraType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

private const val NEW = "collections:new"
private const val NEW_SMART = "collections:newSmart"
private const val COLUMNS = 3
private val stripArt = DpSize(86.dp, 92.dp)

/** Every collection as a card: the viewer's own, then the smart ones that fill themselves. */
@Composable
fun CollectionsScreen() {
  val library = (LocalShell.current.source as? LibraryPages)?.collections
  if (library == null) {
    val shell = LocalShell.current
    val memory = rememberFocusMemory("action")
    EmptyState(PageIcons.collection, "No collections here", "This library cannot keep collections.", "Go to Home", { shell.openHome() }, buttonModifier = Modifier.remembersFocus(memory, "action"))
    PageFocus(memory)
    return
  }
  val (load, retry) = rememberLoad("collections") { library.shelf() }
  when (load) {
    Load.Loading -> PageSkeleton()
    is Load.Failed -> {
      val memory = rememberFocusMemory("retry")
      ErrorState(load.message, retry, buttonModifier = Modifier.remembersFocus(memory, "retry"))
      PageFocus(memory)
    }
    is Load.Ready -> Shelf(load.value, library)
  }
}

@Composable
private fun Shelf(shelf: CollectionShelf, library: CollectionLibrary) {
  val shell = LocalShell.current
  val scope = rememberCoroutineScope()
  val all = shelf.own + shelf.smart
  val memory = rememberFocusMemory(all.firstOrNull()?.id ?: NEW)
  LaunchedEffect(shelf) {
    if (memory.key != NEW && memory.key != NEW_SMART && all.none { it.id == memory.key }) {
      memory.key = all.firstOrNull()?.id ?: NEW
      if (shell.menu == null && !shell.formOpen && !shell.railFocused) memory.restore()
    }
  }
  Column(Modifier.fillMaxSize().padding(top = 32.dp)) {
    Row(Modifier.fillMaxWidth().padding(start = Layout.contentStart, end = 140.dp), verticalAlignment = Alignment.CenterVertically) {
      Text("Collections", Modifier.weight(1f), style = MyraType.headline)
      Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        PillButton(
          "New collection", { newCollection(shell, library, scope) },
          Modifier.leftOpensRail().remembersFocus(memory, NEW).testTag(NEW), MyraIcons.plus,
        )
        PillButton(
          "New smart collection", { SmartEditor(shell, library, scope, SmartEditor.starter(), isNew = true).show() },
          Modifier.remembersFocus(memory, NEW_SMART).testTag(NEW_SMART), MyraIcons.plus,
        )
      }
    }
    LazyVerticalGrid(
      GridCells.Fixed(COLUMNS), Modifier.fillMaxSize().padding(top = 8.dp),
      contentPadding = PaddingValues(start = Layout.contentStart, end = Layout.safeX, top = 10.dp, bottom = 40.dp),
      horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      heading("Your collections", "Hold OK on a film or series and choose Add to collection.".takeIf { shelf.own.isEmpty() })
      cards(shelf.own, memory, library, scope)
      heading("Smart collections", "They fill themselves by rules.".takeIf { shelf.smart.isEmpty() })
      cards(shelf.smart, memory, library, scope)
    }
  }
  PageFocus(memory)
}

private fun LazyGridScope.heading(title: String, hint: String?) = item(span = { GridItemSpan(maxLineSpan) }, key = "heading:$title") {
  Column {
    Text(title, style = MyraType.title)
    if (hint != null) Text(hint, Modifier.padding(top = 4.dp, bottom = 6.dp), style = MyraType.label, color = MyraColors.text3)
  }
}

private fun LazyGridScope.cards(list: List<CollectionInfo>, memory: FocusMemory, library: CollectionLibrary, scope: CoroutineScope) =
  itemsIndexed(list, key = { _, it -> it.id }) { index, collection ->
    val shell = LocalShell.current
    CollectionTile(
      collection, { shell.openCollection(collection.id) },
      Modifier.leftOpensRail(index % COLUMNS == 0).remembersFocus(memory, collection.id).testTag("collection:${collection.id}"),
    ) { collectionMenu(shell, library, collection, scope) }
  }

/** Three posters over the name and the count. The rules of a smart collection are on its page. */
@Composable
private fun CollectionTile(collection: CollectionInfo, onClick: () -> Unit, modifier: Modifier, onLongClick: () -> Unit) {
  val smart = collection.smart
  val count = titles(collection.count) + if (smart?.pinnedToHome == true) "  ·  On Home" else ""
  FocusSurface(
    onClick, "${collection.name}, $count", MyraShapes.card,
    modifier.fillMaxWidth().height(146.dp), onLongClick,
    containerColor = MyraColors.surface, focusedContainerColor = MyraColors.focusFill, focusedContentColor = MyraColors.ink,
  ) {
    Column {
      Row(Modifier.fillMaxWidth().height(92.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        repeat(CollectionInfo.POSTERS) { at ->
          val art = collection.posters.getOrNull(at)
          Box(Modifier.weight(1f).height(92.dp).background(MyraColors.surfaceRaised), Alignment.Center) {
            if (art != null) CardArt(art, stripArt, Modifier.fillMaxSize())
            else if (at == 1 && collection.posters.isEmpty()) Icon(PageIcons.collection, null, Modifier.size(26.dp), tint = MyraColors.text3)
          }
        }
      }
      Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
        Text(collection.name, style = MyraType.episode, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(count, style = MyraType.caption, color = LocalContentColor.current.copy(alpha = .8f), maxLines = 1)
      }
    }
  }
}

/** The titles of one collection. */
@Composable
fun CollectionScreen(id: String) {
  val shell = LocalShell.current
  val library = (shell.source as? LibraryPages)?.collections ?: return
  val (load, retry) = rememberLoad("collection:$id") { library.collection(id) }
  val back = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
  when (load) {
    Load.Loading -> PageSkeleton(Layout.safeX)
    is Load.Failed -> {
      val memory = rememberFocusMemory("retry")
      ErrorState(load.message, retry, buttonModifier = Modifier.remembersFocus(memory, "retry"))
      PageFocus(memory)
    }
    is Load.Ready -> load.value?.let { Titles(it, library) }
      // Deleted here or elsewhere: nothing is left to show.
      ?: LaunchedEffect(Unit) { back?.onBackPressed() }
  }
}

@Composable
private fun Titles(collection: CollectionInfo, library: CollectionLibrary) {
  val shell = LocalShell.current
  val scope = rememberCoroutineScope()
  val smart = collection.smart
  val cards = rememberPages("collection:${collection.id}") { library.titles(collection.id, it) }
  val memory = rememberFocusMemory("")
  Column(Modifier.fillMaxSize().padding(top = 30.dp)) {
    ReturnLabel("Collections", Modifier.padding(start = 52.dp))
    Row(Modifier.fillMaxWidth().padding(start = 56.dp, end = 56.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
      Column(Modifier.weight(1f).padding(end = 20.dp)) {
        Text(collection.name, style = MyraType.headline, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
          listOfNotNull(titles(collection.count), smart?.let { rulesLabel(it.rules) }).joinToString("  ·  "),
          Modifier.padding(top = 3.dp).testTag("collection:about"), style = MyraType.label, color = MyraColors.text2, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
      }
      Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        if (smart == null) PillButton(
          "Rename", { renameCollection(shell, library, collection, scope) }, Modifier.remembersFocus(memory, "edit").testTag("collection:edit"),
        ) else {
          PillButton(
            "Edit rules", { SmartEditor(shell, library, scope, smart, isNew = false).show() }, Modifier.remembersFocus(memory, "edit").testTag("collection:edit"),
          )
          PillButton(
            "More", { smartMenu(shell, library, collection, scope) }, Modifier.remembersFocus(memory, "more").testTag("collection:more"),
          )
        }
        if (smart == null) PillButton(
          "Delete", { deleteCollection(shell, library, collection, scope) }, Modifier.remembersFocus(memory, "delete").testTag("collection:delete"),
        )
      }
    }
    when {
      cards.loadState.refresh is LoadState.Error -> ErrorState("Could not load ${collection.name}.", cards::retry)
      cards.itemCount == 0 && cards.loadState.refresh is LoadState.NotLoading -> Column(
        Modifier.fillMaxSize().padding(bottom = 60.dp), Arrangement.Center, Alignment.CenterHorizontally,
      ) {
        Text("No titles yet", style = MyraType.title)
        Text(
          if (smart == null) "Hold OK on a film or series, then choose Add to collection." else "Titles appear here when they match every rule.",
          Modifier.padding(top = 6.dp), style = MyraType.label, color = MyraColors.text2,
        )
      }
      else -> TitleGrid(cards, memory, collection.name)
    }
  }
  KeepListFocus(cards, memory, "edit", setOf("edit", "more", "delete")) { it.id }
  PageFocus(memory)
}
