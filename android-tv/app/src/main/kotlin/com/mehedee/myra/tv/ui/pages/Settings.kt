package com.mehedee.myra.tv.ui.pages

import android.os.StatFs
import android.text.format.Formatter
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.mehedee.myra.tv.ui.components.*
import com.mehedee.myra.tv.ui.shell.*
import com.mehedee.myra.tv.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SettingsScreen() {
  val shell = LocalShell.current
  val context = LocalContext.current
  val memory = rememberFocusMemory("Sources")
  val scope = rememberCoroutineScope()
  var vlc by rememberSaveable { mutableStateOf(false) }
  var auto by rememberSaveable { mutableStateOf(true) }
  var size by rememberSaveable { mutableIntStateOf(1) }
  val sizes = listOf("Small", "Medium", "Large", "Extra large")
  val (feed, _) = rememberLoad("settingsRows") { shell.source.home() }
  fun option(label: String, value: String, change: () -> Unit) = MenuItem(label, detail = value) {
    change()
    shell.close(false, scope)
  }
  val engine = if (vlc) "VLC" else "Myra"
  val rows = listOf(
    MenuItem("Sources", MyraIcons.series, "Add a source from your phone", onSelect = shell.showSetup),
    MenuItem("Metadata", MyraIcons.info, "TMDB token · Not configured", onSelect = shell.showSetup),
    MenuItem("Import from Mac", MyraIcons.external, "Transfer a Myra export over Wi-Fi", onSelect = shell.showSetup),
    MenuItem("Player", MyraIcons.play, "$engine   ·   ${sizes[size]} subtitles") {
      shell.showMenu(MenuSpec("Player", "Preview settings", listOf(
        option("Default player", engine) { vlc = !vlc },
        option("Auto-switch to VLC", if (auto) "On" else "Off") { auto = !auto },
        option("Subtitle size", sizes[size]) { size = (size + 1) % sizes.size },
      )))
    },
    MenuItem("Home", MyraIcons.home, "Customise rows") {
      val entries = (feed as? Load.Ready)?.value?.rows.orEmpty()
      if (entries.isEmpty()) {
        shell.showMenu(MenuSpec("Customise Home", "No rows available yet.",
          listOf(MenuItem("Close") { shell.close(false, scope) })))
      } else shell.showMenu(MenuSpec("Customise Home", items = entries.map { row ->
        val hidden = row.id in shell.hiddenRows
        option(row.title, if (hidden) "Hidden" else "Visible") {
          shell.hiddenRows = if (hidden) shell.hiddenRows - row.id else shell.hiddenRows + row.id
        }
      }))
    },
    MenuItem("About", MyraIcons.info, "Myra for Google TV") {
      scope.launch {
        val summary = withContext(Dispatchers.IO) {
          val version = context.packageManager.getPackageInfo(context.packageName, 0).versionName
          val bytes = StatFs(context.filesDir.path).availableBytes
          "Version $version · ${Formatter.formatFileSize(context, bytes)} free"
        }
        shell.showMenu(MenuSpec("About Myra", summary,
          listOf(MenuItem("Close") { shell.close(false, scope) })))
      }
    },
  )
  Column(Modifier.fillMaxSize().padding(start = Layout.contentStart, top = 32.dp, end = 100.dp)) {
    Text("Settings", style = MyraType.headline)
    Spacer(Modifier.height(27.dp))
    rows.forEach { row ->
      FocusSurface(row.onSelect, "${row.label}, ${row.detail}", MyraShapes.card,
        Modifier.fillMaxWidth().height(58.dp).remembersFocus(memory, row.label)
          .testTag("settings:${row.label}").focusProperties { left = shell.rail },
        containerColor = MyraColors.surface, focusedContainerColor = MyraColors.focusFill, focusedContentColor = MyraColors.ink,
      ) {
        Row(Modifier.fillMaxSize().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
          Icon(row.icon!!, null, Modifier.size(18.dp))
          Text(row.label, Modifier.padding(start = 15.dp).weight(1f), style = MyraType.episode)
          Text(row.detail.orEmpty(), style = MyraType.label)
          Icon(MyraIcons.next, null, Modifier.padding(start = 18.dp).size(14.dp))
        }
      }
      Spacer(Modifier.height(11.dp))
    }
  }
  PageFocus(memory)
}
