@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.mehedee.myra.tv.ui.pages

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.mehedee.myra.tv.ui.components.FocusSurface
import com.mehedee.myra.tv.ui.model.FixResult
import com.mehedee.myra.tv.ui.model.MatchFixer
import com.mehedee.myra.tv.ui.model.MatchOption
import com.mehedee.myra.tv.ui.model.TitleCard
import com.mehedee.myra.tv.ui.model.TitleKind
import com.mehedee.myra.tv.ui.theme.Layout
import com.mehedee.myra.tv.ui.theme.MyraColors
import com.mehedee.myra.tv.ui.theme.MyraShapes
import com.mehedee.myra.tv.ui.theme.MyraType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** What the form holds, and whether it can be sent. */
internal data class FixForm(val name: String, val year: String, val kind: TitleKind) {
  val problem: String?
    get() = when {
      name.isBlank() -> "Enter a name."
      year.isNotEmpty() && !yearPattern.matches(year) -> "Enter a four-digit year, or leave it empty."
      else -> null
    }

  private companion object {
    val yearPattern = Regex("(19|20)[0-9]{2}")
  }
}

/** Search results with the form that asked for them; they are stale once it reads otherwise. */
internal data class FoundMatches(val query: FixForm, val options: List<MatchOption>) {
  fun optionsFor(form: FixForm): List<MatchOption>? = options.takeIf { query.asks() == form.asks() }

  private fun FixForm.asks() = copy(name = name.trim())
}

