package com.mehedee.myra.tv.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.mehedee.myra.tv.ui.model.Art
import com.mehedee.myra.tv.ui.model.FranchiseStatus
import com.mehedee.myra.tv.ui.model.FranchiseCard
import com.mehedee.myra.tv.ui.model.FranchiseEntry
import com.mehedee.myra.tv.ui.model.FranchiseKind
import com.mehedee.myra.tv.ui.theme.MyraColors
import com.mehedee.myra.tv.ui.theme.MyraShapes
import com.mehedee.myra.tv.ui.theme.MyraType

val FranchiseTileSize = DpSize(188.dp, 106.dp)
val EntryTileSize = DpSize(150.dp, 84.dp)
val EntryTileSmall = DpSize(160.dp, 82.dp)

private val shade = Brush.verticalGradient(.56f to Color.Transparent, 1f to Color(0xD0020711))
private val kindFill = Color(0xE6193857)
private val missingText = Color(0xFF6F7886)
private val missingFill = Color(0xFF171D26)
private val overlay = Color(0xE00B0E14)

/** All of the franchise's titles on the servers were watched. */
val FranchiseCard.complete: Boolean get() = onServer > 0 && watched >= onServer
val FranchiseCard.notStarted: Boolean get() = watched == 0
val FranchiseCard.fraction: Float get() = if (onServer <= 0) 0f else (watched.toFloat() / onServer).coerceIn(0f, 1f)

/** "UNIVERSE" or "SERIES". */
val FranchiseKind.tag: String get() = if (this == FranchiseKind.UNIVERSE) "UNIVERSE" else "SERIES"

fun films(count: Int) = if (count == 1) "1 film" else "$count films"

/** The line under a card: progress, "Not started", or "Complete". */
fun FranchiseCard.caption(): String = when {
  complete -> "Complete · Watch again"
  notStarted -> "Not started · ${films(onServer)}"
  else -> "$watched of $onServer watched"
}

