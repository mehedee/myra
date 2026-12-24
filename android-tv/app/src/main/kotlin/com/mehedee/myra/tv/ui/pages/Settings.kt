package com.mehedee.myra.tv.ui.pages

import com.mehedee.myra.tv.ui.model.RefreshSchedule
import androidx.compose.runtime.mutableFloatStateOf
import android.content.Intent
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.unit.dp
import com.mehedee.myra.tv.core.home.SourceLibraries
import com.mehedee.myra.tv.playback.VlcAccess
import com.mehedee.myra.tv.ui.model.HomeCustomiser
import com.mehedee.myra.tv.ui.model.HomeHiding
import com.mehedee.myra.tv.ui.model.LibraryPages
import com.mehedee.myra.tv.ui.model.LibrarySettings
import com.mehedee.myra.tv.player.subtitles.SubtitleSizeStep
import com.mehedee.myra.tv.player.subtitles.SubtitleStyle
import com.mehedee.myra.tv.player.subtitles.SubtitleStyleOptions
import com.mehedee.myra.tv.player.tracks.PreferredLanguages
import com.mehedee.myra.tv.ui.model.PlayerChoices
import com.mehedee.myra.tv.ui.model.SourceStatus
import com.mehedee.myra.tv.ui.model.WeekendChoice
import com.mehedee.myra.tv.ui.model.favouriteGenreChoices
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.mehedee.myra.tv.ui.components.*
import com.mehedee.myra.tv.ui.shell.*
import com.mehedee.myra.tv.ui.theme.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val playbackSpeeds = listOf(.5f, .75f, 1f, 1.25f, 1.5f, 2f)

private fun speedName(value: Float) = "${value.toString().removeSuffix(".0")}×"

