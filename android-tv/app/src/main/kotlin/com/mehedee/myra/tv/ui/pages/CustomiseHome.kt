package com.mehedee.myra.tv.ui.pages

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import com.mehedee.myra.tv.ui.components.FocusSurface
import com.mehedee.myra.tv.ui.components.MyraIcons
import com.mehedee.myra.tv.ui.components.ReturnLabel
import com.mehedee.myra.tv.ui.franchise.showHiddenFranchises
import com.mehedee.myra.tv.ui.model.HomeChoice
import com.mehedee.myra.tv.ui.model.HomeChoices
import com.mehedee.myra.tv.ui.model.HomeCustomiser
import com.mehedee.myra.tv.ui.shell.*
import com.mehedee.myra.tv.ui.theme.Layout
import com.mehedee.myra.tv.ui.theme.MyraColors
import com.mehedee.myra.tv.ui.theme.MyraShapes
import com.mehedee.myra.tv.ui.theme.MyraType
import kotlinx.coroutines.launch

private const val RESET = "reset"

/** Every Home row. OK opens what can be done with the row. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun CustomiseHomeScreen() {
  val shell = LocalShell.current
  val source = shell.source as? HomeCustomiser ?: return
  val (load, _) = rememberLoad("homeChoices") { source.homeChoices() }
  val choices = (load as? Load.Ready<HomeChoices>)?.value ?: return
  val hidden = (rememberLoad("hiddenFranchises") { shell.source.hiddenFranchises() }.first as? Load.Ready)?.value.orEmpty()
  val memory = rememberFocusMemory("section:tonight")
  val scope = rememberCoroutineScope()
  fun close() = shell.close(false, scope)
  fun run(action: suspend () -> Unit) {
    close()
    scope.launch { action() }
  }
  fun actions(choice: HomeChoice) {
    val items = listOfNotNull(
      MenuItem(if (choice.shown) "Hide" else "Show") { run { source.setHomeShown(choice, !choice.shown) } },
      MenuItem("Move up") { run { source.moveHomeChoice(choice, -1) } }.takeIf { choice.canMoveUp },
      MenuItem("Move down") { run { source.moveHomeChoice(choice, 1) } }.takeIf { choice.canMoveDown },
      MenuItem(if (choice.pinned) "Unpin" else "Pin to top") { run { source.setHomePinned(choice.id, !choice.pinned) } }
        .takeIf { choice.category && choice.pinnable },
    )
    shell.showMenu(MenuSpec(choice.title, state(choice), items))
  }

  Column(Modifier.fillMaxSize().padding(start = Layout.contentStart, top = 32.dp, end = 100.dp)) {
    ReturnLabel("Settings")
    Spacer(Modifier.height(10.dp))
    Text("Customise Home", style = MyraType.headline)
    Spacer(Modifier.height(16.dp))
    LazyColumn(
      contentPadding = PaddingValues(top = 6.dp, bottom = Layout.safeY, start = 6.dp, end = 6.dp),
      verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
      fun row(key: String, label: String, detail: String, select: () -> Unit): @Composable () -> Unit = {
        FocusSurface(
          select, "$label, $detail", MyraShapes.card,
          Modifier.fillMaxWidth().height(48.dp).remembersFocus(memory, key).testTag("home:$key")
            .focusProperties { left = androidx.compose.ui.focus.FocusRequester.Cancel },
          containerColor = MyraColors.surface, focusedContainerColor = MyraColors.focusFill,
          focusedContentColor = MyraColors.ink,
        ) {
          Row(Modifier.fillMaxSize().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), style = MyraType.episode)
            Text(detail, style = MyraType.label)
          }
        }
      }
      item { Text("TONIGHT", style = MyraType.section, color = MyraColors.section) }
      items(choices.sections, key = { "section:${it.id}" }) {
        row("section:${it.id}", it.title, state(it)) { actions(it) }()
      }
      item { Text("ROWS", Modifier.padding(top = 8.dp), style = MyraType.section, color = MyraColors.section) }
      if (choices.categories.isEmpty()) {
        item { Text("Rows appear here once your library has titles.", style = MyraType.label, color = MyraColors.text2) }
      }
      items(choices.categories, key = { "category:${it.id}" }) {
        row("category:${it.id}", it.title, state(it)) { actions(it) }()
      }
      if (hidden.isNotEmpty()) {
        item { row("hidden", "Hidden franchises", "${hidden.size} hidden") { shell.showHiddenFranchises(hidden, scope) }() }
      }
      item { row(RESET, "Reset to default", "Show all, default order, no pins") { scope.launch { source.resetHome() } }() }
    }
  }
  PageFocus(memory)
}

private fun state(choice: HomeChoice) =
  listOfNotNull(
    choice.count?.let { if (it == 1) "1 title" else "%,d titles".format(it) }, "Pinned".takeIf { choice.pinned }, if (choice.shown) "Shown" else "Hidden",
  ).joinToString(" · ")
