package com.mehedee.myra.tv.ui.shell

import androidx.compose.runtime.collectAsState
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import android.net.Uri
import android.view.KeyEvent
import android.widget.Toast
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.LocalContext
import com.mehedee.myra.tv.ui.model.LibraryPages
import com.mehedee.myra.tv.ui.model.MatchFixer
import com.mehedee.myra.tv.ui.model.FranchiseCard
import com.mehedee.myra.tv.ui.components.films
import com.mehedee.myra.tv.ui.components.tag
import com.mehedee.myra.tv.ui.franchise.FranchiseScreen
import com.mehedee.myra.tv.ui.franchise.markFranchiseWatched
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.mehedee.myra.tv.ui.components.MyraIcons
import com.mehedee.myra.tv.ui.components.TvClock
import com.mehedee.myra.tv.ui.home.HomeScreen
import com.mehedee.myra.tv.ui.model.LibraryUiSource
import com.mehedee.myra.tv.ui.model.TitleCard
import com.mehedee.myra.tv.ui.model.TitleChoices
import com.mehedee.myra.tv.ui.pages.NotePanel
import com.mehedee.myra.tv.ui.model.TitleKind
import com.mehedee.myra.tv.ui.pages.*
import com.mehedee.myra.tv.update.Updater
import com.mehedee.myra.tv.ui.series.SeriesScreen
import com.mehedee.myra.tv.ui.theme.LocalReducedMotion
import com.mehedee.myra.tv.ui.theme.Motion
import com.mehedee.myra.tv.ui.theme.MyraColors
import com.mehedee.myra.tv.ui.theme.MyraTheme
import com.mehedee.myra.tv.ui.title.TitleScreen
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.delay
import androidx.lifecycle.Lifecycle
import com.mehedee.myra.tv.ui.model.ThumbPrompt
import com.mehedee.myra.tv.ui.components.label
import com.mehedee.myra.tv.ui.components.icon
import com.mehedee.myra.tv.core.recommend.Thumb

