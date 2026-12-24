package com.mehedee.myra.tv.ui.pages

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.Text
import com.mehedee.myra.tv.ui.components.*
import com.mehedee.myra.tv.ui.model.*
import com.mehedee.myra.tv.core.home.HomeCategoryKind
import com.mehedee.myra.tv.ui.shell.FocusMemory
import com.mehedee.myra.tv.ui.shell.Load
import com.mehedee.myra.tv.ui.shell.LocalShell
import com.mehedee.myra.tv.ui.shell.MenuSpec
import com.mehedee.myra.tv.ui.shell.Pivot
import com.mehedee.myra.tv.ui.shell.rememberLoad
import com.mehedee.myra.tv.ui.shell.remembersFocus
import com.mehedee.myra.tv.ui.theme.*
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** A list longer than this gets a way to find a value. */
private const val FIND_FROM = 12
private val rowHeight = 40.dp
private val rowGap = 6.dp
private val rowStep = rowHeight + rowGap

/** [rows] whole rows and half of the next one, which shows that the list goes on. The focused row is always whole. */
private fun listHeight(rows: Int) = rowGap + rowStep * rows + rowHeight / 2

/** What the filter panels read and change. They draw the filter and the counts as they are now. */
internal class FilterControls(
  val filter: StateFlow<BrowseFilter?>,
  val options: StateFlow<BrowseOptions?>,
  /** The Home category that the page lists, which can be pinned from here. */
  val category: HomeCategoryKind?,
  val change: (BrowseFilter) -> Unit,
)

/** The values of one facet with check marks and counts. It stays open, with focus on the row that OK changed. */
internal fun facetPanel(controls: FilterControls, facet: Facet, parent: MenuSpec? = null): MenuSpec =
  MenuSpec(facet.label, items = emptyList(), parent = parent, body = { first -> FacetList(controls, facet, first) })

