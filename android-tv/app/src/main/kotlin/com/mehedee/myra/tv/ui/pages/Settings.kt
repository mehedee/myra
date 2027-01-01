package com.mehedee.myra.tv.ui.pages

import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import com.mehedee.myra.tv.data.check.serverOf
import com.mehedee.myra.tv.data.library.Channel
import com.mehedee.myra.tv.ui.components.FocusSurface
import com.mehedee.myra.tv.ui.components.MyraIcons
import com.mehedee.myra.tv.ui.components.clockText
import com.mehedee.myra.tv.ui.components.hours24
import com.mehedee.myra.tv.ui.shell.FocusMemory
import com.mehedee.myra.tv.ui.shell.LocalShell
import com.mehedee.myra.tv.ui.shell.MenuItem
import com.mehedee.myra.tv.ui.shell.MenuSpec
import com.mehedee.myra.tv.ui.shell.PageFocus
import com.mehedee.myra.tv.ui.shell.rememberFocusMemory
import com.mehedee.myra.tv.ui.shell.remembersFocus
import com.mehedee.myra.tv.ui.start.PairingCode
import com.mehedee.myra.tv.ui.start.number
import com.mehedee.myra.tv.ui.theme.Layout
import com.mehedee.myra.tv.ui.theme.MyraColors
import com.mehedee.myra.tv.ui.theme.MyraShapes
import com.mehedee.myra.tv.ui.theme.MyraType
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private class Setting(val key: String, val label: String, val value: String, val up: Boolean? = null, val onClick: () -> Unit)

