@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.mehedee.myra.tv.ui.title

import androidx.compose.foundation.focusGroup
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import kotlinx.coroutines.flow.flowOf
import com.mehedee.myra.tv.ui.components.EntryTile
import com.mehedee.myra.tv.ui.components.EntryTileSmall
import com.mehedee.myra.tv.ui.components.greyed
import com.mehedee.myra.tv.ui.franchise.openEntry
import com.mehedee.myra.tv.ui.franchise.playEntry
import com.mehedee.myra.tv.ui.model.FranchiseLink
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.width
import androidx.compose.ui.text.font.FontWeight
import com.mehedee.myra.tv.ui.components.ReturnLabel
import com.mehedee.myra.tv.ui.components.FocusSurface
import com.mehedee.myra.tv.ui.theme.MyraShapes
import com.mehedee.myra.tv.ui.model.LibraryPages
import com.mehedee.myra.tv.ui.model.MatchFixer
import com.mehedee.myra.tv.ui.pages.addToCollection
import com.mehedee.myra.tv.ui.model.RatingWriter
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
import com.mehedee.myra.tv.ui.components.HeroBackdrop
import com.mehedee.myra.tv.ui.components.ErrorState
import com.mehedee.myra.tv.ui.components.MetadataLine
import com.mehedee.myra.tv.ui.components.MyraIcons
import com.mehedee.myra.tv.ui.components.PageSkeleton
import com.mehedee.myra.tv.ui.components.PillButton
import com.mehedee.myra.tv.ui.components.LandscapeTile
import com.mehedee.myra.tv.ui.model.LanguageInfo
import com.mehedee.myra.tv.ui.model.TitleChoices
import com.mehedee.myra.tv.ui.model.TitleDetail
import com.mehedee.myra.tv.ui.shell.FocusMemory
import com.mehedee.myra.tv.ui.shell.LocalShell
import com.mehedee.myra.tv.ui.shell.Shell
import kotlinx.coroutines.CoroutineScope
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
import com.mehedee.myra.tv.ui.components.ThumbButtons
import com.mehedee.myra.tv.ui.components.FactsLine
import com.mehedee.myra.tv.ui.shell.PageIcons

@Composable
fun TitleScreen(titleId: String, showSimilar: Boolean, from: String = "Home") {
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
        Content(detail, showSimilar, from)
      }
    }
  }
}