@Composable
private fun ColumnScope.FacetList(controls: FilterControls, facet: Facet, first: FocusRequester) {
  val filter = controls.filter.collectAsState().value ?: BrowseFilter()
  val options by controls.options.collectAsState()
  val all = options?.values?.get(facet).orEmpty()
  val chosen = filter.values[facet].orEmpty()
  var find by remember { mutableStateOf("") }
  var editing by remember { mutableStateOf(false) }
  val shown = remember(all, find) { if (find.isBlank()) all else all.filter { it.label.contains(find.trim(), ignoreCase = true) } }
  // Opens on the first chosen value, or at the top.
  val start = remember(all.isEmpty()) { all.indexOfFirst { it.isChosen(facet, filter) }.coerceAtLeast(0) }
  val list = rememberLazyListState(start)
  val scope = rememberCoroutineScope()
  val row = remember { FocusRequester() }
  val field = remember { FocusRequester() }
  // Once there, the field stays: the list may shrink while the viewer types.
  var searchable by remember { mutableStateOf(false) }
  if (all.size > FIND_FROM) searchable = true
  // A rebuild can take away the value that has the focus. Then the value in its place gets it.
  val memory = remember { FocusMemory(shown.getOrNull(start)?.let { valueKey(it.label) } ?: NO_VALUES) }
  val labels = shown.map { it.label }
  val last = remember { arrayOf(emptyList<String>()) }
  LaunchedEffect(labels) {
    val before = last[0]
    last[0] = labels
    val key = memory.key
    if (editing || key == FIND || key == CLEAR || labels.any { valueKey(it) == key } || labels.isEmpty() && key == NO_VALUES) return@LaunchedEffect
    val at = if (key == NO_VALUES) start else before.indexOfFirst { valueKey(it) == key }
    val next = labels.getOrNull(at.coerceIn(0, maxOf(0, labels.lastIndex)))
    memory.key = when {
      next != null -> valueKey(next)
      all.isEmpty() -> NO_VALUES
      else -> FIND
    }
    if (next != null) list.scrollToItem(labels.indexOf(next))
    memory.restore()
  }
  suspend fun focusList() {
    list.scrollToItem(0)
    withFrameNanos { }
    // Nothing found: focus stays on the way to look for something else.
    if (runCatching { row.requestFocus() }.isFailure) runCatching { field.requestFocus() }
  }

  Row(Modifier.fillMaxWidth().height(38.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(
      if (chosen.isEmpty()) "Any" else "${chosen.size} selected", Modifier.weight(1f).testTag("facet:state"),
      style = MyraType.label, color = MyraColors.text2,
    )
    if (chosen.isNotEmpty()) PillButton("Clear", {
      // The button goes, so focus moves to the list first.
      scope.launch {
        focusList()
        controls.change(filter.choosing(facet, emptySet()))
      }
    }, Modifier.remembersFocus(memory, CLEAR).testTag("facet:clear"))
  }
  if (searchable) FindField(
    find, "Find a ${facet.label.lowercase()}", editing, field, Modifier.remembersFocus(memory, FIND),
    onEdit = { editing = true }, onChange = { find = it },
    onDone = {
      editing = false
      scope.launch { focusList() }
    },
  )
  Spacer(Modifier.height(6.dp))
  if (all.isEmpty()) {
    // Something always holds the focus while the panel is open.
    PanelRow("Nothing to filter by", {}, Modifier.focusRequester(first).remembersFocus(memory, NO_VALUES).testTag("facet:none"))
    return
  }
  if (shown.isEmpty()) Text("No match", Modifier.padding(12.dp), style = MyraType.menu, color = MyraColors.text2)
  val rows = if (searchable) 5 else 6
  Pivot(rowGap + rowStep * 2) {
    LazyColumn(
      Modifier.heightIn(max = listHeight(rows)).focusGroup().testTag("facet:list"), state = list,
      contentPadding = PaddingValues(vertical = rowGap), verticalArrangement = Arrangement.spacedBy(rowGap),
    ) {
      itemsIndexed(shown, key = { _, value -> value.label }) { index, value ->
        val on = value.isChosen(facet, filter)
        PanelRow(
          value.label, { controls.change((controls.filter.value ?: filter).toggling(facet, value.label)) },
          Modifier.testTag("value:${value.label}").remembersFocus(memory, valueKey(value.label))
            .then(if (index == 0) Modifier.focusRequester(row) else Modifier)
            .then(if (find.isBlank() && index == start) Modifier.focusRequester(first) else Modifier),
          count = value.count, checked = on,
        )
      }
    }
  }
}

private const val FIND = "find"
private const val CLEAR = "clear"
private const val NO_VALUES = "none"
private fun valueKey(label: String) = "value:$label"

/** Shows what is typed; OK opens the TV keyboard, and its Done key goes on to the matches. */
@Composable
private fun FindField(
  text: String, hint: String, editing: Boolean, requester: FocusRequester, remembers: Modifier,
  onEdit: () -> Unit, onChange: (String) -> Unit, onDone: () -> Unit,
) {
  val keyboard = LocalSoftwareKeyboardController.current
  val input = remember { FocusRequester() }
  fun done() {
    keyboard?.hide()
    onDone()
  }
  BackHandler(editing) { done() }
  LaunchedEffect(editing) {
    if (!editing) return@LaunchedEffect
    withFrameNanos { }
    runCatching { input.requestFocus() }
    keyboard?.show()
  }
  val size = Modifier.padding(top = 6.dp).fillMaxWidth().height(40.dp)
  if (editing) Box(size.border(1.dp, MyraColors.text, MyraShapes.option).padding(horizontal = 12.dp), contentAlignment = Alignment.CenterStart) {
    BasicTextField(
      text, onChange, Modifier.fillMaxWidth().focusRequester(input).testTag("find:input"), singleLine = true,
      textStyle = MyraType.menu.copy(color = MyraColors.text), cursorBrush = SolidColor(Color.White),
      keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { done() }),
    )
  } else FocusSurface(
    onEdit, if (text.isEmpty()) hint else "$hint, $text", MyraShapes.option, size.focusRequester(requester).then(remembers).testTag("find"),
    containerColor = MyraColors.surfaceRaised, focusedContainerColor = MyraColors.focusFill, focusedContentColor = MyraColors.ink,
  ) {
    Row(Modifier.align(Alignment.CenterStart).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
      Icon(MyraIcons.search, null, Modifier.size(15.dp))
      Text(text.ifEmpty { hint }, Modifier.padding(start = 10.dp), style = MyraType.menu, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
  }
}

/** A row of a panel: a check box when [checked] is given, a count at the end, or the [value] that is on. */
@Composable
private fun PanelRow(
  label: String, onClick: () -> Unit, modifier: Modifier = Modifier, count: Int? = null, checked: Boolean? = null, value: String? = null,
) {
  FocusSurface(
    onClick, listOfNotNull(label, value, count?.let(::titles), "selected".takeIf { checked == true }).joinToString(", "), MyraShapes.option,
    modifier.fillMaxWidth().height(rowHeight),
    focusedContainerColor = MyraColors.focusFill, focusedContentColor = MyraColors.ink,
  ) {
    Row(Modifier.align(Alignment.CenterStart).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
      if (checked != null) {
        Box(Modifier.size(16.dp).border(1.5.dp, LocalContentColor.current.copy(alpha = if (checked) 1f else .55f), MyraShapes.badge), Alignment.Center) {
          if (checked) Icon(MyraIcons.check, null, Modifier.size(10.dp))
        }
        Spacer(Modifier.width(12.dp))
      }
      Text(label, if (value == null) Modifier.weight(1f) else Modifier, style = MyraType.menu, maxLines = 1, overflow = TextOverflow.Ellipsis)
      if (value != null) Text(
        value, Modifier.padding(start = 14.dp).weight(1f), style = MyraType.label, textAlign = TextAlign.End,
        color = LocalContentColor.current.copy(alpha = .75f), maxLines = 1, overflow = TextOverflow.Ellipsis,
      )
      if (count != null) Text(
        "%,d".format(count), Modifier.padding(start = 10.dp), style = MyraType.label.copy(fontFeatureSettings = "tnum"),
        color = LocalContentColor.current.copy(alpha = .75f), maxLines = 1,
      )
    }
  }
}

/** One entry of a panel whose rows do not change place. */
private class Entry(val key: String, val row: @Composable (Modifier) -> Unit)

/** [entries] as a list. Focus starts on the one with the key [start]. */
@Composable
private fun EntryList(entries: List<Entry>, start: String, first: FocusRequester, onFocus: (String) -> Unit = {}) {
  val at = remember { entries.indexOfFirst { it.key == start }.coerceAtLeast(0) }
  val list = rememberLazyListState((at - 2).coerceAtLeast(0))
  Pivot(rowGap + rowStep * 2) {
    LazyColumn(
      Modifier.heightIn(max = listHeight(7)).focusGroup().testTag("panel:list"), state = list,
      contentPadding = PaddingValues(vertical = rowGap), verticalArrangement = Arrangement.spacedBy(rowGap),
    ) {
      itemsIndexed(entries, key = { _, entry -> entry.key }) { index, entry ->
        entry.row(
          Modifier.testTag("panel:${entry.key}").onFocusChanged { if (it.isFocused) onFocus(entry.key) }
            .then(if (index == at) Modifier.focusRequester(first) else Modifier),
        )
      }
    }
  }
}

/** A facet is offered when it has two values to choose between, or one that is on. */
internal fun offered(facet: Facet, options: BrowseOptions?, filter: BrowseFilter): Boolean =
  options?.values?.get(facet).orEmpty().size > 1 || !filter.values[facet].isNullOrEmpty()

private const val SORT = "sort"

/**
 * "Filter and sort": the order, each facet with what is on, and the switches. A facet opens its own list, and
 * Back returns here to the same row. The page behind follows every change.
 */
internal fun filterPanel(controls: FilterControls, open: (MenuSpec) -> Unit): MenuSpec {
  lateinit var spec: MenuSpec
  // Kept while a list is open over this panel.
  var at = SORT
  var facets: List<Facet>? = null
  spec = MenuSpec("Filter and sort", items = emptyList(), body = { first ->
    val filter = controls.filter.collectAsState().value ?: BrowseFilter()
    val options by controls.options.collectAsState()
    val pin = controls.category?.let { pinEntry(it) }
    // A choice in one facet can leave another without values. The rows stay as they were when the panel opened.
    val shown = facets ?: Facet.entries.filter { offered(it, options, filter) }.also { if (options != null) facets = it }
    val scope = rememberCoroutineScope()
    var restart by remember { mutableIntStateOf(0) }
    val entries = buildList {
      add(Entry(SORT) { modifier ->
        PanelRow("Sort", { open(sortPanel(controls, spec)) }, modifier, value = filter.sort.label + if (filter.reverse) ", reversed" else "")
      })
      shown.forEach { facet ->
        add(Entry(facet.name) { modifier ->
          PanelRow(facet.label, { open(facetPanel(controls, facet, spec)) }, modifier, value = filter.values[facet]?.joinToString(", ") ?: "Any")
        })
      }
      // The page of a suggestion row never has them.
      if (!filter.suggested) add(Entry("watched") { modifier ->
        PanelRow("Hide watched", { controls.change(filter.copy(unwatchedOnly = !filter.unwatchedOnly)) }, modifier, checked = filter.unwatchedOnly)
      })
      pin?.let(::add)
      if (filter.activeCount > 0) add(Entry("clear") { modifier ->
        // The row goes, so the focus moves to the first one before it.
        PanelRow("Clear all", { at = SORT; restart++ }, modifier)
      })
    }
    key(restart) {
      EntryList(entries, at, first) { at = it }
      LaunchedEffect(Unit) {
        if (restart == 0) return@LaunchedEffect
        withFrameNanos { }
        runCatching { first.requestFocus() }
        scope.launch { controls.filter.value?.let { controls.change(it.cleared()) } }
      }
    }
  })
  return spec
}

/** The orders, and "Reverse order". */
private fun sortPanel(controls: FilterControls, parent: MenuSpec): MenuSpec =
  MenuSpec("Sort", items = emptyList(), parent = parent, body = { first ->
    val filter = controls.filter.collectAsState().value ?: BrowseFilter()
    val entries = BrowseSort.entries.map { sort ->
      Entry("sort:${sort.name}") { modifier ->
        PanelRow(sort.label, { controls.change(filter.copy(sort = sort, reverse = false)) }, modifier, checked = sort == filter.sort)
      }
    } + Entry("reverse") { modifier ->
      PanelRow("Reverse order", { controls.change(filter.copy(reverse = !filter.reverse)) }, modifier, checked = filter.reverse)
    }
    EntryList(entries, "sort:${filter.sort.name}", first)
  })

/** Pins the category of the page to the top of Home, or takes it off again. */
@Composable
private fun pinEntry(category: HomeCategoryKind): Entry? {
  val source = LocalShell.current.source as? HomeCustomiser ?: return null
  val scope = rememberCoroutineScope()
  val choices = (rememberLoad("homeChoices") { source.homeChoices() }.first as? Load.Ready)?.value ?: return null
  val pinned = choices.categories.firstOrNull { it.id == category.id }?.pinned ?: return null
  return Entry("pin") { modifier ->
    PanelRow("Pin to the top of Home", { scope.launch { source.setHomePinned(category.id, !pinned) } }, modifier, checked = pinned)
  }
}
