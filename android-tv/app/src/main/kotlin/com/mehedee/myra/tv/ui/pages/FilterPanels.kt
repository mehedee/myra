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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.Text
import com.mehedee.myra.tv.ui.components.*
import com.mehedee.myra.tv.ui.model.*
import com.mehedee.myra.tv.ui.shell.MenuSpec
import com.mehedee.myra.tv.ui.shell.Pivot
import com.mehedee.myra.tv.ui.theme.*
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** A list longer than this gets a way to find a value. */
private const val FIND_FROM = 12
private val rowHeight = 40.dp
private val rowGap = 6.dp
private val rowStep = rowHeight + rowGap

/** What the filter panels read and change. They draw the filter and the counts as they are now. */
internal class FilterControls(
  val filter: StateFlow<BrowseFilter?>,
  val options: StateFlow<BrowseOptions?>,
  val change: (BrowseFilter) -> Unit,
)

/** The values of one facet with check marks and counts. It stays open, with focus on the row that OK changed. */
internal fun facetPanel(controls: FilterControls, facet: Facet, parent: MenuSpec? = null): MenuSpec =
  MenuSpec(facet.name, items = emptyList(), parent = parent, body = { first -> FacetList(controls, facet, first) })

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
    }, Modifier.testTag("facet:clear"))
  }
  if (all.size > FIND_FROM) FindField(
    find, "Find a ${facet.name.lowercase()}", editing, field,
    onEdit = { editing = true }, onChange = { find = it },
    onDone = {
      editing = false
      scope.launch { focusList() }
    },
  )
  Spacer(Modifier.height(6.dp))
  if (all.isEmpty()) {
    // Something always holds the focus while the panel is open.
    PanelRow("Nothing to filter by", {}, Modifier.focusRequester(first).testTag("facet:none"))
    return
  }
  if (shown.isEmpty()) Text("No match", Modifier.padding(12.dp), style = MyraType.menu, color = MyraColors.text2)
  // Whole rows only: the height holds a number of them, and the focused one rests on a row's place.
  val rows = if (all.size > FIND_FROM) 6 else 7
  Pivot(rowGap + rowStep * 2) {
    LazyColumn(
      Modifier.heightIn(max = rowStep * rows + rowGap).focusGroup().testTag("facet:list"), state = list,
      contentPadding = PaddingValues(vertical = rowGap), verticalArrangement = Arrangement.spacedBy(rowGap),
    ) {
      itemsIndexed(shown, key = { _, value -> value.label }) { index, value ->
        val on = value.isChosen(facet, filter)
        PanelRow(
          value.label, { controls.change((controls.filter.value ?: filter).toggling(facet, value.label)) },
          Modifier.testTag("value:${value.label}")
            .then(if (index == 0) Modifier.focusRequester(row) else Modifier)
            .then(if (find.isBlank() && index == start) Modifier.focusRequester(first) else Modifier),
          count = value.count, checked = on,
        )
      }
    }
  }
}

