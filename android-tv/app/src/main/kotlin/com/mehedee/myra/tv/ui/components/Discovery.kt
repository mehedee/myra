package com.mehedee.myra.tv.ui.components

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.mehedee.myra.tv.core.recommend.Thumb
import com.mehedee.myra.tv.ui.model.TitleInsight
import com.mehedee.myra.tv.ui.theme.MyraColors
import com.mehedee.myra.tv.ui.theme.MyraShapes
import com.mehedee.myra.tv.ui.theme.MyraType

val Thumb.label: String get() = when (this) {
  Thumb.DOWN -> "Thumbs down"
  Thumb.UP -> "Thumbs up"
  Thumb.LOVE -> "Love"
}

val Thumb.icon get() = when (this) {
  Thumb.DOWN -> MyraIcons.thumbDown
  Thumb.UP -> MyraIcons.thumbUp
  Thumb.LOVE -> MyraIcons.heart
}

/** Thumbs down, up and love. Pressing the selected one clears it. */
@Composable
fun ThumbButtons(selected: Thumb?, onPick: (Thumb?) -> Unit, modifier: (Thumb) -> Modifier = { Modifier }) {
  Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
    Thumb.entries.forEach { thumb ->
      val on = thumb == selected
      FocusSurface(
        onClick = { onPick(thumb.takeUnless { on }) },
        description = if (on) "${thumb.label}, selected" else thumb.label,
        shape = MyraShapes.pill,
        modifier = modifier(thumb).size(38.dp).testTag("thumb:${thumb.value}"),
        containerColor = if (on) MyraColors.accent else MyraColors.surfaceRaised,
        focusedContainerColor = MyraColors.focusFill,
        contentColor = MyraColors.action,
        focusedContentColor = if (on) MyraColors.accent else MyraColors.ink,
      ) { Icon(thumb.icon, null, Modifier.align(Alignment.Center).size(17.dp)) }
    }
  }
}

/** Match, TMDB rating, certification, year, runtime and genres. */
@Composable
fun FactsLine(insight: TitleInsight, match: Int? = insight.match, modifier: Modifier = Modifier) {
  Row(modifier.testTag("facts"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
    match?.let {
      Text("$it% match", style = MyraType.label, color = MyraColors.success, fontWeight = FontWeight.Bold, maxLines = 1)
    }
    insight.tmdbRating?.let {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.5.dp)) {
        Icon(MyraIcons.star, "TMDB rating", Modifier.size(13.dp), tint = MyraColors.gold)
        Text(it, style = MyraType.label, color = MyraColors.metadata)
      }
    }
    insight.certification?.let {
      Text(
        it, Modifier.border(1.dp, Color(0x80FFFFFF), MyraShapes.badge).padding(horizontal = 5.dp),
        style = MyraType.caption, fontWeight = FontWeight.Bold, maxLines = 1,
      )
    }
    val rest = listOfNotNull(insight.year?.toString(), insight.runtime, insight.genres.take(3).joinToString(", ").ifEmpty { null })
    Text(rest.joinToString("  \u00b7  "), style = MyraType.label, color = MyraColors.metadata, maxLines = 1, overflow = TextOverflow.Ellipsis)
  }
}

/** Tagline, facts, plot and the reason it is suggested. [fallback] is the plot of a title without details. */
@Composable
fun InsightBlock(
  insight: TitleInsight, fallback: String, width: Dp, match: Int? = null, reason: String? = null, plotLines: Int = 3,
  /** Leads the facts line, as the hero's "NOW" does. */
  label: String? = null,
) {
  insight.tagline?.let {
    Text(it, style = MyraType.label, color = MyraColors.text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Spacer(Modifier.height(5.dp))
  }
  Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
    label?.let { Text(it, style = MyraType.section, color = MyraColors.section) }
    FactsLine(insight, match ?: insight.match)
  }
  Spacer(Modifier.height(8.dp))
  Text(
    insight.overview.ifEmpty { fallback }, Modifier.widthIn(max = width), style = MyraType.body, color = MyraColors.body,
    maxLines = plotLines, overflow = TextOverflow.Ellipsis,
  )
  (reason ?: insight.reason)?.let {
    Spacer(Modifier.height(6.dp))
    Text(it, style = MyraType.caption, color = MyraColors.text3, maxLines = 1, overflow = TextOverflow.Ellipsis)
  }
}
