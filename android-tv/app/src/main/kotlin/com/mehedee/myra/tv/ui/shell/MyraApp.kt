package com.mehedee.myra.tv.ui.shell

import android.net.Uri
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import coil3.SingletonImageLoader
import com.mehedee.myra.tv.data.receive.Transfer
import com.mehedee.myra.tv.library.TvLibrary
import com.mehedee.myra.tv.ui.channels.ChannelsScreen
import com.mehedee.myra.tv.ui.components.MyraIcons
import com.mehedee.myra.tv.ui.components.TvClock
import com.mehedee.myra.tv.ui.home.HomeScreen
import com.mehedee.myra.tv.ui.model.TitleCard
import com.mehedee.myra.tv.ui.model.TitleKind
import com.mehedee.myra.tv.ui.pages.SearchScreen
import com.mehedee.myra.tv.ui.pages.SettingsScreen
import com.mehedee.myra.tv.ui.pages.SubtitleSettingsScreen
import com.mehedee.myra.tv.ui.series.SeriesScreen
import com.mehedee.myra.tv.ui.start.FirstStart
import com.mehedee.myra.tv.ui.theme.Layout
import com.mehedee.myra.tv.ui.theme.LocalReducedMotion
import com.mehedee.myra.tv.ui.theme.Motion
import com.mehedee.myra.tv.ui.theme.MyraColors
import com.mehedee.myra.tv.ui.theme.MyraTheme
import com.mehedee.myra.tv.ui.title.TitleScreen
import kotlin.math.max
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch

@Composable
fun MyraApp(library: TvLibrary, play: PlayActions, onExit: () -> Unit, playback: PlaybackHost? = null) {
  MyraTheme {
    var opened by remember { mutableStateOf(false) }
    LaunchedEffect(library) {
      library.data.store.load()
      opened = true
    }
    val state by library.data.store.state.collectAsStateWithLifecycle()
    // Stays on First start until the viewer goes on, so that the arrival of the library can be seen.
    var started by rememberSaveable { mutableStateOf(false) }
    when {
      !opened -> Box(Modifier.fillMaxSize().background(MyraColors.bg))
      state.info == null || !started && library.receiving.state.collectAsStateWithLifecycle().value.transfer is Transfer.Received ->
        FirstStart(library) { started = true }
      else -> {
        LaunchedEffect(Unit) { started = true }
        Pages(library, play, onExit, playback)
      }
    }
  }
}

