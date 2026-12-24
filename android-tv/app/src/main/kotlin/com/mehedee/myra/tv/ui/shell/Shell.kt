package com.mehedee.myra.tv.ui.shell

import com.mehedee.myra.tv.ui.model.BrowseRequest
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
import com.mehedee.myra.tv.ui.model.FranchiseCard
import com.mehedee.myra.tv.ui.model.LibraryUiSource
import com.mehedee.myra.tv.ui.model.TitleCard
import com.mehedee.myra.tv.ui.model.TitleDetail
import com.mehedee.myra.tv.ui.model.TitleKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

data class TitleLink(val id: String, val kind: TitleKind)

/** An item that the player marked finished, after its result was saved. */
data class Completion(val titleId: String, val url: String)

private val noCompletion: StateFlow<Completion?> = MutableStateFlow(null)

/** The player route and the pages that links ask for. */
interface PlaybackHost {
  /** True while the player should be on screen. */
  val active: Boolean
  val titleRequest: TitleLink?
  fun titleShown()
  val completion: StateFlow<Completion?> get() = noCompletion
  fun completionShown(shown: Completion) {}
  @Composable fun Screen()
}

/** Playback hooks into the player. */
class PlayActions(
  val onPlay: (titleId: String, versionId: String?) -> Unit,
  val onPlayInVlc: (titleId: String, versionId: String?) -> Unit,
  val onTrailer: (titleId: String) -> Unit,
)

@Stable
class MenuItem(
  val label: String,
  val icon: ImageVector? = null,
  detail: String? = null,
  val count: Int? = null,
  /** The detail of an item whose own panel can change it: read again when the viewer comes back. */
  private val liveDetail: (() -> String?)? = null,
  val onSelect: () -> Unit,
) {
  private val fixedDetail = detail
  val detail: String? get() = if (liveDetail != null) liveDetail.invoke() else fixedDetail
}

/** A side panel: context menu, version picker or confirmation. */
@Stable
class MenuSpec(
  val title: String,
  val subtitle: String? = null,
  val items: List<MenuItem>,
  val section: String? = null,
  val parent: MenuSpec? = null,
  var initialIndex: Int = 0,
  /** Draws the panel in place of [items], for one that changes while it is open. The element that takes focus first gets the requester. */
  val body: (@Composable ColumnScope.(first: FocusRequester) -> Unit)? = null,
  /** Left returns to [parent]. Not in a panel whose rows go sideways. */
  val leftCloses: Boolean = parent != null,
)

/** A form that asks for one name. Its callbacks also close it. */
class NameRequest(val title: String, val initial: String, val onDismiss: () -> Unit, val onSave: (String) -> Unit)

/** What a page can ask of the shell. */
@Stable
class Shell(
  val source: LibraryUiSource,
  val play: PlayActions,
  val openTitle: (id: String, kind: TitleKind, showSimilar: Boolean) -> Unit,
  val openHome: () -> Unit,
  val showSettings: () -> Unit,
  val showPick: (String) -> Unit,
  val showSetup: () -> Unit,
  val showCustomiseHome: () -> Unit,
  /** Null when this build cannot update itself. Calling it starts a check. */
  val checkForUpdates: (() -> Unit)?,
  val showCardMenu: (TitleCard) -> Unit,
  val showMenu: (MenuSpec) -> Unit,
  /** Opens Settings → Subtitles, a page without the rail. */
  val showSubtitleSettings: () -> Unit = {},
  /** Opens a franchise page. With [focusTitleId] its tile has focus on entry. */
  val openFranchise: (id: String, focusTitleId: String?) -> Unit = { _, _ -> },
  /** Opens the page of all franchises. */
  val showFranchises: () -> Unit = {},
  /** The long-press menu of a franchise card: Mark all watched, Hide this franchise. */
  val showFranchiseMenu: (FranchiseCard) -> Unit = {},
  /** Opens a browse page on the titles of one Home row. */
  val showBrowse: (BrowseRequest) -> Unit = {},
  /** Opens the page of one collection. */
  val openCollection: (id: String) -> Unit = {},
  /** Opens Needs Attention and Insights, pages of Settings without the rail. */
  val showAttention: () -> Unit = {},
  val showInsights: () -> Unit = {},
) {
  /** Set by [showBrowse] and read by the page. */
  var browse: BrowseRequest? = null
  var recent by mutableStateOf(listOf<String>())
  var page: FocusMemory? = null
  /** Set by a page that uses Back itself. Returns true when it did. */
  var pageBack: (() -> Boolean)? = null
  val rail = FocusRequester()
  /** True while the rail holds focus, so that a page never takes it away. */
  var railFocused = false
  /** True from the choice of a page in the rail, or the launch, until the page has the focus or the viewer goes on in the rail. */
  var entering = true
  var menu by mutableStateOf<MenuSpec?>(null)
  /** The title whose Fix match form is open. */
  var fix by mutableStateOf<TitleCard?>(null)
  /** The title whose note is open for editing. */
  var note by mutableStateOf<TitleDetail?>(null)
  /** The name being asked for. */
  var naming by mutableStateOf<NameRequest?>(null)
  /** A form covers the page. */
  val formOpen: Boolean get() = fix != null || note != null || naming != null

  /** Closes the side panel and returns focus to where it was. */
  fun close(toRail: Boolean, scope: CoroutineScope) {
    menu = null
    scope.launch {
      withFrameNanos { }
      if (toRail) runCatching { rail.requestFocus() } else page?.restore()
    }
  }

  /** Optional source label for the non-interactive detail breadcrumb. */
  var sourceLabel: String? = null

  fun open(card: TitleCard, from: String? = null) {
    sourceLabel = from
    openTitle(card.id, card.kind, false)
  }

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