@Composable
fun SettingsScreen() {
  val shell = LocalShell.current
  val context = LocalContext.current
  val memory = rememberFocusMemory("Sources")
  val scope = rememberCoroutineScope()
  val library = shell.source as? LibrarySettings
  val demo = LocalDemoMode.current
  var vlc by rememberSaveable { mutableStateOf(false) }
  var auto by rememberSaveable { mutableStateOf(true) }
  var size by rememberSaveable { mutableIntStateOf(SubtitleSizeStep.MEDIUM.ordinal) }
  var autoplay by rememberSaveable { mutableStateOf(true) }
  var autoSkip by rememberSaveable { mutableStateOf(false) }
  var speed by rememberSaveable { mutableFloatStateOf(1f) }
  var schedule by rememberSaveable { mutableStateOf(RefreshSchedule.DAILY) }
  var weekend by rememberSaveable { mutableStateOf(WeekendChoice.AUTOMATIC) }
  var hiding by remember { mutableStateOf(HomeHiding()) }
  var favourites by remember { mutableStateOf<Set<String>>(emptySet()) }
  var token by remember { mutableStateOf<Boolean?>(null) }
  var sources by remember { mutableStateOf<List<SourceStatus>>(emptyList()) }
  LaunchedEffect(library) {
    if (library == null) return@LaunchedEffect
    library.playerChoices().let {
      vlc = it.vlc
      auto = it.autoSwitch
      size = it.subtitleSize
      autoplay = it.autoplayNext
      autoSkip = it.autoSkip
      speed = it.speed
    }
    schedule = library.refreshSchedule()
    weekend = library.weekendChoice()
    hiding = library.homeHiding()
    favourites = library.favouriteGenres()
    token = library.hasToken()
    library.sources().catch { }.collect { sources = it }
  }
  val sizes = SubtitleSizeStep.entries.map { it.label }
  fun close() = shell.close(false, scope)
  fun option(label: String, value: String, change: () -> Unit) = MenuItem(label, detail = value) {
    change()
    close()
  }
  fun player(change: () -> Unit) {
    change()
    if (library != null) scope.launch { library.savePlayerChoices(PlayerChoices(vlc, auto, size, autoplay, autoSkip, speed)) }
  }
  fun message(title: String, text: String) =
    shell.showMenu(MenuSpec(title, text, listOf(MenuItem("Close") { close() })))
  /** Runs a write from a panel and shows why it failed. */
  fun run(title: String, action: suspend () -> Unit) {
    close()
    scope.launch {
      try {
        action()
      } catch (error: CancellationException) {
        throw error
      } catch (error: Exception) {
        message(title, error.message ?: "That did not work.")
      }
    }
  }
  fun libraryPanel(library: LibrarySettings, source: SourceStatus, parent: MenuSpec) {
    // The known rows, those other sources use, and a row of its own.
    val names = (SourceLibraries.known + SourceLibraries.THREE_D + sources.map { it.library } + source.name).distinct()
    shell.showMenu(MenuSpec("Library", source.name, parent = parent, items = names.map { name ->
      MenuItem(name, if (name == source.library) MyraIcons.check else null) {
        run("Sources") { library.setSourceLibrary(source.id, name) }
      }
    } + MenuItem("Automatic") { run("Sources") { library.setSourceLibrary(source.id, null) } }))
  }
  fun sourcesPanel(library: LibrarySettings) {
    lateinit var panel: MenuSpec
    val items = sources.map { source ->
      MenuItem(source.name, detail = source.health) {
        lateinit var detail: MenuSpec
        detail = MenuSpec(source.name, source.url, parent = panel, items = listOf(
          MenuItem("Refresh", MyraIcons.shuffle) {
            close()
            library.refreshSource(source.id)
          },
          MenuItem("Library", MyraIcons.home, detail = source.library) { libraryPanel(library, source, detail) },
          MenuItem("Remove", MyraIcons.delete) {
            shell.showMenu(MenuSpec("Remove ${source.name}?", "Watchlist, history and ratings stay.", parent = detail, items = listOf(
              MenuItem("Keep") { close() },
              MenuItem("Remove") { run("Sources") { library.removeSource(source.id) } },
            )))
          },
        ))
        shell.showMenu(detail)
      }
    } + MenuItem("Add from phone", MyraIcons.plus) {
      shell.menu = null
      shell.showSetup()
    } + listOfNotNull(MenuItem("Refresh all", MyraIcons.shuffle) { run("Sources") { library.refreshAll() } }.takeIf { sources.isNotEmpty() }) +
      MenuItem("Automatic refresh", MyraIcons.clock, schedule.label) {
        shell.showMenu(MenuSpec("Automatic refresh", "Looks for new files while Myra is open, never during a film", parent = panel,
          initialIndex = schedule.ordinal, items = RefreshSchedule.entries.map { choice ->
            MenuItem(choice.label, MyraIcons.check.takeIf { choice == schedule }) {
              schedule = choice
              run("Sources") { library.saveRefreshSchedule(choice) }
            }
          }))
      }
    panel = MenuSpec("Sources", items = items)
    shell.showMenu(panel)
  }
  fun weekendPanel(library: LibrarySettings) {
    shell.showMenu(MenuSpec("Weekend days", "Used for tonight's suggestions", WeekendChoice.entries.map { choice ->
      option(choice.label, if (choice == weekend) "Selected" else "") {
        weekend = choice
        scope.launch { library.saveWeekendChoice(choice) }
      }
    }))
  }
  /** Stays open, so that several genres can be picked. */
  fun favouritesPanel(library: LibrarySettings, at: Int = 0) {
    shell.showMenu(MenuSpec("Favourite genres", "These come first in every suggestion", initialIndex = at,
      items = favouriteGenreChoices.mapIndexed { index, genre ->
        MenuItem(genre, MyraIcons.check.takeIf { genre in favourites }) {
          val next = if (genre in favourites) favourites - genre else favourites + genre
          favourites = next
          scope.launch { library.saveFavouriteGenres(next) }
          favouritesPanel(library, index)
        }
      }))
  }
  fun homePanel() {
    fun toggle(label: String, on: Boolean, next: HomeHiding) = option(label, if (on) "On" else "Off") {
      hiding = next
      scope.launch { library?.saveHomeHiding(next) }
    }
    shell.showMenu(MenuSpec("Home", items = listOfNotNull(
      MenuItem("Customise Home", detail = "Rows") {
        shell.menu = null
        if (shell.source is HomeCustomiser) shell.showCustomiseHome()
        else message("Customise Home", "Sample titles keep the standard Home.")
      },
      library?.let { toggle("Hide from Home: below 720p", hiding.below720p, hiding.copy(below720p = !hiding.below720p)) },
      library?.let { toggle("Hide from Home: before year 2000", hiding.before2000, hiding.copy(before2000 = !hiding.before2000)) },
      library?.let { MenuItem("Weekend days", detail = weekend.label) { weekendPanel(it) } },
    )))
  }
  val refused = library?.tokenRefused?.collectAsState()?.value == true
  val engine = if (vlc) "VLC" else "Myra"
  val savedStyle = library?.subtitleStyle?.collectAsState()?.value ?: SubtitleStyle.DEFAULT
  val savedLanguages = library?.languagePreferences?.collectAsState()?.value ?: PreferredLanguages()
  val style = SubtitleStyleOptions.summary(savedStyle)
  val languageLine = languageName(savedLanguages.subtitles, "Off")
  val problems = sources.count { !it.healthy }
  val rows: List<MenuItem> = listOfNotNull(
    if (library == null) MenuItem("Sources", MyraIcons.series, "Add a source from your phone", onSelect = shell.showSetup)
    else MenuItem("Sources", MyraIcons.series, when {
      sources.isEmpty() -> "Add a source from your phone"
      problems > 0 -> "$problems of ${sources.size} need attention"
      else -> "${sources.size} ${if (sources.size == 1) "source" else "sources"}"
    }) { if (sources.isEmpty()) shell.showSetup() else sourcesPanel(library) },
    MenuItem("Metadata", MyraIcons.info, if (token == true && refused) "TMDB refused the token · Save a new one" else if (token == true) "TMDB token · Saved" else "TMDB token · Not configured") {
      if (library == null || token != true) shell.showSetup()
      else shell.showMenu(MenuSpec("Metadata", if (refused) "TMDB refused the saved token, so titles have no artwork, genres or ratings." else "A TMDB token is saved.", listOf(
        MenuItem("Set up from phone", MyraIcons.external) {
          shell.menu = null
          shell.showSetup()
        },
        MenuItem("Clear token", MyraIcons.delete) {
          run("Metadata") {
            library.clearToken()
            token = false
          }
        },
      )))
    },
    MenuItem("Needs Attention", MyraIcons.check, "Unmatched, wrong and duplicate titles", onSelect = shell.showAttention).takeIf { shell.source is LibraryPages },
    MenuItem("Import from Mac", MyraIcons.external, "Transfer a Myra export over Wi-Fi", onSelect = shell.showSetup),
    MenuItem("Back up to phone", MyraIcons.external, "Download your library data from the setup page", onSelect = shell.showSetup),
    library?.let {
      MenuItem("Export", MyraIcons.versions, "Save your library data on this TV") {
        scope.launch {
          val text = try {
            "Saved to ${it.export()}"
          } catch (error: CancellationException) {
            throw error
          } catch (error: Exception) {
            error.message ?: "The export could not be saved."
          }
          message("Export", text)
        }
      }
    },
    MenuItem("Insights", MyraIcons.clock, "Your hours, streak and favourites", onSelect = shell.showInsights).takeIf { shell.source is LibraryPages },
    MenuItem("Player", MyraIcons.play, "$engine   ·   ${sizes[size]} subtitles") {
      shell.showMenu(MenuSpec("Player", if (library == null) "Preview settings" else null, listOf(
        option("Default player", engine) { player { vlc = !vlc } },
        option("Auto-switch to VLC", if (auto) "On" else "Off") { player { auto = !auto } },
        option("Autoplay next episode", if (autoplay) "On" else "Off · waits for OK") { player { autoplay = !autoplay } },
        option("Skip intros and credits", if (autoSkip) "By itself, where they are marked" else "With a button") { player { autoSkip = !autoSkip } },
        MenuItem("Default speed", detail = speedName(speed)) {
          shell.showMenu(MenuSpec("Default speed", "A title starts at this speed", initialIndex = playbackSpeeds.indexOf(speed).coerceAtLeast(0),
            items = playbackSpeeds.map { value ->
              MenuItem(speedName(value), MyraIcons.check.takeIf { value == speed }) {
                player { speed = value }
                close()
              }
            }))
        },
        option("Subtitle size", sizes[size]) { player { size = (size + 1) % sizes.size } },
        MenuItem("Track progress in VLC", detail = if (VlcAccess.isGranted(context)) "On" else "Needs notification access") {
          vlcAccessPanel(context, shell, ::close)
        },
      )))
    },
    MenuItem("Subtitles", MyraIcons.info, "$style   ·   $languageLine", onSelect = shell.showSubtitleSettings),
    library?.let {
      MenuItem("Favourite genres", MyraIcons.bookmark, favourites.joinToString().ifEmpty { "None · Myra learns from what you watch" }) {
        favouritesPanel(it)
      }
    },
    MenuItem("Home", MyraIcons.home, "Customise Home", onSelect = ::homePanel),
    MenuItem("About", MyraIcons.info, "Myra for Google TV") {
      scope.launch {
        val used = library?.storageUsedBytes()
        val summary = withContext(Dispatchers.IO) {
          val version = context.packageManager.getPackageInfo(context.packageName, 0).versionName
          val free = StatFs(context.filesDir.path).availableBytes
          listOfNotNull(
            "Version $version",
            used?.let { "${Formatter.formatFileSize(context, it)} used" },
            "${Formatter.formatFileSize(context, free)} free",
          ).joinToString(" · ")
        }
        shell.showMenu(MenuSpec("About Myra", summary, listOfNotNull(
          shell.checkForUpdates?.let { check ->
            MenuItem("Check for updates", MyraIcons.external) {
              shell.menu = null
              check()
            }
          },
          MenuItem("Close") { close() },
        )))
      }
    },
    (shell.source as? LibraryPages)?.let { pages ->
      MenuItem("Clear Continue Watching", MyraIcons.delete, "Forgets where you stopped") {
        shell.showMenu(MenuSpec("Clear Continue Watching?", "Your files, watched marks, watchlist and collections stay.", listOf(
          MenuItem("Keep") { close() },
          MenuItem("Clear") { run("Clear Continue Watching") { pages.clearContinueWatching() } },
        )))
      }
    },
    demo?.let {
      MenuItem("Demo mode", MyraIcons.movie, if (it.enabled) "On · Sample titles" else "Off", onSelect = it.toggle)
    },
  )
  // The header of a group stays in view above its first row.
  Pivot(96.dp) {
  Column(Modifier.fillMaxSize().padding(start = Layout.contentStart, top = 32.dp, end = 100.dp).verticalScroll(rememberScrollState())) {
    Text("Settings", style = MyraType.headline)
    Spacer(Modifier.height(27.dp))
    settingGroups.forEachIndexed { at, (name, labels) ->
      val group = labels.mapNotNull { label -> rows.firstOrNull { it.label == label } }
      if (group.isEmpty()) return@forEachIndexed
      Text(name, Modifier.padding(top = if (at == 0) 0.dp else 14.dp, bottom = 9.dp).semantics { heading() }, style = MyraType.label, color = MyraColors.text2)
      group.forEach { row ->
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
  }
  }
  PageFocus(memory)
}

/** The rows by group, in the order of the page. */
private val settingGroups = listOf(
  "Library" to listOf("Sources", "Metadata", "Needs Attention"),
  "Playback" to listOf("Player", "Subtitles"),
  "Home" to listOf("Favourite genres", "Home"),
  "Data" to listOf("Import from Mac", "Back up to phone", "Export", "Insights", "Clear Continue Watching"),
  "About" to listOf("About", "Demo mode"),
)

/**
 * VLC sends no result, so Myra reads its media session, which Android lets only an app with notification
 * access do. Some TVs have no screen for that: the panel then shows the adb command that grants it.
 */
private fun vlcAccessPanel(context: android.content.Context, shell: Shell, close: () -> Unit) {
  val granted = VlcAccess.isGranted(context)
  val help = if (granted) "Myra reads VLC's position and saves it when you return. It reads no notification."
  else "Allow Myra under Notification access so that it can save where you stopped in VLC. Without it, the saved position stays as it was."
  fun adb() = shell.showMenu(MenuSpec("Grant it with adb", VlcAccess.adbCommand(context), listOf(MenuItem("Close") { close() })))
  shell.showMenu(MenuSpec("Track progress in VLC", help, listOf(
    MenuItem(if (granted) "Open notification access" else "Allow notification access") {
      try {
        context.startActivity(Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        shell.menu = null
      } catch (_: android.content.ActivityNotFoundException) {
        adb()
      }
    },
    MenuItem("Show the adb command") { adb() },
    MenuItem("Close") { close() },
  )))
}