@Composable
fun SettingsScreen() {
  val shell = LocalShell.current
  val library = shell.library
  val data = library.data
  val scope = rememberCoroutineScope()
  val memory = rememberFocusMemory("set:library")
  val state by data.store.state.collectAsStateWithLifecycle()
  val receiver by library.receiving.state.collectAsStateWithLifecycle()
  val servers by data.servers.collectAsStateWithLifecycle(emptyList())
  var channels by remember { mutableStateOf(emptyList<Channel>()) }
  LaunchedEffect(state.generation) { channels = data.channels() }
  val languages by library.languages.collectAsStateWithLifecycle()
  var autoplay by remember { mutableStateOf<Boolean?>(null) }
  var vlc by remember { mutableStateOf<Boolean?>(null) }
  LaunchedEffect(library) {
    library.loadPlayerSettings()
    autoplay = library.autoplay()
    vlc = library.opensVlc()
  }
  fun choose(title: String, options: List<String>, current: Int, run: suspend (Int) -> Unit) = shell.showMenu(
    MenuSpec(title, items = options.mapIndexed { index, option ->
      MenuItem(option, MyraIcons.check.takeIf { index == current }) {
        scope.launch {
          run(index)
          shell.close(scope)
        }
      }
    }, initialIndex = current),
  )
  fun pairing() = shell.showMenu(
    MenuSpec(
      "Your Mac", "In Myra on the Mac, open Settings, then Library, and choose this TV.",
      items = receiver.macs.map { mac ->
        MenuItem("Forget ${mac.name}", MyraIcons.hide, "It can no longer send to this TV") {
          library.receiving.forget(mac)
          shell.close(scope)
        }
      } + MenuItem("Done", MyraIcons.check) { shell.close(scope) },
      body = {
        val now by library.receiving.state.collectAsStateWithLifecycle()
        LaunchedEffect(Unit) { if (now.address != null) library.receiving.startPairing() }
        val code = now.code
        if (code != null) PairingCode(code, Modifier.fillMaxWidth())
        else Text(if (now.address == null) "This TV is not on your home network." else "Paired with ${now.macs.joinToString(", ") { it.name }}.", style = MyraType.body)
        now.address?.let { Text("This TV is at $it", Modifier.padding(top = 10.dp, bottom = 8.dp), style = MyraType.caption, color = MyraColors.text2) }
      },
      onClosed = library.receiving.stopPairing,
    ),
  )
  val info = state.info
  val rows = listOfNotNull(
    Setting("library", "Library", info?.let { "${number(it.titles)} titles, made on your Mac ${date(it.built)}" }.orEmpty()) {
      shell.showMenu(MenuSpec("Library", "To get a new one, press Send to TV in Myra on your Mac.", items = listOfNotNull(
        MenuItem("Keep this library", MyraIcons.check) { shell.close(scope) },
        MenuItem("Go back to the one before", MyraIcons.back) {
          scope.launch {
            data.stopCheck()
            data.store.goBack()
            shell.close(scope)
          }
        }.takeIf { state.previous },
      )))
    },
    Setting("mac", "Your Mac", receiver.macs.joinToString(", ") { it.name }.ifEmpty { "Not paired" }, onClick = ::pairing),
    Setting("audio", "Preferred audio", languageName(languages?.audio, "Original language")) {
      val now = languages ?: return@Setting
      choose("Preferred audio", AudioLanguageChoices.map { languageName(it, "Original language") }, AudioLanguageChoices.indexOf(now.audio)) {
        library.saveLanguages(now.copy(audio = AudioLanguageChoices[it]))
      }
    },
    Setting("subtitles", "Preferred subtitles", languageName(languages?.subtitles, "Off")) {
      val now = languages ?: return@Setting
      choose("Preferred subtitles", SubtitleLanguageChoices.map { languageName(it, "Off") }, SubtitleLanguageChoices.indexOf(now.subtitles)) {
        library.saveLanguages(now.copy(subtitles = SubtitleLanguageChoices[it]))
      }
    },
    Setting("style", "Subtitle style", "Size, colour and position") { shell.openSubtitleSettings() },
    Setting("autoplay", "Play next episode", when (autoplay) { true -> "On"; false -> "Off"; null -> "" }) {
      choose("Play next episode", listOf("On", "Off"), if (autoplay == false) 1 else 0) { library.setAutoplay(it == 0); autoplay = it == 0 }
    },
    Setting("vlc", "Films this TV cannot play", when (vlc) { true -> "Open in VLC"; false -> "Ask me"; null -> "" }) {
      choose("Films this TV cannot play", listOf("Open in VLC", "Ask me"), if (vlc == false) 1 else 0) { library.setOpensVlc(it == 0); vlc = it == 0 }
    },
  )
  val answers = servers.associateBy { it.server }
  val own = channels.groupBy { serverOf(it.root) }
  val serverRows = own.map { (server, list) ->
    val up = answers[server]?.up
    val count = "${list.size} ${if (list.size == 1) "channel" else "channels"}"
    Setting("server:$server", server, "$count · ${when (up) { true -> "Connected"; false -> "Not answering"; null -> "Not checked yet" }}", up) {
      scope.launch { data.checkServers() }
    }
  }
  LazyColumn(
    // Below the tabs, which stay in place while the list scrolls.
    Modifier.fillMaxSize().padding(top = 68.dp).testTag("settings"),
    contentPadding = PaddingValues(start = Layout.safeX, end = Layout.safeX, top = 10.dp, bottom = 60.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    item { Text("Settings", Modifier.padding(bottom = 6.dp), style = MyraType.headline) }
    items(rows, key = { it.key }) { Row(it, memory) }
    if (serverRows.isNotEmpty()) item {
      Row(Modifier.padding(top = 14.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Servers", style = MyraType.title)
        servers.minOfOrNull { it.checked }?.let { Text("checked ${date(it)}", style = MyraType.body, color = MyraColors.text3) }
      }
    }
    items(serverRows, key = { it.key }) { Row(it, memory) }
  }
  PageFocus(memory)
}

/** "today 8:02 PM" or "27 Dec 8:02 PM". */
@Composable
private fun date(at: Long): String {
  val time = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault())
  val day = if (time.toLocalDate() == LocalDate.now()) "today" else time.format(DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH))
  return "$day ${clockText(time.toLocalTime(), hours24())}"
}

@Composable
private fun Row(row: Setting, memory: FocusMemory) {
  val key = "set:${row.key}"
  FocusSurface(
    row.onClick, "${row.label}, ${row.value}", MyraShapes.card,
    Modifier.fillMaxWidth().height(50.dp).remembersFocus(memory, key).testTag(key),
    containerColor = MyraColors.surface, focusedContainerColor = MyraColors.focusFill, focusedContentColor = MyraColors.ink,
  ) {
    Row(Modifier.fillMaxSize().padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
      row.up?.let { Spacer(Modifier.padding(end = 12.dp).size(8.dp).background(if (it) MyraColors.success else MyraColors.danger, MyraShapes.pill)) }
      Text(row.label, style = MyraType.action, maxLines = 1)
      Spacer(Modifier.weight(1f))
      Text(row.value, style = MyraType.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
  }
}
