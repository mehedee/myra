package com.mehedee.myra.tv.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.mehedee.myra.tv.ui.theme.LocalPlane
import com.mehedee.myra.tv.ui.theme.MyraColors
import com.mehedee.myra.tv.ui.theme.MyraShapes
import com.mehedee.myra.tv.ui.theme.MyraType
import com.mehedee.myra.tv.ui.theme.PlaneColour
import com.mehedee.myra.tv.ui.theme.Quiet
import com.mehedee.myra.tv.ui.theme.Spacing

/**
 * A button: a rounded rectangle, white at 11 %, or 42 dp high and white at 16 % on a hero's plane. The
 * [prominent] one is white, with the plane's colour as ink.
 */
@Composable
fun PillButton(
  text: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  icon: ImageVector? = null,
  prominent: Boolean = false,
  onLongClick: (() -> Unit)? = null,
) {
  val plane = LocalPlane.current
  val ink = plane?.value ?: MyraColors.ink
  FocusSurface(
    onClick = onClick,
    description = text,
    shape = MyraShapes.card,
    modifier = modifier.height(if (plane != null) 42.dp else 38.dp),
    onLongClick = onLongClick,
    containerColor = when {
      prominent -> Color.White
      plane != null -> Color.White.copy(alpha = PlaneColour.BUTTON)
      else -> MyraColors.surfaceRaised
    },
    focusedContainerColor = MyraColors.focusFill,
    contentColor = if (prominent) ink else Color.White,
    focusedContentColor = ink,
  ) {
    Row(
      Modifier.align(Alignment.Center).padding(horizontal = if (icon == null) 17.dp else 14.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
      if (icon != null) Icon(icon, null, Modifier.size(15.dp))
      Text(text, style = MyraType.action, maxLines = 1)
    }
  }
}

/** Filter or mood chip. [leading] draws a small element before the label (season progress ring). */
@Composable
fun Chip(
  text: String,
  selected: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  leading: (@Composable () -> Unit)? = null,
  /** Draws an arrow after the label: OK opens a list. */
  opens: Boolean = false,
) {
  FocusSurface(
    onClick = onClick,
    description = if (selected) "$text, selected" else text,
    shape = MyraShapes.pill,
    modifier = modifier.height(if (leading == null) 33.dp else 36.dp),
    containerColor = if (selected) MyraColors.selected else MyraColors.surfaceRaised,
    contentColor = MyraColors.text,
    focusedContainerColor = MyraColors.focusFill,
    focusedContentColor = MyraColors.ink,
  ) {
    Row(
      Modifier.align(Alignment.Center).padding(horizontal = 10.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(Spacing.s),
    ) {
      leading?.invoke()
      Text(text, style = MyraType.action, maxLines = 1)
      if (opens) Icon(MyraIcons.next, null, Modifier.size(10.dp).rotate(90f))
    }
  }
}

@Composable
fun MetadataLine(
  parts: List<String>,
  modifier: Modifier = Modifier,
  quality: String? = null,
  score: String? = null,
  /** More badges after [quality], for example "Dual audio". */
  badges: List<String> = emptyList(),
) {
  Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
    val fields = parts.filter { it.isNotBlank() }
    if (score != null) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.5.dp)) {
        Icon(MyraIcons.star, "Rating", Modifier.size(13.dp), tint = MyraColors.gold)
        Text(score, style = MyraType.label)
      }
    }
    fields.forEachIndexed { index, value ->
      if (index > 0 || score != null) Dot()
      Text(value, style = MyraType.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    val tags = listOfNotNull(quality) + badges
    if (tags.isNotEmpty()) {
      if (fields.isNotEmpty() || score != null) Dot()
      Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        tags.forEach { tag ->
          Text(
            tag, Modifier.border(1.dp, Color.White.copy(alpha = .5f), MyraShapes.badge).padding(horizontal = 5.dp),
            style = MyraType.caption, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, maxLines = 1,
          )
        }
      }
    }
  }
}

@Composable
private fun Dot() = Spacer(Modifier.size(2.5.dp).background(Quiet.text3, MyraShapes.pill))

@Composable
fun ReturnLabel(source: String, modifier: Modifier = Modifier) {
  Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
    Icon(MyraIcons.back, null, Modifier.size(16.dp), tint = Quiet.text2)
    Text(source, style = MyraType.label, color = Quiet.text2, maxLines = 1)
  }
}

@Composable
fun ProgressBar(progress: Float, modifier: Modifier = Modifier, height: Int = 4, track: Color = MyraColors.track) {
  // On a plane of any colour the progress is white, as on the Mac.
  val done = if (LocalPlane.current != null) Color.White else MyraColors.accent
  Spacer(
    modifier.height(height.dp).drawBehind {
      val radius = CornerRadius(size.height / 2)
      drawRoundRect(track, cornerRadius = radius)
      drawRoundRect(
        done,
        size = Size(size.width * progress.coerceIn(0f, 1f), size.height),
        cornerRadius = radius,
      )
    }
  )
}

@Composable
fun SkeletonBlock(modifier: Modifier) {
  Box(modifier.clip(MyraShapes.card).background(MyraColors.surfaceRaised))
}