@Composable
fun MyraApp(
  source: LibraryUiSource,
  play: PlayActions,
  onExit: () -> Unit,
  setup: Flow<SetupUiState> = remember { flowOf(SetupUiState(status = "Setup server unavailable")) },
  /** Asked once at launch: true opens Setup over Home. */
  needsSetup: suspend () -> Boolean = { false },
  playback: PlaybackHost? = null,
  updater: Updater? = null,
) {
  MyraTheme {
    val nav = rememberNavController()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var micRequest by rememberSaveable { mutableStateOf(0) }
    val exit by rememberUpdatedState(onExit)
    var railFocused by remember { mutableStateOf(false) }
    var menuFromRail by remember { mutableStateOf(false) }

    val shell = remember(source, play, updater) {
      lateinit var shell: Shell
      fun showMenu(menu: MenuSpec) {
        if (shell.menu == null) menuFromRail = railFocused
        shell.menu = menu
      }
      fun closeMenu() = shell.close(menuFromRail, scope)
      fun openTitle(id: String, kind: TitleKind, showSimilar: Boolean) {
        val encoded = Uri.encode(id)
        val from = Uri.encode(shell.sourceLabel ?: if (kind == TitleKind.Series) "Series" else "Home")
        shell.sourceLabel = null
        nav.navigate(if (kind == TitleKind.Series) "show/$encoded?similar=$showSimilar" else "title/$encoded?similar=$showSimilar&from=$from")
      }
      fun action(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, run: suspend () -> Unit) =
        MenuItem(label, icon) {
          scope.launch {
            run()
            closeMenu()
          }
        }
      fun cardMenu(card: TitleCard) {
        scope.launch {
          val versions = source.versions(card.id)
          val insight = source.insight(card.id).firstOrNull()
          lateinit var context: MenuSpec
          val items = buildList {
            add(action(
              if (card.watchlisted) "Remove from Watchlist" else "Add to Watchlist",
              if (card.watchlisted) MyraIcons.bookmarkFilled else MyraIcons.bookmark,
            ) { source.toggleWatchlist(card.id) })
            add(action(if (card.watched) "Mark unwatched" else "Mark watched", MyraIcons.check) {
              source.setWatched(card.id, !card.watched)
            })
            if (card.resume != null) (source as? LibraryPages)?.let { pages ->
              add(action("Remove from Continue Watching", MyraIcons.hide) { pages.clearContinueWatching(card.id) })
            }
            val choices = source as? TitleChoices
            if (choices != null && card.kind == TitleKind.Series) {
              val followed = choices.isFollowed(card.id)
              add(action(if (followed) "Stop following" else "Follow for new episodes", if (followed) MyraIcons.check else MyraIcons.bell) {
                choices.setFollowed(card.id, !followed)
              })
            }
            if (versions.isNotEmpty()) {
              add(MenuItem("Versions", MyraIcons.versions, count = versions.size) {
                showMenu(MenuSpec("Versions", card.title, versions.map { version ->
                  MenuItem(version.label, detail = version.detail) {
                    closeMenu()
                    play.onPlay(card.id, version.id)
                  }
                }, parent = context))
              })
            }
            add(MenuItem("Play in VLC", MyraIcons.external) {
              closeMenu()
              play.onPlayInVlc(card.id, card.resume?.versionId)
            })
            if (source is MatchFixer) add(MenuItem("Fix match", MyraIcons.info) {
              shell.menu = null
              shell.fix = card
            })
            add(MenuItem("More like this", MyraIcons.similar) {
              shell.menu = null
              openTitle(card.id, card.kind, true)
            })
            Thumb.entries.reversed().forEach { thumb ->
              val on = insight?.thumb == thumb
              add(action(if (on) "${thumb.label} (selected)" else thumb.label, if (on) MyraIcons.check else thumb.icon) {
                source.setThumb(card.id, thumb.takeUnless { on })
              })
            }
            add(action("Not Tonight", MyraIcons.moon) { source.deferPick(card.id) })
            if (insight?.hasTrailer == true) add(MenuItem("Trailer", MyraIcons.trailer) {
              closeMenu()
              play.onTrailer(card.id)
            })
            (source as? LibraryPages)?.let { pages ->
              add(MenuItem("Add to collection", PageIcons.collection) {
                addToCollection(shell, pages.collections, card.id, card.title, scope, context)
              })
            }
          }
          val summary = listOfNotNull(card.year?.toString(), card.lengthLabel, card.quality).joinToString("   ·   ")
          context = MenuSpec(card.title, summary, items, section = card.kind.name.uppercase())
          showMenu(context)
        }
      }
      fun franchiseMenu(card: FranchiseCard) {
        val items = listOf(
          action("Mark all watched", MyraIcons.check) { source.markFranchiseWatched(card.id) },
          action("Hide this franchise", MyraIcons.hide) { source.hideFranchise(card.id, true) },
        )
        showMenu(MenuSpec(card.name, "${card.kind.tag} · ${films(card.onServer)} on your servers", items, section = "FRANCHISE"))
      }
      shell = Shell(
        source = source,
        play = play,
        openTitle = ::openTitle,
        openHome = { nav.popBackStack("home", inclusive = false) },
        showSettings = { nav.navigate("settings") },
        showSetup = { nav.navigate("setup") },
        showCustomiseHome = { nav.navigate("customise") },
        showSubtitleSettings = { nav.navigate("subtitles") },
        checkForUpdates = updater?.let {
          {
            it.check()
            nav.navigate("update") { launchSingleTop = true }
          }
        },
        showPick = { nav.navigate("pick/${Uri.encode(it)}") },
        showCardMenu = ::cardMenu,
        showMenu = ::showMenu,
        openFranchise = { id, focus ->
          nav.navigate("franchise/${Uri.encode(id)}" + (focus?.let { "?focus=${Uri.encode(it)}" }.orEmpty()))
        },
        showFranchises = {
          shell.moviesTab = "franchises"
          nav.navigate(Destination.Movies.route) {
            popUpTo(nav.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
          }
        },
        showFranchiseMenu = ::franchiseMenu,
        showBrowse = {
          shell.browse = it
          nav.navigate("browse")
        },
        openCollection = { nav.navigate("collection/${Uri.encode(it)}") },
        showAttention = { nav.navigate("attention") },
        showInsights = { nav.navigate("insights") },
      )
      shell
    }

    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route ?: Destination.Home.route
    val top = Destination.entries.firstOrNull { it.route == route }
    val status by remember(source) { source.indexingStatus() }.collectAsStateWithLifecycle(null)
    val fade = if (LocalReducedMotion.current) 0 else Motion.page

    fun select(destination: Destination) {
      if (destination == Destination.Search) {
        micRequest = 0
        nav.navigate("search")
        return
      }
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

    var checkedSetup by rememberSaveable { mutableStateOf(false) }
    var prompt by remember { mutableStateOf<ThumbPrompt?>(null) }
    var promptFocused by remember { mutableStateOf(false) }
    val promptEntry = remember { FocusRequester() }
    val promptShown = prompt?.takeIf { route != "play" && shell.menu == null && !shell.formOpen }
    CompositionLocalProvider(LocalShell provides shell) {
      Box(
        Modifier.fillMaxSize().background(MyraColors.bg).onPreviewKeyEvent {
          // Up moves to the "Did you like it?" card while it shows.
          promptShown != null && !promptFocused && it.type == KeyEventType.KeyDown && it.key == Key.DirectionUp &&
            runCatching { promptEntry.requestFocus() }.isSuccess
        }.onKeyEvent {
          if (shell.menu != null || shell.formOpen || route == "play" || it.type != KeyEventType.KeyUp ||
            (it.nativeKeyEvent.keyCode != KeyEvent.KEYCODE_SEARCH && it.nativeKeyEvent.keyCode != KeyEvent.KEYCODE_VOICE_ASSIST)
          ) return@onKeyEvent false
          micRequest++
          if (route != "search") nav.navigate("search")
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
          composable("play") { playback?.Screen() }
          composable("home") { HomeScreen() }
          composable("search") { SearchScreen(micRequest) }
          composable("movies") { MoviesScreen() }
          composable("series") { BrowseScreen(TitleKind.Series) }
          composable("world") { WorldScreen() }
          composable("pick/{mood}") { PickScreen(it.arguments?.getString("mood") ?: "any") }
          composable("setup") { SetupScreen(setup) { nav.popBackStack() } }
          composable("watchlist") { WatchlistScreen() }
          composable("collections") { CollectionsScreen() }
          composable("collection/{id}") { CollectionScreen(it.arguments?.getString("id").orEmpty()) }
          composable("attention") { AttentionScreen() }
          composable("insights") { InsightsScreen() }
          composable("settings") { SettingsScreen() }
          composable("update") { updater?.let { UpdatesScreen(it) { nav.popBackStack() } } }
          composable("customise") { CustomiseHomeScreen() }
          composable("subtitles") { SubtitleSettingsScreen() }
          composable("title/{id}?similar={similar}&from={from}") {
            TitleScreen(it.arguments?.getString("id").orEmpty(), it.arguments?.getString("similar") == "true", it.arguments?.getString("from") ?: "Home")
          }
          composable("show/{id}?similar={similar}") {
            SeriesScreen(it.arguments?.getString("id").orEmpty(), it.arguments?.getString("similar") == "true")
          }
          composable("browse") { shell.browse?.let { SeeAllScreen(it) } }
          composable("franchise/{id}?focus={focus}") {
            FranchiseScreen(it.arguments?.getString("id").orEmpty(), it.arguments?.getString("focus"))
          }
        }
        if (top != null && top != Destination.Search) {
          Rail(top, status, ::select, {
            railFocused = it
            shell.railFocused = it
          })
          // Detail pages leave Back to the navigation stack. Top-level pages step out in order:
          // page (Home: rows to hero), rail, then Home or the exit question.
          BackHandler(enabled = shell.menu == null && !shell.formOpen) {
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
        // After the NavHost, so that its graph exists.
        LaunchedEffect(Unit) {
          if (!checkedSetup && needsSetup()) nav.navigate("setup")
          checkedSetup = true
        }
        val playing = playback?.active == true
        LaunchedEffect(playing, route) {
          if (playing && route != "play") {
            shell.menu = null
            nav.navigate("play") { launchSingleTop = true }
          } else if (!playing && route == "play") {
            nav.popBackStack()
          }
        }
        val link = playback?.titleRequest
        LaunchedEffect(link) {
          if (link != null) {
            shell.menu = null
            nav.popBackStack("home", inclusive = false)
            shell.openTitle(link.id, link.kind, false)
            playback.titleShown()
          }
        }
        if (shell.menu == null && !shell.formOpen && route != "setup" && route != "update" && route != "play") TvClock(Modifier.align(Alignment.TopEnd).padding(top = 32.dp, end = 51.dp))
        val fixer = source as? MatchFixer
        val fixing = shell.fix
        if (fixer != null && fixing != null) {
          FixMatchPanel(
            fixing, fixer,
            onDismiss = {
              shell.fix = null
              shell.close(menuFromRail, scope)
            },
            onUpdated = { updated ->
              shell.fix = null
              // Needs Attention stays open for the next title.
              if (route == "attention") shell.close(false, scope)
              else {
                // The open page belongs to the old id.
                if (entry?.arguments?.getString("id") == fixing.id) nav.popBackStack()
                shell.openTitle(updated.titleId, updated.kind, false)
              }
              Toast.makeText(context, "Match updated", Toast.LENGTH_SHORT).show()
            },
          )
        }
        val choices = source as? TitleChoices
        val noted = shell.note
        if (choices != null && noted != null) {
          fun closeNote() {
            shell.note = null
            shell.close(false, scope)
          }
          NotePanel(noted.card.title, noted.note.orEmpty(), ::closeNote) { text ->
            choices.setNote(noted.card.id, text)
            closeNote()
          }
        }
        shell.naming?.let { NamePanel(it) }
        // Asked once the player reports an item finished and its result is saved, also after VLC.
        val completion = playback?.completion?.collectAsState()?.value
        LaunchedEffect(playing, completion) {
          if (playing) prompt = null
          else if (completion != null) {
            val asked = source.thumbPrompt(completion.titleId, completion.url)
            if (asked != null) prompt = asked
            playback.completionShown(completion)
          }
        }
        promptShown?.let { asked ->
          fun dismiss() {
            val wasOnIt = promptFocused
            prompt = null
            // A card that nobody moved to leaves the focus where it is.
            if (wasOnIt) scope.launch {
              withFrameNanos { }
              shell.page?.restore()
            }
          }
          PostPlayCard(
            asked,
            entry = promptEntry,
            focused = promptFocused,
            onFocused = { promptFocused = it },
            onThumb = {
              scope.launch { source.setThumb(asked.titleId, it) }
              dismiss()
            },
            onDismiss = ::dismiss,
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 48.dp, bottom = 27.dp),
          )
        }
        shell.menu?.let { menu ->
          SidePanel(menu) {
            val parent = menu.parent
            if (parent == null) shell.close(menuFromRail, scope)
            else shell.menu = parent
          }
        }
      }
    }
  }
}
