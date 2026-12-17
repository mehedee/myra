package com.mehedee.myra.tv.ui.components

import androidx.compose.foundation.background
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.mehedee.myra.tv.ui.theme.MyraColors
import com.mehedee.myra.tv.ui.theme.MyraShapes
import com.mehedee.myra.tv.ui.theme.MyraType
import com.mehedee.myra.tv.ui.theme.Spacing

private val idleButton = Color(0x26FFFFFF)

@Composable
fun PillButton(
  text: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  icon: ImageVector? = null,
) {
  FocusSurface(
    onClick = onClick,
    description = text,
    shape = MyraShapes.pill,
    modifier = modifier.height(40.dp),
    containerColor = idleButton,
    focusedContainerColor = MyraColors.text,
    contentColor = MyraColors.text,
    focusedContentColor = MyraColors.bg,
  ) {
    Row(
      Modifier.align(Alignment.Center).padding(horizontal = 14.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      if (icon != null) Icon(icon, null, Modifier.size(18.dp))
      Text(text, style = MyraType.label, maxLines = 1)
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
) {
  FocusSurface(
    onClick = onClick,
    description = if (selected) "$text, selected" else text,
    shape = MyraShapes.pill,
    modifier = modifier.height(36.dp),
    // A tint of accent, not solid accent, keeps the label above 4.5:1.
    containerColor = if (selected) MyraColors.accent.copy(alpha = 0.38f) else idleButton,
    focusedContainerColor = MyraColors.text,
    focusedContentColor = MyraColors.bg,
  ) {
    Row(
      Modifier.align(Alignment.Center).padding(horizontal = 16.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(Spacing.s),
    ) {
      leading?.invoke()
      Text(text, style = MyraType.label, maxLines = 1)
    }
  }
}

/** Year · length · rating, then quality as a small badge. */
@Composable
fun MetadataLine(parts: List<String>, modifier: Modifier = Modifier, quality: String? = null) {
  Row(modifier, verticalAlignment = Alignment.CenterVertically) {
    Text(parts.joinToString("  ·  "), style = MyraType.label, color = MyraColors.text2, maxLines = 1)
    if (quality != null) {
      Spacer(Modifier.width(Spacing.m))
      Box(Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(4.dp)).background(idleButton)) {
        Text(quality, Modifier.padding(horizontal = 6.dp, vertical = 1.dp), style = MyraType.caption)
      }
    }
  }
}

@Composable
fun ProgressBar(progress: Float, modifier: Modifier = Modifier, height: Int = 4) {
  Spacer(
    modifier.height(height.dp).drawBehind {
      val radius = CornerRadius(size.height / 2)
      drawRoundRect(Color(0x55FFFFFF), cornerRadius = radius)
      drawRoundRect(
        MyraColors.accent,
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
