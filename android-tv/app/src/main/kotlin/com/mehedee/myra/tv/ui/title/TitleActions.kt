package com.mehedee.myra.tv.ui.title

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.mehedee.myra.tv.core.recommend.Thumb
import com.mehedee.myra.tv.ui.components.FocusSurface
import com.mehedee.myra.tv.ui.components.MyraIcons
import com.mehedee.myra.tv.ui.components.ThumbButtons
import com.mehedee.myra.tv.ui.components.label
import com.mehedee.myra.tv.ui.model.MatchFixer
import com.mehedee.myra.tv.ui.model.RatingWriter
import com.mehedee.myra.tv.ui.model.TitleChoices
import com.mehedee.myra.tv.ui.model.TitleDetail
import com.mehedee.myra.tv.ui.shell.MenuItem
import com.mehedee.myra.tv.ui.shell.MenuSpec
import com.mehedee.myra.tv.ui.shell.Shell
import com.mehedee.myra.tv.ui.theme.MyraColors
import com.mehedee.myra.tv.ui.theme.MyraShapes
import com.mehedee.myra.tv.ui.theme.MyraType
import kotlinx.coroutines.launch

/** "Love · 4 of 5 stars"; null when the viewer has not rated the title. */
internal fun ratingText(thumb: Thumb?, stars: Int): String? =
  listOfNotNull(thumb?.label, "$stars of 5 stars".takeIf { stars > 0 }).joinToString(" · ").ifEmpty { null }

/** Thumbs and stars in one panel. It stays open, so that both can be given. Pressing the chosen one clears it. */
internal fun ratePanel(shell: Shell, detail: TitleDetail, parent: MenuSpec? = null): MenuSpec {
  val card = detail.card
  val writer = shell.source as? RatingWriter
  return MenuSpec("Your rating", card.title, emptyList(), parent = parent, leftCloses = false, body = { first ->
    val scope = rememberCoroutineScope()
    val insight by shell.source.insight(card.id).collectAsStateWithLifecycle(null)
    val now by shell.source.title(card.id).collectAsStateWithLifecycle(detail)
    val stars = now?.userStars ?: 0
    ThumbButtons(insight?.thumb, { thumb -> scope.launch { shell.source.setThumb(card.id, thumb) } }) {
      if (it == Thumb.UP) Modifier.focusRequester(first) else Modifier
    }
    if (writer != null) {
      Spacer(Modifier.height(14.dp))
      Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        for (star in 1..5) FocusSurface(
          { scope.launch { writer.setRating(card.id, if (star == stars) 0 else star) } },
          "$star of 5 stars" + if (star == stars) ", selected" else "", MyraShapes.card,
          Modifier.size(38.dp).testTag("star:$star"),
          containerColor = MyraColors.surfaceRaised, focusedContainerColor = MyraColors.focusFill, focusedContentColor = MyraColors.ink,
        ) {
          val on = star <= stars
          Icon(if (on) MyraIcons.star else MyraIcons.emptyStar, null, Modifier.align(Alignment.Center).size(17.dp), tint = if (on) MyraColors.gold else MyraColors.text3)
        }
      }
    }
    Text(
      ratingText(insight?.thumb, stars) ?: "Not rated", Modifier.padding(top = 14.dp).testTag("rate:now"),
      style = MyraType.label, color = MyraColors.text2, maxLines = 1,
    )
  })
}

/** Opens the note for writing, or for reading where it cannot be changed. Null without either. */
internal fun noteItem(shell: Shell, detail: TitleDetail, close: () -> Unit): MenuItem? {
  val editable = shell.source is TitleChoices
  if (!editable && !detail.hasNote) return null
  return MenuItem("Private note", MyraIcons.note, detail.note?.lineSequence()?.first() ?: if (detail.hasNote) "Written" else "None") {
    if (editable) {
      shell.menu = null
      shell.note = detail
    } else shell.showMenu(MenuSpec("Private note", detail.note ?: "View this note on your Mac.", listOf(MenuItem("Close", onSelect = close))))
  }
}

/** Null where a wrong match cannot be corrected. */
internal fun fixItem(shell: Shell, detail: TitleDetail): MenuItem? =
  MenuItem("Fix match", MyraIcons.info, listOfNotNull(detail.card.title, detail.card.year?.toString()).joinToString(", ")) {
    shell.menu = null
    shell.fix = detail.card
  }.takeIf { shell.source is MatchFixer }
