@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.mehedee.myra.tv.ui.title

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.mehedee.myra.tv.ui.components.Backdrop
import com.mehedee.myra.tv.ui.components.ErrorState
import com.mehedee.myra.tv.ui.components.MetadataLine
import com.mehedee.myra.tv.ui.components.MyraIcons
import com.mehedee.myra.tv.ui.components.PageSkeleton
import com.mehedee.myra.tv.ui.components.PillButton
import com.mehedee.myra.tv.ui.components.PosterCard
import com.mehedee.myra.tv.ui.model.TitleDetail
import com.mehedee.myra.tv.ui.shell.FocusMemory
import com.mehedee.myra.tv.ui.shell.LocalShell
import com.mehedee.myra.tv.ui.shell.Load
import com.mehedee.myra.tv.ui.shell.MenuItem
import com.mehedee.myra.tv.ui.shell.MenuSpec
import com.mehedee.myra.tv.ui.shell.PageFocus
import com.mehedee.myra.tv.ui.shell.Pivot
import com.mehedee.myra.tv.ui.shell.rememberFocusMemory
import com.mehedee.myra.tv.ui.shell.rememberLoad
import com.mehedee.myra.tv.ui.shell.remembersFocus
import com.mehedee.myra.tv.ui.theme.Layout
import com.mehedee.myra.tv.ui.theme.MyraColors
import com.mehedee.myra.tv.ui.theme.MyraType
import com.mehedee.myra.tv.ui.theme.Spacing
import kotlinx.coroutines.launch

@Composable
fun TitleScreen(titleId: String, showSimilar: Boolean) {
  val shell = LocalShell.current
  val (load, retry) = rememberLoad("title:$titleId") { shell.source.title(titleId) }
  when (load) {
    Load.Loading -> PageSkeleton(Layout.safeX)
    is Load.Failed -> {
      val memory = rememberFocusMemory("retry")
      ErrorState(load.message, retry, buttonModifier = Modifier.remembersFocus(memory, "retry"))
      PageFocus(memory)
    }
    is Load.Ready -> {
      val detail = load.value
      if (detail == null) {
        val memory = rememberFocusMemory("retry")
        ErrorState("This title is no longer in the library.", retry, buttonModifier = Modifier.remembersFocus(memory, "retry"))
        PageFocus(memory)
      } else {
        Content(detail, showSimilar)
      }
    }
  }
}

@Composable
private fun Content(detail: TitleDetail, showSimilar: Boolean) {
  val card = detail.card
  val similar = detail.moreLikeThis
  val memory = rememberFocusMemory(
    if (showSimilar && similar.isNotEmpty()) "more:${similar.first().id}" else "btn:play"
  )
  val shell = LocalShell.current
  val play = remember { FocusRequester() }
  val row = rememberFocusMemory("more:${similar.firstOrNull()?.id}")

  Box(Modifier.fillMaxSize()) {
    Backdrop(card.backdrop)
    Column(Modifier.fillMaxSize().padding(top = Layout.safeY)) {
      // The summary takes what the row leaves; a long synopsis is cut to fit.
      Column(
        Modifier.weight(1f).fillMaxWidth().padding(start = Layout.safeX, end = Layout.safeX),
        verticalArrangement = Arrangement.Bottom,
      ) {
        Text(card.title, style = MyraType.display, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(Spacing.xs))
        MetadataLine(listOfNotNull(card.year?.toString(), card.lengthLabel, card.rating), quality = card.quality)
        Spacer(Modifier.height(Spacing.xs))
        Text(detail.genres.joinToString(", "), style = MyraType.label, color = MyraColors.text2)
        Spacer(Modifier.height(Spacing.m))
        Text(
          card.synopsis,
          Modifier.widthIn(max = 520.dp).weight(1f, fill = false),
          style = MyraType.body,
          maxLines = 6,
          overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(Spacing.s))
        Text(
          "Cast  " + detail.cast.joinToString(", "),
          Modifier.widthIn(max = 620.dp),
          style = MyraType.label,
          color = MyraColors.text2,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(Spacing.s))
        Rating(detail.userStars, detail.hasNote)
        Spacer(Modifier.height(Spacing.l))
        Buttons(detail, memory, play)
      }
      Spacer(Modifier.height(Spacing.m))
      Text("More Like This", Modifier.padding(start = Layout.safeX), style = MyraType.title)
      Pivot(Layout.safeX) {
        LazyRow(
          Modifier
            .fillMaxWidth()
            .focusProperties {
              enter = { if (it == FocusDirection.Down) row.entry else FocusRequester.Default }
              exit = {
                when (it) {
                  FocusDirection.Up -> play
                  FocusDirection.Left, FocusDirection.Right -> FocusRequester.Cancel
                  else -> FocusRequester.Default
                }
              }
            }
            .focusGroup(),
          contentPadding = PaddingValues(start = Layout.safeX, end = Layout.safeX, top = 8.dp, bottom = Layout.safeY),
          horizontalArrangement = Arrangement.spacedBy(Spacing.l),
        ) {
          items(similar, key = { it.id }) { other ->
            val key = "more:${other.id}"
            PosterCard(
              other,
              onClick = { shell.open(other) },
              modifier = Modifier.remembersFocus(memory, key).remembersFocus(row, key),
              onLongClick = { shell.showCardMenu(other) },
              onPlayKey = { shell.playCard(other) },
            )
          }
        }
      }
    }
  }
  PageFocus(memory)
}