@Composable
private fun Content(detail: TitleDetail, showSimilar: Boolean, from: String) {
  val card = detail.card
  val similar = detail.moreLikeThis
  val memory = rememberFocusMemory(
    if (showSimilar && similar.isNotEmpty()) "more:${similar.first().id}" else "btn:play"
  )
  val shell = LocalShell.current
  val scope = rememberCoroutineScope()
  val play = remember { FocusRequester() }
  val row = rememberFocusMemory("more:${similar.firstOrNull()?.id}")
  // The franchise this title is part of: a link under the metadata line, and a row of what comes next.
  val links by remember(card.id) { shell.source.titleFranchises(card.id) }.collectAsStateWithLifecycle(emptyList())
  val link = links.firstOrNull()
  val insight by remember(card.id) { shell.source.insight(card.id) }.collectAsStateWithLifecycle(null)
  val franchise by remember(link?.franchiseId) { link?.let { shell.source.franchise(it.franchiseId) } ?: flowOf(null) }
    .collectAsStateWithLifecycle(null)
  val following = remember(franchise, card.id, link) {
    val entries = franchise?.entries.orEmpty()
    val at = entries.indexOfFirst { it.titleId == card.id }
    val after = if (at >= 0) entries.drop(at + 1) else entries.filter { (it.position) > (link?.position ?: Int.MAX_VALUE) }
    after.take(NEXT_IN_FRANCHISE)
  }
  val nextRow = rememberFocusMemory("next:${following.firstOrNull()?.tmdbId}")

  Box(Modifier.fillMaxSize()) {
    HeroBackdrop(card.backdrop)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 34.dp)) {
      Column(Modifier.padding(horizontal = 52.dp)) {
        ReturnLabel(from)
        Spacer(Modifier.height(29.dp))
        Text(detail.genres.joinToString(" · ").uppercase(), style = MyraType.section, color = MyraColors.section)
        Spacer(Modifier.height(7.dp))
        Text(
          card.title, Modifier.widthIn(max = 660.dp),
          style = if (card.title.length > 26) MyraType.compact else MyraType.display,
          maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(9.dp))
        // What the facts line below says is not said here too.
        MetadataLine(
          listOfNotNull(
            card.year?.toString().takeIf { insight?.year == null }, card.lengthLabel.takeIf { insight?.runtime == null },
            card.language, card.rating.takeIf { insight?.certification == null },
          ),
          quality = card.quality, score = card.score.takeIf { insight?.tmdbRating == null },
          badges = listOfNotNull(card.languages?.tag),
        )
        insight?.let {
          Spacer(Modifier.height(8.dp))
          it.tagline?.let { line ->
            Text(line, style = MyraType.label, color = MyraColors.text2, maxLines = 1)
            Spacer(Modifier.height(5.dp))
          }
          FactsLine(it.copy(genres = emptyList()))
          it.reason?.let { why -> Text(why, Modifier.padding(top = 4.dp), style = MyraType.caption, color = MyraColors.text3) }
          if (it.directors.isNotEmpty()) {
            Text("Directed by ${it.directors.joinToString(", ")}", Modifier.padding(top = 4.dp), style = MyraType.label, color = MyraColors.text2)
          }
        }
        if (link != null) {
          Spacer(Modifier.height(10.dp))
          FranchiseLinkRow(link, links.drop(1), onOpen = { shell.openFranchise(link.franchiseId, card.id) }, play, memory)
        }
        Spacer(Modifier.height(14.dp))
        Text(
          detail.description ?: card.synopsis, Modifier.widthIn(max = 344.dp),
          style = MyraType.body, color = MyraColors.body, maxLines = 6, overflow = TextOverflow.Ellipsis,
        )
        card.languages?.takeIf { it.audio.isNotEmpty() || it.subtitles.isNotEmpty() }?.let {
          Spacer(Modifier.height(14.dp))
          LanguageLine(it)
        }
        Spacer(Modifier.height(14.dp))
        val cast = insight?.cast?.takeIf { it.isNotEmpty() } ?: detail.cast
        if (cast.isNotEmpty()) {
          Row {
            Text("With   ", style = MyraType.label, color = MyraColors.text2)
            Text(
              cast.joinToString(", "), Modifier.widthIn(max = 700.dp), style = MyraType.action,
              color = MyraColors.text2, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
          }
        }
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
          Rating(detail, memory)
          Spacer(Modifier.width(14.dp))
          ThumbButtons(insight?.thumb, { thumb -> scope.launch { shell.source.setThumb(card.id, thumb) } }) {
            Modifier.remembersFocus(memory, "thumb:${it.value}")
          }
        }
      }
      Spacer(Modifier.height(18.dp))
      Buttons(detail, memory, play)
      if (link != null && following.isNotEmpty()) {
        Spacer(Modifier.height(11.dp))
        Text("Next in ${link.name}", Modifier.padding(start = 52.dp), style = MyraType.title, maxLines = 1)
        Pivot(54.dp) {
          LazyRow(
            Modifier
              .fillMaxWidth()
              .testTag("franchise:next")
              .focusProperties {
                enter = { if (it == FocusDirection.Down) nextRow.entry else FocusRequester.Default }
                exit = {
                  when (it) {
                    FocusDirection.Up -> play
                    FocusDirection.Left, FocusDirection.Right -> FocusRequester.Cancel
                    else -> FocusRequester.Default
                  }
                }
              }
              .focusGroup(),
            contentPadding = PaddingValues(start = 54.dp, end = 54.dp, top = 12.dp, bottom = if (similar.isEmpty()) Layout.safeY else 0.dp),
            horizontalArrangement = Arrangement.spacedBy(13.dp),
          ) {
            items(following, key = { it.tmdbId }) { entry ->
              val key = "next:${entry.tmdbId}"
              EntryTile(
                entry, entry.position, next = false, size = EntryTileSmall,
                onClick = { shell.openEntry(entry, link.name, scope) },
                modifier = Modifier.remembersFocus(memory, key).remembersFocus(nextRow, key).testTag(key),
                onLongClick = entry.card?.let { c -> { shell.showCardMenu(c) } },
                onPlayKey = { if (!entry.greyed) shell.playEntry(entry) },
              )
            }
          }
        }
      }
      if (similar.isEmpty()) return@Column
      Spacer(Modifier.height(11.dp))
      Text("More like this", Modifier.padding(start = 52.dp), style = MyraType.title)
      Pivot(54.dp) {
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
          contentPadding = PaddingValues(start = 54.dp, end = 54.dp, top = 6.dp, bottom = Layout.safeY),
          horizontalArrangement = Arrangement.spacedBy(13.dp),
        ) {
          items(similar, key = { it.id }) { other ->
            val key = "more:${other.id}"
            LandscapeTile(
              other, similar = true,
              onClick = { shell.open(other, "More like this") },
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

private const val NEXT_IN_FRANCHISE = 8

/**
 * "Part of Orbital Universe · #23", a link to the franchise page, and the other franchises of the title.
 * Down moves focus to [below], the first control under the row. A film page and a series page share it.
 */
@Composable
internal fun FranchiseLinkRow(
  link: FranchiseLink,
  others: List<FranchiseLink>,
  onOpen: () -> Unit,
  below: FocusRequester,
  memory: FocusMemory,
) {
  Row(Modifier.padding(start = 1.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
    FocusSurface(
      onOpen, "Part of ${link.name}${link.position?.let { ", number $it" }.orEmpty()}", MyraShapes.pill,
      Modifier.height(34.dp)
        .focusProperties { down = below }
        .remembersFocus(memory, "franchise:link").testTag("franchise:link"),
      containerColor = MyraColors.surfaceRaised, focusedContainerColor = MyraColors.focusFill,
      contentColor = MyraColors.action, focusedContentColor = MyraColors.ink,
    ) {
      Row(
        Modifier.align(Alignment.Center).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp),
      ) {
        Icon(MyraIcons.franchise, null, Modifier.size(14.dp))
        Text(listOfNotNull("Part of ${link.name}", link.position?.let { "#$it" }).joinToString(" · "), style = MyraType.action, maxLines = 1)
      }
    }
    if (others.isNotEmpty()) {
      Text("Also in: ${others.joinToString(", ") { it.name }}", style = MyraType.caption, color = MyraColors.text3, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
  }
}

/** Audio and subtitle languages, and which of them play by themselves. */
@Composable
internal fun LanguageLine(languages: LanguageInfo, modifier: Modifier = Modifier) {
  Row(
    modifier.testTag("languages"),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(7.dp),
  ) {
    if (languages.audio.isNotEmpty()) {
      Icon(MyraIcons.audio, "Audio", Modifier.size(15.dp), tint = MyraColors.text2)
      Text(languages.audio.joinToString(" · "), style = MyraType.label, color = MyraColors.metadata, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
    if (languages.subtitles.isNotEmpty()) {
      Spacer(Modifier.width(3.dp))
      Icon(MyraIcons.subtitles, "Subtitles", Modifier.size(15.dp), tint = MyraColors.text2)
      Text(languages.subtitles.joinToString(" · "), style = MyraType.label, color = MyraColors.metadata, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
    languages.plays?.let {
      Spacer(Modifier.width(3.dp))
      Text(it, style = MyraType.label, color = MyraColors.text2, maxLines = 1)
    }
  }
}

@Composable
internal fun Rating(
  detail: TitleDetail, memory: FocusMemory, modifier: Modifier = Modifier,
  /** Only the stars, for a page with little room. */
  compact: Boolean = false,
) {
  val shell = LocalShell.current
  val scope = rememberCoroutineScope()
  val stars = detail.userStars
  val writer = shell.source as? RatingWriter
  fun close() = shell.close(false, scope)
  Row(modifier.padding(start = 1.dp).focusGroup(), verticalAlignment = Alignment.CenterVertically) {
    FocusSurface(
      onClick = {
        val items = if (writer != null) (5 downTo 0).map { rating ->
          MenuItem(if (rating == 0) "Clear rating" else "$rating / 5", MyraIcons.star) {
            scope.launch {
              writer.setRating(detail.card.id, rating)
              close()
            }
          }
        } else listOf(MenuItem("Close") { close() })
        shell.showMenu(MenuSpec("Your rating", if (stars == 0) "Not rated" else "$stars / 5", items))
      },
      description = if (stars == 0) "Your rating, not rated" else "Your rating: $stars of 5 stars",
      shape = MyraShapes.option,
      modifier = Modifier.remembersFocus(memory, "rating").testTag("rating"),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        if (!compact) {
          Text("Your rating", style = MyraType.label, color = MyraColors.text2)
          Spacer(Modifier.width(14.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(3.5.dp)) {
          repeat(5) {
            Icon(if (it < stars) MyraIcons.star else MyraIcons.emptyStar, null, Modifier.size(15.dp), tint = MyraColors.gold)
          }
        }
      }
    }
    val editable = shell.source is TitleChoices
    if (!compact && (detail.hasNote || editable)) {
      Spacer(Modifier.width(14.dp))
      FocusSurface(
        onClick = {
          if (editable) shell.note = detail
          else shell.showMenu(MenuSpec("Private note", detail.note ?: "View this note on your Mac.", listOf(MenuItem("Close") { close() })))
        },
        description = if (detail.hasNote) "Private note" else "Add a note", shape = MyraShapes.option,
        modifier = Modifier.remembersFocus(memory, "note").testTag("note"),
      ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Icon(MyraIcons.note, null, Modifier.size(14.dp), tint = MyraColors.text2)
          Text(if (detail.hasNote) "Private note" else "Add a note", Modifier.padding(start = 5.dp), style = MyraType.label, color = MyraColors.text2)
        }
      }
    }
  }
}

/** "Always play in": the resolution this title plays in from now on. Null with one resolution. */
internal fun qualityItem(shell: Shell, detail: TitleDetail, scope: CoroutineScope, parent: () -> MenuSpec): MenuItem? {
  val choices = shell.source as? TitleChoices ?: return null
  if (detail.qualities.size < 2) return null
  fun name(quality: String?) = when (quality) { null -> "Best available"; "2160p" -> "4K"; else -> quality }
  return MenuItem("Always play in", MyraIcons.check, name(detail.savedQuality)) {
    val options = listOf(null) + detail.qualities
    shell.showMenu(MenuSpec(
      "Always play in", detail.card.title, parent = parent(), initialIndex = options.indexOf(detail.savedQuality).coerceAtLeast(0),
      items = options.map { quality ->
        MenuItem(name(quality), MyraIcons.check.takeIf { quality == detail.savedQuality }) {
          scope.launch {
            choices.setQuality(detail.card.id, quality)
            shell.close(false, scope)
          }
        }
      },
    ))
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
      .padding(horizontal = Layout.safeX)
      .horizontalScroll(rememberScrollState())
      .padding(6.dp)
      // The remote lands on Play; a restore after a panel closes goes back to its own button.
      .focusProperties { enter = { if (it == FocusDirection.Enter) FocusRequester.Default else play } }
      .focusGroup(),
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    PillButton(
      if (resume != null) "Resume" else "Play",
      onClick = { shell.play.onPlay(card.id, resume?.versionId ?: detail.versions.firstOrNull()?.id) },
      icon = MyraIcons.play,
      modifier = Modifier.focusRequester(play).remembersFocus(memory, "btn:play").testTag("btn:play"),
    )
    if (detail.versions.size > 1) {
      PillButton("Versions · ${detail.versions.size}", {
        lateinit var menu: MenuSpec
        menu = MenuSpec("Versions", card.title, detail.versions.map { version ->
          MenuItem(version.label, detail = version.detail) {
            shell.close(false, scope)
            shell.play.onPlay(card.id, version.id)
          }
        } + listOfNotNull(qualityItem(shell, detail, scope) { menu }))
        shell.showMenu(menu)
      }, Modifier.remembersFocus(memory, "btn:versions"), MyraIcons.versions)
    }
    if (detail.hasTrailer) {
      PillButton("Trailer", { shell.play.onTrailer(card.id) }, Modifier.remembersFocus(memory, "btn:trailer"), MyraIcons.trailer)
    }
    PillButton(
      if (card.watchlisted) "In Watchlist" else "Watchlist",
      { scope.launch { shell.source.toggleWatchlist(card.id) } },
      Modifier.remembersFocus(memory, "btn:watchlist"),
      if (card.watchlisted) MyraIcons.bookmarkFilled else MyraIcons.plus,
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
    if (shell.source is MatchFixer) {
      PillButton("Fix match", { shell.fix = card }, Modifier.remembersFocus(memory, "btn:fix").testTag("btn:fix"), MyraIcons.info)
    }
    (shell.source as? LibraryPages)?.let { pages ->
      PillButton(
        "Add to collection", { addToCollection(shell, pages.collections, card.id, card.title, scope) },
        Modifier.remembersFocus(memory, "btn:collection").testTag("btn:collection"), PageIcons.collection,
      )
    }
  }
}
