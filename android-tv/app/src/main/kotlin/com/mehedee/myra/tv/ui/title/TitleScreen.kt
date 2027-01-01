@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.mehedee.myra.tv.ui.title

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import com.mehedee.myra.tv.ui.components.CardRow
import com.mehedee.myra.tv.ui.components.EndsAt
import com.mehedee.myra.tv.ui.components.ErrorState
import com.mehedee.myra.tv.ui.components.HeroPlane
import com.mehedee.myra.tv.ui.components.LandscapeTile
import com.mehedee.myra.tv.ui.components.MetadataLine
import com.mehedee.myra.tv.ui.components.MyraIcons
import com.mehedee.myra.tv.ui.components.OnPlane
import com.mehedee.myra.tv.ui.components.PillButton
import com.mehedee.myra.tv.ui.components.PlaneTitle
import com.mehedee.myra.tv.ui.components.ProgressBar
import com.mehedee.myra.tv.ui.components.ReturnLabel
import com.mehedee.myra.tv.ui.components.rememberPlane
import com.mehedee.myra.tv.ui.components.showsFromTop
import com.mehedee.myra.tv.ui.model.TitleCard
import com.mehedee.myra.tv.ui.model.TitleDetail
import com.mehedee.myra.tv.ui.shell.FocusMemory
import com.mehedee.myra.tv.ui.shell.Load
import com.mehedee.myra.tv.ui.shell.LocalShell
import com.mehedee.myra.tv.ui.shell.MenuItem
import com.mehedee.myra.tv.ui.shell.MenuSpec
import com.mehedee.myra.tv.ui.shell.PageFocus
import com.mehedee.myra.tv.ui.shell.rememberFocusMemory
import com.mehedee.myra.tv.ui.shell.rememberLoad
import com.mehedee.myra.tv.ui.shell.remembersFocus
import com.mehedee.myra.tv.ui.theme.Layout
import com.mehedee.myra.tv.ui.theme.MyraType
import com.mehedee.myra.tv.ui.theme.Quiet
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Text on the plane ends before the diagonal. */
private val TEXT = 372.dp

@Composable
fun TitleScreen(titleId: String) {
  val shell = LocalShell.current
  val (load, retry) = rememberLoad("title:$titleId") { shell.library.detail(titleId) }
  val detail = (load as? Load.Ready)?.value
  if (load == Load.Loading) return Spacer(Modifier.fillMaxSize())
  if (detail != null) return Content(detail)
  val memory = rememberFocusMemory("retry")
  ErrorState((load as? Load.Failed)?.message ?: "This title is no longer in the library.", retry, buttonModifier = Modifier.remembersFocus(memory, "retry"))
  PageFocus(memory)
}

@Composable
private fun Content(detail: TitleDetail) {
  val shell = LocalShell.current
  val card = detail.card
  val memory = rememberFocusMemory("btn:play")
  val plane = rememberPlane(card.backdrop)
  Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
    Box(Modifier.fillMaxWidth().heightIn(min = 348.dp).showsFromTop()) {
      HeroPlane(plane, Modifier.matchParentSize())
      OnPlane(plane) {
        Column(Modifier.padding(start = Layout.safeX, top = 34.dp, bottom = 22.dp)) {
          ReturnLabel("Back")
          Spacer(Modifier.height(16.dp))
          PlaneTitle(card.title, TEXT)
          Spacer(Modifier.height(7.dp))
          MetadataLine(
            listOfNotNull(card.year?.toString(), detail.genres.take(2).joinToString(", ").ifEmpty { null }, card.language),
            Modifier.testTag("facts"), quality = card.quality, score = card.score,
          )
          if (card.resume != null) {
            Spacer(Modifier.height(12.dp))
            ProgressBar(card.resume.progress, Modifier.width(250.dp))
          }
          Text(
            detail.description.ifEmpty { "No description for this title yet. It still plays." }, Modifier.padding(top = 11.dp).widthIn(max = TEXT),
            style = MyraType.body, color = Quiet.text2, maxLines = 4, overflow = TextOverflow.Ellipsis,
          )
          if (detail.cast.isNotEmpty()) Text(
            "With ${detail.cast.joinToString(", ")}", Modifier.padding(top = 6.dp).widthIn(max = TEXT), style = MyraType.detail, color = Quiet.text2,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
          )
          Spacer(Modifier.height(16.dp))
          Buttons(detail, memory)
          (card.resume?.remainingMinutes ?: card.minutes)?.takeIf { it > 0 }?.let { EndsAt(it, left = card.resume != null, Modifier.padding(top = 11.dp)) }
        }
      }
    }
    CardRow("More from ${detail.channel}", detail.more, { it.id }, memory, "more:", "btn:play", Modifier.padding(top = 16.dp, bottom = Layout.safeY)) { other, modifier ->
      LandscapeTile(other, { shell.open(other) }, modifier, { shell.showCardMenu(other) }, { shell.playCard(other) })
    }
  }
  PageFocus(memory)
}

@Composable
private fun Buttons(detail: TitleDetail, memory: FocusMemory) {
  val shell = LocalShell.current
  val scope = rememberCoroutineScope()
  val data = shell.library.data
  val card = detail.card
  val play = remember { FocusRequester() }
  Row(Modifier.focusGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    PillButton(
      if (card.resume != null) "Resume" else "Play", { shell.play.onPlay(card.id, card.resume?.versionId ?: detail.versions.firstOrNull()?.id) },
      Modifier.focusRequester(play).remembersFocus(memory, "btn:play").testTag("btn:play"), MyraIcons.play, prominent = true,
    )
    WatchlistButton(card, memory)
    PillButton("More", {
      lateinit var menu: MenuSpec
      menu = MenuSpec(card.title, items = listOfNotNull(
        MenuItem("Versions", MyraIcons.versions, count = detail.versions.size) {
          shell.showMenu(MenuSpec("Versions", card.title, detail.versions.map { version ->
            MenuItem(version.label, detail = version.detail) {
              shell.close(scope)
              shell.play.onPlay(card.id, version.id)
            }
          }, parent = menu))
        }.takeIf { detail.versions.size > 1 },
        MenuItem(if (card.watched) "Mark unwatched" else "Mark watched", MyraIcons.check) {
          scope.launch {
            data.setWatched(card.id, !card.watched)
            shell.close(scope)
          }
        },
        MenuItem("Check for new files", MyraIcons.folder) {
          data.checkTitle(card.id)
          shell.close(scope)
        },
        MenuItem("Play in VLC", MyraIcons.external) {
          shell.close(scope)
          shell.play.onPlayInVlc(card.id, card.resume?.versionId ?: detail.versions.firstOrNull()?.id)
        },
      ))
      shell.showMenu(menu)
    }, Modifier.remembersFocus(memory, "btn:more").testTag("btn:more"))
  }
}

@Composable
internal fun WatchlistButton(card: TitleCard, memory: FocusMemory, modifier: Modifier = Modifier) {
  val shell = LocalShell.current
  val scope = rememberCoroutineScope()
  PillButton(
    if (card.watchlisted) "On Watchlist" else "Watchlist", { scope.launch { shell.library.data.toggleWatchlist(card.id) } },
    modifier.remembersFocus(memory, "btn:watchlist").testTag("btn:watchlist"), if (card.watchlisted) MyraIcons.check else MyraIcons.plus,
  )
}