@Composable
private fun Rating(stars: Int, hasNote: Boolean) {
  Row(verticalAlignment = Alignment.CenterVertically) {
    Row(Modifier.semantics(mergeDescendants = true) {
      contentDescription = if (stars == 0) "Not rated" else "Your rating: $stars of 5 stars"
    }) {
      repeat(5) {
        Icon(MyraIcons.star, null, Modifier.size(16.dp), tint = if (it < stars) MyraColors.warning else MyraColors.text3.copy(alpha = 0.5f))
      }
    }
    Text(if (stars == 0) "Not rated" else "Your rating", Modifier.padding(start = Spacing.s), style = MyraType.caption, color = MyraColors.text2)
    if (hasNote) {
      Icon(MyraIcons.note, null, Modifier.padding(start = Spacing.l).size(14.dp), tint = MyraColors.text2)
      Text("Private note", Modifier.padding(start = Spacing.xs), style = MyraType.caption, color = MyraColors.text2)
    }
  }
}

@Composable
private fun Buttons(detail: TitleDetail, memory: FocusMemory, play: FocusRequester) {
  val shell = LocalShell.current
  val scope = rememberCoroutineScope()
  val card = detail.card
  val resume = card.resume
  Row(
    Modifier
      .focusProperties { enter = { if (it == FocusDirection.Up) play else FocusRequester.Default } }
      .focusGroup(),
    horizontalArrangement = Arrangement.spacedBy(Spacing.s),
  ) {
    PillButton(
      if (resume != null) "Resume" else "Play",
      onClick = { shell.play.onPlay(card.id, resume?.versionId ?: detail.versions.firstOrNull()?.id) },
      icon = MyraIcons.play,
      modifier = Modifier.focusRequester(play).remembersFocus(memory, "btn:play").testTag("btn:play"),
    )
    if (detail.versions.size > 1) {
      PillButton("Versions", {
        shell.showMenu(
          MenuSpec("Versions", card.title, detail.versions.map { version ->
            MenuItem(version.label, detail = version.detail) {
              shell.close(false, scope)
              shell.play.onPlay(card.id, version.id)
            }
          })
        )
      }, Modifier.remembersFocus(memory, "btn:versions"), MyraIcons.versions)
    }
    if (detail.hasTrailer) {
      PillButton("Trailer", { shell.play.onTrailer(card.id) }, Modifier.remembersFocus(memory, "btn:trailer"), MyraIcons.trailer)
    }
    PillButton(
      if (card.watchlisted) "In Watchlist" else "Watchlist",
      { scope.launch { shell.source.toggleWatchlist(card.id) } },
      Modifier.remembersFocus(memory, "btn:watchlist"),
      if (card.watchlisted) MyraIcons.bookmarkFilled else MyraIcons.bookmark,
    )
    PillButton(
      if (card.watched) "Watched" else "Mark watched",
      { scope.launch { shell.source.setWatched(card.id, !card.watched) } },
      Modifier.remembersFocus(memory, "btn:watched"),
      MyraIcons.check,
    )
    PillButton(
      "Play in VLC",
      { shell.play.onPlayInVlc(card.id, resume?.versionId ?: detail.versions.firstOrNull()?.id) },
      Modifier.remembersFocus(memory, "btn:vlc"),
      MyraIcons.external,
    )
  }
}
