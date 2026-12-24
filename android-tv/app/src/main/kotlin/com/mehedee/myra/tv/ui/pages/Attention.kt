package com.mehedee.myra.tv.ui.pages

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.paging.LoadState
import androidx.paging.compose.itemKey
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.Text
import com.mehedee.myra.tv.core.home.AttentionKind
import com.mehedee.myra.tv.ui.components.ErrorState
import com.mehedee.myra.tv.ui.components.FocusSurface
import com.mehedee.myra.tv.ui.components.PageSkeleton
import com.mehedee.myra.tv.ui.components.ReturnLabel
import com.mehedee.myra.tv.ui.model.AttentionLibrary
import com.mehedee.myra.tv.ui.model.AttentionRow
import com.mehedee.myra.tv.ui.model.AttentionSummary
import com.mehedee.myra.tv.ui.model.LibraryPages
import com.mehedee.myra.tv.ui.model.MatchFixer
import com.mehedee.myra.tv.ui.shell.FocusMemory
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

private const val NAME = "Needs Attention"
private fun tag(kind: AttentionKind) = "group:${kind.name}"

/** Titles that need a decision: the four kinds on the left, the titles of the focused kind beside them. */
@Composable
fun AttentionScreen() {
  val library = (LocalShell.current.source as? LibraryPages)?.attention ?: return
  val (load, retry) = rememberLoad("attention") { library.summary() }
  when (load) {
    Load.Loading -> PageSkeleton(Layout.safeX)
    is Load.Failed -> {
      val memory = rememberFocusMemory("retry")
      ErrorState(load.message, retry, buttonModifier = Modifier.remembersFocus(memory, "retry"))
      PageFocus(memory)
    }
    is Load.Ready -> Groups(load.value, library)
  }
}

@Composable
private fun Groups(summary: AttentionSummary, library: AttentionLibrary) {
  // The page opens on the first kind that has titles.
  var kind by rememberSaveable { mutableStateOf(AttentionKind.entries.firstOrNull { summary.counts[it] != 0 } ?: AttentionKind.UNMATCHED) }
  val memory = rememberFocusMemory(tag(kind))
  val groups = remember { AttentionKind.entries.associateWith { FocusRequester() } }
  Column(Modifier.fillMaxSize().padding(top = 30.dp)) {
    ReturnLabel("Settings", Modifier.padding(start = 52.dp))
    Text(NAME, Modifier.padding(start = 56.dp, top = 12.dp, bottom = 14.dp), style = MyraType.headline)
    Row(Modifier.fillMaxSize()) {
      Column(Modifier.padding(start = 56.dp, top = 6.dp).width(214.dp), Arrangement.spacedBy(8.dp)) {
        AttentionKind.entries.forEach { entry ->
          FocusSurface(
            {}, "${entry.title}, ${summary.counts[entry]}", MyraShapes.card,
            Modifier.fillMaxWidth().height(46.dp).focusRequester(groups.getValue(entry)).onFocusChanged { if (it.isFocused) kind = entry }
              .remembersFocus(memory, tag(entry)).testTag("attention:${entry.name}"),
            containerColor = if (entry == kind) MyraColors.surfaceRaised else MyraColors.bg,
            focusedContainerColor = MyraColors.focusFill, focusedContentColor = MyraColors.ink,
          ) {
            Row(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
              Text(entry.title, Modifier.weight(1f), style = MyraType.episode, maxLines = 1)
              Text("${summary.counts[entry] ?: 0}", style = MyraType.label)
            }
          }
        }
      }
      Rows(kind, summary, library, memory, groups.getValue(kind))
    }
  }
  PageFocus(memory)
}

@Composable
private fun Rows(kind: AttentionKind, summary: AttentionSummary, library: AttentionLibrary, memory: FocusMemory, group: FocusRequester) {
  val shell = LocalShell.current
  val rows = rememberPages("attention:$kind") { library.rows(kind, it) }
  val help = when {
    kind != AttentionKind.UNMATCHED || summary.waiting == 0 -> null
    !summary.hasToken -> "Save a TMDB token in Settings, Metadata, so that Myra can match your titles."
    else -> "TMDB is still looking up ${"%,d".format(summary.waiting)} ${if (summary.waiting == 1) "title" else "titles"}. Those without a match appear here."
  }
  Column(Modifier.fillMaxSize().padding(start = 18.dp)) {
    if (help != null) Text(help, Modifier.padding(start = 6.dp, top = 8.dp, bottom = 8.dp, end = 56.dp).testTag("attention:waiting"), style = MyraType.label, color = MyraColors.text2)
    when {
      rows.loadState.refresh is LoadState.Error -> ErrorState("Could not load this list.", rows::retry)
      rows.itemCount == 0 && rows.loadState.refresh is LoadState.NotLoading ->
        if (help == null) Box(Modifier.fillMaxSize().padding(bottom = 90.dp), Alignment.Center) {
          Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("All clear", style = MyraType.title)
            Text("Nothing to fix here.", Modifier.padding(top = 4.dp), style = MyraType.label, color = MyraColors.text2)
          }
        }
      else -> Pivot(8.dp) {
        LazyColumn(
          Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 6.dp, end = 56.dp, top = 6.dp, bottom = 40.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          items(rows.itemCount, key = rows.itemKey { it.card.id }) { index ->
            rows[index]?.let { row ->
              Item(row, Modifier.focusProperties { left = group }.remembersFocus(memory, row.card.id).testTag("attention:${row.card.id}")) {
                // Duplicates are settled on the title page, under Versions; the others by the match.
                if (kind != AttentionKind.DUPLICATE && shell.source is MatchFixer) shell.fix = row.card else shell.open(row.card, NAME)
              }
            }
          }
        }
      }
    }
  }
  KeepListFocus(rows, memory, tag(kind), AttentionKind.entries.mapTo(HashSet(), ::tag)) { it.card.id }
}

@Composable
private fun Item(row: AttentionRow, modifier: Modifier, onClick: () -> Unit) {
  val item = row.item
  FocusSurface(
    onClick, "${item.name}, ${item.note}", MyraShapes.card, modifier.fillMaxWidth().height(82.dp),
    containerColor = MyraColors.surface, focusedContainerColor = MyraColors.focusFill, focusedContentColor = MyraColors.ink,
  ) {
    Column(Modifier.fillMaxSize().padding(horizontal = 18.dp), Arrangement.Center) {
      Text(item.name, style = MyraType.episode, maxLines = 1, overflow = TextOverflow.Ellipsis)
      Text(item.note, Modifier.padding(top = 2.dp), style = MyraType.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
      Text(
        item.files.first() + if (item.files.size > 1) "  and ${item.files.size - 1} more" else "",
        Modifier.padding(top = 2.dp), style = MyraType.caption, color = LocalContentColor.current.copy(alpha = .75f),
        maxLines = 1, overflow = TextOverflow.Ellipsis,
      )
    }
  }
}
