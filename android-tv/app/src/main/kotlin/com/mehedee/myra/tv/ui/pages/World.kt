package com.mehedee.myra.tv.ui.pages

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import com.mehedee.myra.tv.core.home.WorldLanguage
import com.mehedee.myra.tv.ui.components.Chip
import com.mehedee.myra.tv.ui.components.EmptyState
import com.mehedee.myra.tv.ui.components.ErrorState
import com.mehedee.myra.tv.ui.components.MyraIcons
import com.mehedee.myra.tv.ui.components.PageSkeleton
import com.mehedee.myra.tv.ui.model.TitleKind
import com.mehedee.myra.tv.ui.shell.Load
import com.mehedee.myra.tv.ui.shell.LocalShell
import com.mehedee.myra.tv.ui.shell.PageFocus
import com.mehedee.myra.tv.ui.shell.leftOpensRail
import com.mehedee.myra.tv.ui.shell.rememberFocusMemory
import com.mehedee.myra.tv.ui.shell.rememberLoad
import com.mehedee.myra.tv.ui.shell.remembersFocus

/**
 * Hindi, South Indian, Bangla and Korean titles, which Home leaves out. Each tab is the Movies
 * page for one language, with its films and series together.
 */
@Composable
fun WorldScreen() {
  val shell = LocalShell.current
  val (load, retry) = rememberLoad("worlds") { shell.source.worlds() }
  when (load) {
    Load.Loading -> PageSkeleton()
    is Load.Failed -> {
      val memory = rememberFocusMemory("retry")
      ErrorState(load.message, retry, buttonModifier = Modifier.remembersFocus(memory, "retry"))
      PageFocus(memory)
    }
    is Load.Ready -> if (load.value.isEmpty()) {
      val memory = rememberFocusMemory("action")
      EmptyState(
        MyraIcons.globe,
        "No world-language titles",
        "No Hindi, South Indian, Bangla or Korean titles are on your servers.",
        "Go to Home",
        { shell.openHome() },
        buttonModifier = Modifier.remembersFocus(memory, "action").testTag("world:empty"),
      )
      PageFocus(memory)
    } else {
      WorldTabs(load.value)
    }
  }
}

@Composable
private fun WorldTabs(languages: List<WorldLanguage>) {
  var saved by rememberSaveable { mutableStateOf(languages.first().name) }
  // A language whose last title went away falls back to the first tab.
  val selected = languages.firstOrNull { it.name == saved } ?: languages.first()
  BrowseContent(
    kind = TitleKind.Movie,
    world = selected,
    title = "World",
    initialFocus = "tab:${selected.name}",
    tabs = { memory ->
      languages.forEachIndexed { index, language ->
        val key = "tab:${language.name}"
        // Focus selects, so Left and Right page through the languages.
        Chip(
          language.label, language == selected, { saved = language.name },
          Modifier.leftOpensRail(index == 0).remembersFocus(memory, key)
            .onFocusChanged { if (it.isFocused) saved = language.name }.testTag(key),
        )
      }
    },
  )
}