/** The wide card of the Home row and the Franchises page. It lifts when focused, like a poster. */
@Composable
fun FranchiseTile(
  card: FranchiseCard,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  onLongClick: (() -> Unit)? = null,
  onPlayKey: (() -> Unit)? = null,
) {
  var focused by remember { mutableStateOf(false) }
  val size = FranchiseTileSize
  Column(Modifier.width(size.width)) {
    FocusSurface(
      onClick, "${card.name}, ${card.kind.tag.lowercase()}, ${card.caption()}", MyraShapes.card,
      modifier.size(size).onFocusChanged { focused = it.hasFocus },
      onLongClick, onPlayKey,
      focusScale = PosterFocusScale,
    ) {
      CardArt(card.art, size, Modifier.fillMaxSize())
      Box(Modifier.fillMaxSize().background(shade))
      card.languageLabel?.let { Tag(it, Modifier.align(Alignment.TopStart).padding(6.dp), fill = overlay, weight = FontWeight.SemiBold, size = 12) }
      Row(
        Modifier.align(Alignment.TopEnd).padding(6.dp).clip(MyraShapes.badge).background(overlay).padding(horizontal = 6.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        Icon(MyraIcons.movie, null, Modifier.size(11.dp))
        Text(films(card.total), style = MyraType.caption.copy(fontWeight = FontWeight.SemiBold, lineHeight = 14.sp), maxLines = 1)
      }
      Tag(
        card.kind.tag, Modifier.align(Alignment.BottomStart).padding(start = 6.dp, bottom = 16.dp),
        fill = kindFill, color = Color(0xFFBAE0FF), size = 10, spacing = 1,
      )
      if (card.complete) WatchedBadge(Modifier.align(Alignment.TopEnd).padding(top = 30.dp, end = 6.dp))
      if (!card.notStarted && !card.complete) {
        ProgressBar(
          card.fraction, Modifier.align(Alignment.BottomCenter).padding(horizontal = 8.dp, vertical = 7.dp).fillMaxWidth(),
          track = Color(0x61FFFFFF),
        )
      }
    }
    Text(
      card.name, Modifier.padding(top = 9.dp), style = MyraType.poster,
      color = if (focused) Color.White else MyraColors.text2, maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
    Text(
      card.caption(), Modifier.padding(top = 2.dp), style = MyraType.caption,
      color = if (focused) Color(0xFFEBEFF5) else MyraColors.text3, maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
  }
}

/** The last card of the Home row: it opens the whole page. */
@Composable
fun SeeAllTile(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
  val size = FranchiseTileSize
  Column(Modifier.width(size.width)) {
    FocusSurface(
      onClick, label, MyraShapes.card, modifier.size(size),
      containerColor = MyraColors.surface, focusedContainerColor = MyraColors.surfaceRaised,
      focusScale = PosterFocusScale,
    ) {
      Row(Modifier.align(Alignment.Center), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, style = MyraType.episode)
        Icon(MyraIcons.next, null, Modifier.size(13.dp))
      }
    }
  }
}

@Composable
private fun Tag(
  text: String,
  modifier: Modifier = Modifier,
  fill: Color,
  color: Color = Color.Unspecified,
  weight: FontWeight = FontWeight.Bold,
  size: Int = 11,
  spacing: Int = 0,
) {
  Text(
    text, modifier.clip(MyraShapes.badge).background(fill).padding(horizontal = 6.dp, vertical = 2.dp),
    color = color,
    style = MyraType.caption.copy(fontSize = size.sp, fontWeight = weight, lineHeight = (size + 3).sp, letterSpacing = spacing.sp),
    maxLines = 1, overflow = TextOverflow.Clip,
  )
}

/** The line under an entry tile: "2013 · Next · 2h 10m". */
fun FranchiseEntry.caption(next: Boolean): String = listOfNotNull(
  year?.toString(),
  when {
    status == FranchiseStatus.WATCHED -> "Watched"
    status == FranchiseStatus.NOT_ON_SERVERS -> "Not on your servers"
    status == FranchiseStatus.UPCOMING -> "Upcoming"
    status == FranchiseStatus.IN_PROGRESS -> if (next) "Next · In progress" else "In progress"
    next -> listOfNotNull("Next", card?.lengthLabel).joinToString(" · ")
    else -> "Not watched"
  },
).joinToString(" · ")

val FranchiseEntry.greyed: Boolean get() = status == FranchiseStatus.NOT_ON_SERVERS || status == FranchiseStatus.UPCOMING

/**
 * One film or series of a franchise: its number, a tick when watched, a bar when part-way, and a NEXT
 * tag. A film that is not on the servers, or not out yet, is grey with a lock.
 */
@Composable
fun EntryTile(
  entry: FranchiseEntry,
  number: Int,
  next: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  size: DpSize = EntryTileSize,
  onLongClick: (() -> Unit)? = null,
  onPlayKey: (() -> Unit)? = null,
) {
  var focused by remember { mutableStateOf(false) }
  val greyed = entry.greyed
  val caption = entry.caption(next)
  Column(Modifier.width(size.width)) {
    FocusSurface(
      onClick, "${entry.title}, number $number, $caption", MyraShapes.card,
      modifier.size(size).onFocusChanged { focused = it.hasFocus },
      onLongClick, onPlayKey,
      focusScale = PosterFocusScale,
    ) {
      if (greyed) {
        Box(
          Modifier.fillMaxSize().background(missingFill).drawBehind {
            val width = 1.5.dp.toPx()
            drawRoundRect(
              Color(0x30FFFFFF), topLeft = androidx.compose.ui.geometry.Offset(width / 2, width / 2),
              size = androidx.compose.ui.geometry.Size(this.size.width - width, this.size.height - width),
              cornerRadius = CornerRadius(10.dp.toPx()),
              style = Stroke(width, pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f))),
            )
          },
          contentAlignment = Alignment.Center,
        ) { Icon(MyraIcons.lock, null, Modifier.size(22.dp), tint = missingText) }
      } else {
        val art = entry.card?.tile ?: entry.card?.backdrop ?: Art(startColor = 0xFF1E5F74, endColor = 0xFF0B1F2A)
        CardArt(art, size, Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(shade))
      }
      Text(
        number.toString(),
        Modifier.align(Alignment.TopStart).padding(6.dp).clip(MyraShapes.pill).background(overlay)
          .size(width = if (number > 9) 26.dp else 20.dp, height = 20.dp),
        style = MyraType.caption.copy(fontWeight = FontWeight.Bold, lineHeight = 20.sp), textAlign = TextAlign.Center, maxLines = 1,
      )
      if (entry.status == FranchiseStatus.WATCHED) WatchedBadge(Modifier.align(Alignment.TopEnd).padding(6.dp))
      if (entry.isSeries) {
        Tag("SERIES", Modifier.align(Alignment.BottomEnd).padding(end = 6.dp, bottom = 16.dp), fill = kindFill, color = Color(0xFFBAE0FF), size = 10, spacing = 1)
      }
      if (next) {
        Tag("NEXT", Modifier.align(Alignment.BottomStart).padding(start = 6.dp, bottom = 8.dp), fill = MyraColors.accent, color = Color.White, spacing = 1)
      }
      entry.progress?.takeIf { entry.status == FranchiseStatus.IN_PROGRESS || (entry.isSeries && it > 0f && it < 1f) }?.let {
        ProgressBar(
          it, Modifier.align(Alignment.BottomCenter).padding(horizontal = 8.dp, vertical = 7.dp).fillMaxWidth(),
          track = Color(0x61FFFFFF),
        )
      }
    }
    Text(
      entry.title, Modifier.padding(top = 9.dp), style = MyraType.poster,
      color = when {
        greyed -> missingText
        focused -> Color.White
        else -> MyraColors.text2
      },
      maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
    Text(
      caption, Modifier.padding(top = 2.dp), style = MyraType.caption,
      color = if (greyed) missingText else if (focused) Color(0xFFEBEFF5) else MyraColors.text3,
      maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
  }
}
