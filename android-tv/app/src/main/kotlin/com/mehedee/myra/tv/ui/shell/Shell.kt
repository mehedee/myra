package com.mehedee.myra.tv.ui.shell

import android.provider.Settings
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import com.mehedee.myra.tv.library.TvLibrary
import com.mehedee.myra.tv.ui.model.TitleCard
import com.mehedee.myra.tv.ui.model.TitleKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

data class TitleLink(val id: String, val kind: TitleKind)

/** The player route and the pages that links ask for. */
interface PlaybackHost {
  /** True while the player should be on screen. */
  val active: Boolean
  val titleRequest: TitleLink?
  fun titleShown()
  @Composable fun Screen()
}

/** Playback hooks into the player. */
class PlayActions(
  val onPlay: (titleId: String, versionId: String?) -> Unit,
  val onPlayInVlc: (titleId: String, versionId: String?) -> Unit,
)

@Stable
class MenuItem(
  val label: String,
  val icon: ImageVector? = null,
  val detail: String? = null,
  val count: Int? = null,
  val onSelect: () -> Unit,
)

/** A side panel: context menu, version picker or confirmation. */
@Stable
class MenuSpec(
  val title: String,
  val subtitle: String? = null,
  val items: List<MenuItem>,
  val section: String? = null,
  val parent: MenuSpec? = null,
  var initialIndex: Int = 0,
  /** Shown above [items], for a panel that changes while it is open. */
  val body: (@Composable ColumnScope.() -> Unit)? = null,
  val onClosed: () -> Unit = {},
)

enum class Tab(val route: String, val label: String) {
  Home("home", "Home"), Channels("channels", "Channels"), Search("search", "Search"), Settings("settings", "Settings")
}

/** What a page can ask of the shell. */
@Stable
class Shell(
  val library: TvLibrary,
  val play: PlayActions,
  val openTitle: (id: String, kind: TitleKind) -> Unit,
  val openChannel: (Long) -> Unit,
  val openSubtitleSettings: () -> Unit,
  val showCardMenu: (TitleCard) -> Unit,
  val showMenu: (MenuSpec) -> Unit,
) {
  /** The channel that [openChannel] asked for, until its page took it. */
  var channel: Long? = null
  var page: FocusMemory? = null
  /** Set by a page that uses Back itself. Returns true when it did. */
  var pageBack: (() -> Boolean)? = null
  /** The current tab in the top row. */
  val tabs = FocusRequester()
  var tabsFocused by mutableStateOf(false)
  /** A page that scrolled down hides the top row. */
  var tabsHidden by mutableStateOf(false)
  /** True from the choice of a tab, or the launch, until the page has the focus. */
  var entering = true
  var menu by mutableStateOf<MenuSpec?>(null)

  /** Closes the side panel and returns focus to where it was. */
  fun close(scope: CoroutineScope) {
    val closed = menu
    menu = null
    closed?.onClosed?.invoke()
    scope.launch {
      withFrameNanos { }
      page?.restore()
    }
  }

  fun open(card: TitleCard) = openTitle(card.id, card.kind)

  /** Play or resume from a card. A series without progress opens its page. */
  fun playCard(card: TitleCard) {
    val resume = card.resume
    when {
      resume != null -> play.onPlay(card.id, resume.versionId)
      card.kind == TitleKind.Series -> open(card)
      else -> play.onPlay(card.id, null)
    }
  }
}

val LocalShell = staticCompositionLocalOf<Shell> { error("No shell") }
