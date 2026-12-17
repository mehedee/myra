package com.mehedee.myra.tv.ui.shell

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.mehedee.myra.tv.ui.components.MyraIcons
import com.mehedee.myra.tv.ui.home.HomeScreen
import com.mehedee.myra.tv.ui.model.LibraryUiSource
import com.mehedee.myra.tv.ui.model.TitleCard
import com.mehedee.myra.tv.ui.model.TitleKind
import com.mehedee.myra.tv.ui.pages.ComingPage
import com.mehedee.myra.tv.ui.pages.WatchlistScreen
import com.mehedee.myra.tv.ui.series.SeriesScreen
import com.mehedee.myra.tv.ui.theme.LocalReducedMotion
import com.mehedee.myra.tv.ui.theme.MyraColors
import com.mehedee.myra.tv.ui.theme.MyraTheme
import com.mehedee.myra.tv.ui.title.TitleScreen
import kotlinx.coroutines.launch

@Composable
fun MyraApp(source: LibraryUiSource, play: PlayActions, onExit: () -> Unit) {
  MyraTheme {
    val nav = rememberNavController()
    val scope = rememberCoroutineScope()
    val exit by rememberUpdatedState(onExit)
    var railFocused by remember { mutableStateOf(false) }
    var menuFromRail by remember { mutableStateOf(false) }

    val shell = remember(source, play) {
      lateinit var shell: Shell
      fun showMenu(menu: MenuSpec) {
        if (shell.menu == null) menuFromRail = railFocused
        shell.menu = menu
      }
      fun closeMenu() = shell.close(menuFromRail, scope)
      fun openTitle(id: String, kind: TitleKind, showSimilar: Boolean) {
        val encoded = Uri.encode(id)
        nav.navigate(if (kind == TitleKind.Series) "show/$encoded" else "title/$encoded?similar=$showSimilar")
      }
      fun action(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, run: suspend () -> Unit) =
        MenuItem(label, icon) {
          scope.launch {
            run()
            closeMenu()
          }
        }
      fun cardMenu(card: TitleCard) {
        val items = listOf(
          action(
            if (card.watchlisted) "Remove from Watchlist" else "Add to Watchlist",
            if (card.watchlisted) MyraIcons.bookmarkFilled else MyraIcons.bookmark,
          ) { source.toggleWatchlist(card.id) },
          action(if (card.watched) "Mark unwatched" else "Mark watched", MyraIcons.check) {
            source.setWatched(card.id, !card.watched)
          },
          MenuItem("Versions", MyraIcons.versions) {
            scope.launch {
              val versions = source.versions(card.id)
              showMenu(
                MenuSpec("Versions", card.title, versions.map { version ->
                  MenuItem(version.label, detail = version.detail) {
                    closeMenu()
                    play.onPlay(card.id, version.id)
                  }
                })
              )
            }
          },
          MenuItem("Play in VLC", MyraIcons.external) {
            closeMenu()
            play.onPlayInVlc(card.id, card.resume?.versionId)
          },
          MenuItem("More like this", MyraIcons.similar) {
            shell.menu = null
            openTitle(card.id, card.kind, true)
          },
        )
        showMenu(MenuSpec(card.title, listOfNotNull(card.year?.toString(), card.lengthLabel).joinToString("  ·  "), items))
      }
      shell = Shell(
        source = source,
        play = play,
        openTitle = ::openTitle,
        openHome = { nav.popBackStack("home", inclusive = false) },
        showSettings = { nav.navigate("settings") },
        showCardMenu = ::cardMenu,
        showMenu = ::showMenu,
      )
      shell
    }

    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route ?: Destination.Home.route
    val top = Destination.entries.firstOrNull { it.route == route }
    val status by remember(source) { source.indexingStatus() }.collectAsStateWithLifecycle(null)
    val fade = if (LocalReducedMotion.current) 0 else 200

    fun select(destination: Destination) {
      nav.navigate(destination.route) {
        popUpTo(nav.graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
      }
    }

    fun confirmExit() {
      shell.showMenu(
        MenuSpec("Exit Myra?", items = listOf(
          MenuItem("Stay") { shell.close(menuFromRail, scope) },
          MenuItem("Exit") { exit() },
        ))
      )
    }

    CompositionLocalProvider(LocalShell provides shell) {
      Box(
        Modifier.fillMaxSize().background(MyraColors.bg).onKeyEvent {
          if (it.key != Key.Search || it.type != KeyEventType.KeyUp) return@onKeyEvent false
          select(Destination.Search)
          true
        }
      ) {
        NavHost(
          nav,
          startDestination = Destination.Home.route,
          enterTransition = { fadeIn(tween(fade)) },
          exitTransition = { fadeOut(tween(fade)) },
          popEnterTransition = { fadeIn(tween(fade)) },
          popExitTransition = { fadeOut(tween(fade)) },
        ) {
          composable("home") { HomeScreen() }
          composable("search") { ComingPage("Search", MyraIcons.search, "Voice and keyboard search arrive in a later build.") }
          composable("movies") { ComingPage("Movies", MyraIcons.movie, "The film grid and filters arrive in a later build.") }
          composable("series") { ComingPage("Series", MyraIcons.series, "The series grid and filters arrive in a later build.") }
          composable("watchlist") { WatchlistScreen() }
          composable("settings") { ComingPage("Settings", MyraIcons.settings, "Sources, metadata and player settings arrive in a later build.") }
          composable("title/{id}?similar={similar}") {
            TitleScreen(it.arguments?.getString("id").orEmpty(), it.arguments?.getString("similar") == "true")
          }
          composable("show/{id}") { SeriesScreen(it.arguments?.getString("id").orEmpty()) }
        }
        if (top != null) {
          Rail(top, status, ::select, { railFocused = it })
          // Detail pages leave Back to the navigation stack. Top-level pages step out in order:
          // page (Home: rows to hero), rail, then Home or the exit question.
          BackHandler(enabled = shell.menu == null) {
            val atHome = top == Destination.Home
            when {
              railFocused && atHome -> confirmExit()
              railFocused -> scope.launch { shell.page?.restore() }
              shell.pageBack?.invoke() == true -> Unit
              atHome -> runCatching { shell.rail.requestFocus() }
              else -> shell.openHome()
            }
          }
        }
        shell.menu?.let { SidePanel(it) { shell.close(menuFromRail, scope) } }
      }
    }
  }
}