@Composable
private fun Pages(library: TvLibrary, play: PlayActions, onExit: () -> Unit, playback: PlaybackHost?) {
  val nav = rememberNavController()
  val scope = rememberCoroutineScope()
  val context = LocalContext.current
  var micRequest by rememberSaveable { mutableIntStateOf(0) }

  val shell = remember(library, play) {
    lateinit var shell: Shell
    fun action(label: String, icon: ImageVector, run: suspend () -> Unit) = MenuItem(label, icon) {
      scope.launch {
        run()
        shell.close(scope)
      }
    }
    fun cardMenu(card: TitleCard) {
      val items = listOfNotNull(
        MenuItem("Open", MyraIcons.info) {
          shell.menu = null
          shell.open(card)
        },
        action(if (card.watchlisted) "Remove from Watchlist" else "Add to Watchlist", if (card.watchlisted) MyraIcons.bookmarkFilled else MyraIcons.bookmark) {
          library.data.toggleWatchlist(card.id)
        },
        action(if (card.watched) "Mark unwatched" else "Mark watched", MyraIcons.check) { library.data.setWatched(card.id, !card.watched) },
        card.resume?.let { action("Remove from Continue Watching", MyraIcons.hide) { library.data.clearContinueWatching(card.id) } },
        MenuItem("Play in VLC", MyraIcons.external) {
          shell.close(scope)
          play.onPlayInVlc(card.id, card.resume?.versionId)
        },
      )
      val summary = listOfNotNull(card.year?.toString(), card.lengthLabel, card.genre).joinToString(" · ")
      shell.showMenu(MenuSpec(card.title, summary.ifEmpty { null }, items, section = if (card.kind == TitleKind.Series) "Series" else "Film"))
    }
    shell = Shell(
      library = library,
      play = play,
      openTitle = { id, kind -> nav.navigate("${if (kind == TitleKind.Series) "show" else "title"}/${Uri.encode(id)}") },
      openChannel = {
        shell.channel = it
        shell.entering = true
        nav.navigate("channels") { launchSingleTop = true }
      },
      openSubtitleSettings = { nav.navigate("subtitles") },
      showCardMenu = ::cardMenu,
      showMenu = { shell.menu = it },
    )
    shell
  }

  val entry by nav.currentBackStackEntryAsState()
  val route = entry?.destination?.route ?: Tab.Home.route
  val tab = Tab.entries.firstOrNull { it.route == route }
  val fade = if (LocalReducedMotion.current) 0 else Motion.page

  fun select(next: Tab) {
    shell.entering = true
    micRequest = 0
    nav.navigate(next.route) {
      popUpTo("home") { saveState = true }
      launchSingleTop = true
      restoreState = true
    }
  }

  fun confirmExit() = shell.showMenu(
    MenuSpec("Exit Myra?", items = listOf(MenuItem("Stay") { shell.close(scope) }, MenuItem("Exit") { onExit() })),
  )

  CompositionLocalProvider(LocalShell provides shell) {
    Box(
      Modifier.fillMaxSize().background(MyraColors.bg).onKeyEvent {
        // The remote's search or microphone button.
        if (shell.menu != null || route == "play" || it.type != KeyEventType.KeyUp ||
          (it.nativeKeyEvent.keyCode != KeyEvent.KEYCODE_SEARCH && it.nativeKeyEvent.keyCode != KeyEvent.KEYCODE_VOICE_ASSIST)
        ) return@onKeyEvent false
        micRequest++
        if (route != "search") nav.navigate("search")
        true
      },
    ) {
      NavHost(
        nav, startDestination = "home",
        enterTransition = { fadeIn(tween(fade)) }, exitTransition = { fadeOut(tween(fade)) },
        popEnterTransition = { fadeIn(tween(fade)) }, popExitTransition = { fadeOut(tween(fade)) },
      ) {
        composable("play") { playback?.Screen() }
        composable("home") { HomeScreen() }
        composable("channels") { ChannelsScreen() }
        composable("search") { SearchScreen(micRequest) }
        composable("settings") { SettingsScreen() }
        composable("subtitles") { SubtitleSettingsScreen() }
        composable("title/{id}") { TitleScreen(it.arguments?.getString("id").orEmpty()) }
        composable("show/{id}") { SeriesScreen(it.arguments?.getString("id").orEmpty()) }
      }
      if (tab != null) {
        if (!shell.tabsHidden || tab != Tab.Home) TopTabs(tab, ::select)
        // Detail pages leave Back to the navigation stack. A tab steps out in order: page, then Home, then the exit question.
        BackHandler(enabled = shell.menu == null) {
          when {
            !shell.tabsFocused && shell.pageBack?.invoke() == true -> Unit
            tab != Tab.Home -> select(Tab.Home)
            else -> confirmExit()
          }
        }
      }
      val playing = playback?.active == true
      LaunchedEffect(playing, route) {
        if (playing && route != "play") {
          shell.menu = null
          nav.navigate("play") { launchSingleTop = true }
          // The film gets the memory of the pictures.
          SingletonImageLoader.get(context).memoryCache?.clear()
        } else if (!playing && route == "play") {
          nav.popBackStack()
        }
      }
      val link = playback?.titleRequest
      LaunchedEffect(link) {
        if (link != null) {
          shell.menu = null
          nav.popBackStack("home", inclusive = false)
          shell.openTitle(link.id, link.kind)
          playback.titleShown()
        }
      }
      if (shell.menu == null && route != "play" && route != "subtitles") TvClock(Modifier.align(Alignment.TopEnd).padding(top = 32.dp, end = 51.dp))
      if (route != "play") Notice(library, Modifier.align(Alignment.BottomCenter).padding(bottom = Layout.safeY).widthIn(max = 760.dp))
      shell.menu?.let { menu ->
        SidePanel(menu) { if (menu.parent == null) shell.close(scope) else shell.menu = menu.parent }
      }
    }
  }
}