/** The Correct Match form, in the style of the side panel. */
@Composable
internal fun FixMatchPanel(
  card: TitleCard,
  fixer: MatchFixer,
  onDismiss: () -> Unit,
  onUpdated: (FixResult.Updated) -> Unit,
) = key(card.id) {
  var form by remember { mutableStateOf(FixForm(card.title, card.year?.toString().orEmpty(), card.kind)) }
  var canSearch by remember { mutableStateOf<Boolean?>(null) }
  var found by remember { mutableStateOf<FoundMatches?>(null) }
  var problem by remember { mutableStateOf<String?>(null) }
  var busy by remember { mutableStateOf(false) }
  val scope = rememberCoroutineScope()
  val first = remember { FocusRequester() }
  BackHandler(onBack = onDismiss)
  LaunchedEffect(Unit) {
    canSearch = fixer.canSearchMatches()
  }
  LaunchedEffect(Unit) {
    repeat(5) {
      withFrameNanos { }
      if (runCatching { first.requestFocus() }.isSuccess) return@LaunchedEffect
    }
  }

  /** A changed name, year or type drops the results, also when it is changed back. */
  fun edit(next: FixForm) {
    if (next == form) return
    form = next
    found = null
    problem = null
  }

  /** One request at a time; a second press waits for the first to finish. */
  fun run(action: suspend () -> Unit) {
    problem = form.problem
    if (problem != null || busy) return
    busy = true
    val asked = form
    scope.launch {
      try {
        action()
      } catch (error: CancellationException) {
        throw error
      } catch (error: Exception) {
        if (form == asked) problem = error.message ?: "That did not work."
      } finally {
        busy = false
      }
    }
  }
  fun save(option: MatchOption?) = run {
    val year = option?.year ?: form.year.ifEmpty { null }
    when (val result = fixer.fixMatch(card.id, option?.title ?: form.name.trim(), year, form.kind, option?.providerId)) {
      is FixResult.Updated -> onUpdated(result)
      is FixResult.Rejected -> problem = result.message
    }
  }

  Box(Modifier.fillMaxSize().background(Color(0x99000000))) {
    Column(
      Modifier
        .align(Alignment.CenterEnd)
        .padding(top = Layout.safeY, bottom = Layout.safeY, end = 53.dp)
        .width(307.dp)
        .clip(MyraShapes.panel)
        .background(MyraColors.menu)
        .border(1.dp, MyraColors.line, MyraShapes.panel)
        .padding(horizontal = 25.dp, vertical = 18.dp)
        .testTag("fix")
        .focusProperties { exit = { FocusRequester.Cancel } }
        .focusGroup()
        .verticalScroll(rememberScrollState())
        .padding(vertical = 6.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Text("Fix match", style = MyraType.headline)
      Text("Watchlist, ratings and notes move with the title.", style = MyraType.detail, color = MyraColors.text3)
      Spacer(Modifier.height(4.dp))
      Field("Name", form.name, "fix:name", Modifier.focusRequester(first)) { edit(form.copy(name = it.take(300))) }
      Field("Year", form.year, "fix:year", placeholder = "Optional", number = true) { text ->
        edit(form.copy(year = text.filter { it in '0'..'9' }.take(4)))
      }
      Option("Type", if (form.kind == TitleKind.Movie) "Movie" else "Series", "fix:type") {
        edit(form.copy(kind = if (form.kind == TitleKind.Movie) TitleKind.Series else TitleKind.Movie))
      }
      problem?.let { Text(it, Modifier.testTag("fix:problem"), style = MyraType.detail, color = MyraColors.warning) }
      when (canSearch) {
        true -> Option(if (busy) "Working…" else "Find on TMDB", null, "fix:find") {
          run {
            val query = form
            val options = fixer.searchMatches(query.name.trim(), query.year.ifEmpty { null }, query.kind).take(6)
            // A late answer to a form that has changed since is dropped.
            if (form == query) found = FoundMatches(query, options)
          }
        }
        false -> Text("Add a TMDB token in Settings to search", style = MyraType.detail, color = MyraColors.text3)
        null -> Unit
      }
      found?.optionsFor(form)?.let { found ->
        if (found.isEmpty()) Text("No titles found.", style = MyraType.detail, color = MyraColors.text3)
        found.forEachIndexed { index, option -> Candidate(option, "fix:option:$index") { save(option) } }
      }
      Option("Save without TMDB", null, "fix:save") { save(null) }
    }
  }
}

@Composable
private fun Row(tag: String, description: String, height: Int, modifier: Modifier, onClick: () -> Unit, content: @Composable RowScope.() -> Unit) {
  FocusSurface(
    onClick = onClick,
    description = description,
    shape = MyraShapes.option,
    focusedContainerColor = MyraColors.focusFill,
    focusedContentColor = MyraColors.ink,
    modifier = modifier.fillMaxWidth().height(height.dp).testTag(tag),
  ) {
    androidx.compose.foundation.layout.Row(
      Modifier.align(Alignment.CenterStart).padding(horizontal = 12.dp),
      verticalAlignment = Alignment.CenterVertically, content = content,
    )
  }
}

@Composable
private fun Option(label: String, value: String?, tag: String, onClick: () -> Unit) =
  Row(tag, listOfNotNull(label, value).joinToString(", "), 40, Modifier, onClick) {
    Text(label, Modifier.weight(1f), style = MyraType.menu, maxLines = 1)
    value?.let { Text(it, style = MyraType.menu) }
  }

@Composable
private fun Candidate(option: MatchOption, tag: String, onClick: () -> Unit) {
  val line = listOfNotNull(option.year, if (option.kind == TitleKind.Movie) "Movie" else "Series").joinToString(" · ")
  Row(tag, "${option.title}, $line", 60, Modifier, onClick) {
    Box(Modifier.size(32.dp, 48.dp).clip(MyraShapes.badge).background(MyraColors.surfaceRaised)) {
      option.posterUrl?.let { AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    }
    Column(Modifier.padding(start = 12.dp)) {
      Text(option.title, style = MyraType.menu, maxLines = 1, overflow = TextOverflow.Ellipsis)
      Text(line, style = MyraType.caption)
    }
  }
}

/** OK opens the TV keyboard; its Done key, or Back, returns to the row. */
@Composable
internal fun Field(
  label: String,
  value: String,
  tag: String,
  modifier: Modifier = Modifier,
  placeholder: String = "",
  number: Boolean = false,
  onChange: (String) -> Unit,
) {
  var editing by remember { mutableStateOf(false) }
  var returning by remember { mutableStateOf(false) }
  val input = remember { FocusRequester() }
  val row = remember { FocusRequester() }
  val keyboard = LocalSoftwareKeyboardController.current
  fun done() {
    keyboard?.hide()
    editing = false
    returning = true
  }
  BackHandler(editing, ::done)
  if (editing) {
    Box(
      Modifier.fillMaxWidth().height(44.dp).border(1.dp, MyraColors.currentIcon, MyraShapes.option).padding(horizontal = 12.dp),
      contentAlignment = Alignment.CenterStart,
    ) {
      BasicTextField(
        value, onChange, Modifier.fillMaxWidth().focusRequester(input).testTag("$tag:input"),
        singleLine = true, textStyle = MyraType.menu.copy(color = MyraColors.text), cursorBrush = SolidColor(Color.White),
        keyboardOptions = KeyboardOptions(
          keyboardType = if (number) KeyboardType.Number else KeyboardType.Text, imeAction = ImeAction.Done,
        ),
        keyboardActions = KeyboardActions(onDone = { done() }),
      )
    }
    LaunchedEffect(Unit) {
      input.requestFocus()
      keyboard?.show()
    }
  } else {
    Row(tag, "$label, ${value.ifEmpty { placeholder }}", 44, modifier.focusRequester(row), { editing = true }) {
      Text(label, Modifier.width(52.dp), style = MyraType.caption)
      Text(value.ifEmpty { placeholder }, style = MyraType.menu, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    if (returning) LaunchedEffect(Unit) {
      withFrameNanos { }
      runCatching { row.requestFocus() }
      returning = false
    }
  }
}