/** Shows what is typed; OK opens the TV keyboard, and its Done key goes on to the matches. */
@Composable
private fun FindField(
  text: String, hint: String, editing: Boolean, requester: FocusRequester,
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
  if (editing) Box(size.border(1.dp, MyraColors.currentIcon, MyraShapes.option).padding(horizontal = 12.dp), contentAlignment = Alignment.CenterStart) {
    BasicTextField(
      text, onChange, Modifier.fillMaxWidth().focusRequester(input).testTag("find:input"), singleLine = true,
      textStyle = MyraType.menu.copy(color = MyraColors.text), cursorBrush = SolidColor(Color.White),
      keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { done() }),
    )
  } else FocusSurface(
    onEdit, if (text.isEmpty()) hint else "$hint, $text", MyraShapes.option, size.focusRequester(requester).testTag("find"),
    containerColor = MyraColors.surfaceRaised, focusedContainerColor = MyraColors.focusFill, focusedContentColor = MyraColors.ink,
  ) {
    Row(Modifier.align(Alignment.CenterStart).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
      Icon(MyraIcons.search, null, Modifier.size(15.dp))
      Text(text.ifEmpty { hint }, Modifier.padding(start = 10.dp), style = MyraType.menu, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
  }
}

/** A row of a filter panel: a check box when [checked] is given, a value under the label, or a count at the end. */
@Composable
private fun PanelRow(
  label: String, onClick: () -> Unit, modifier: Modifier = Modifier, count: Int? = null, checked: Boolean? = null, detail: String? = null,
) {
  FocusSurface(
    onClick, listOfNotNull(label, detail, count?.let(::titles), "selected".takeIf { checked == true }).joinToString(", "), MyraShapes.option,
    modifier.fillMaxWidth().height(if (detail == null) rowHeight else 56.dp),
    focusedContainerColor = MyraColors.focusFill, focusedContentColor = MyraColors.ink,
  ) {
    Row(Modifier.align(Alignment.CenterStart).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
      if (checked != null) {
        Box(Modifier.size(16.dp).border(1.5.dp, LocalContentColor.current.copy(alpha = if (checked) 1f else .55f), MyraShapes.badge), Alignment.Center) {
          if (checked) Icon(MyraIcons.check, null, Modifier.size(10.dp))
        }
        Spacer(Modifier.width(12.dp))
      }
      Column(Modifier.weight(1f)) {
        Text(label, style = MyraType.menu, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (detail != null) Text(detail, style = MyraType.caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
      }
      if (count != null) Text(
        "%,d".format(count), Modifier.padding(start = 10.dp), style = MyraType.label.copy(fontFeatureSettings = "tnum"),
        color = LocalContentColor.current.copy(alpha = .75f), maxLines = 1,
      )
    }
  }
}

/** The filters that are used less: library, running time and rating. OK steps through the last two. */
internal fun morePanel(controls: FilterControls, library: Boolean, open: (MenuSpec) -> Unit): MenuSpec {
  lateinit var spec: MenuSpec
  spec = MenuSpec("More filters", items = emptyList(), body = { first ->
    val filter = controls.filter.collectAsState().value ?: BrowseFilter()
    val initial = remember { spec.initialIndex }
    fun place(index: Int) = Modifier.onFocusChanged { if (it.isFocused) spec.initialIndex = index }
      .then(if (index == initial) Modifier.focusRequester(first) else Modifier)
    val rows = buildList<@Composable (Int) -> Unit> {
      if (library) add { index ->
        PanelRow("Library", { open(facetPanel(controls, Facet.Library, spec)) }, place(index).testTag("more:library"),
          detail = filter.values[Facet.Library]?.joinToString(", ") ?: "Any")
      }
      add { index ->
        PanelRow("Runtime", {
          val ranges = listOf(null) + RuntimeRange.entries
          controls.change(filter.copy(runtime = ranges[(ranges.indexOf(filter.runtime) + 1) % ranges.size]))
        }, place(index).testTag("more:runtime"), detail = filter.runtime?.label ?: "Any")
      }
      add { index ->
        PanelRow("Minimum rating", {
          val ratings = listOf(null, 6, 7, 8)
          controls.change(filter.copy(minRating = ratings[(ratings.indexOf(filter.minRating) + 1) % ratings.size]))
        }, place(index).testTag("more:rating"), detail = filter.minRating?.let { "$it+" } ?: "Any")
      }
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { rows.forEachIndexed { index, row -> row(index) } }
  })
  return spec
}

/** The text of a facet chip: "Language", "Language · Hindi" or "Year · 3". */
internal fun facetLabel(facet: Facet, filter: BrowseFilter): String {
  val chosen = filter.values[facet].orEmpty()
  return when (chosen.size) {
    0 -> facet.name
    1 -> "${facet.name} · ${chosen.first()}"
    else -> "${facet.name} · ${chosen.size}"
  }
}
