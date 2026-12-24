@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.mehedee.myra.tv.ui.components

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import com.mehedee.myra.tv.ui.model.TitleCard
import com.mehedee.myra.tv.ui.model.TitleInsight
import com.mehedee.myra.tv.ui.theme.LocalPlane
import com.mehedee.myra.tv.ui.theme.MyraType
import com.mehedee.myra.tv.ui.theme.Quiet
import kotlin.math.ceil

/** Text on a hero ends before the diagonal, which starts at 422 dp. */
val HeroText = 330.dp

private const val PLAIN = " .,:;'!&"

/** A title on a plane: as large as fits [width] in [lines] lines, never with a word cut in two. */
@Composable
fun PlaneTitle(title: String, width: Dp = HeroText, large: TextStyle = MyraType.display, lines: Int = 2) {
  val measurer = rememberTextMeasurer()
  val density = LocalDensity.current
  val style = remember(title, width, large, lines) {
    val available = with(density) { width.roundToPx() }
    fun fits(style: TextStyle): Boolean {
      val whole = measurer.measure(title, style, maxLines = lines, constraints = Constraints(maxWidth = available))
      // In plain words, the text itself knows its longest one. Other titles also break inside of a word.
      val widest = if (title.all { it.isLetterOrDigit() && it < '\u0250' || it in PLAIN }) ceil(whole.multiParagraph.minIntrinsicWidth).toInt()
      else title.split(' ').maxOf { measurer.measure(it, style, softWrap = false).size.width }
      return widest <= available && !whole.hasVisualOverflow
    }
    listOf(large, MyraType.headline).firstOrNull(::fits) ?: MyraType.compact
  }
  Text(
    title, Modifier.widthIn(max = width), style = style,
    maxLines = if (style == MyraType.compact) lines + 1 else lines, overflow = TextOverflow.Ellipsis,
  )
}

/**
 * What a hero says: a plain [line], the title, one facts line, one [reason] or the progress, then
 * [buttons] and when it ends. Nothing more, so that it is read in one glance.
 */
@Composable
fun HeroContent(
  line: String,
  card: TitleCard,
  insight: TitleInsight?,
  reason: String?,
  modifier: Modifier = Modifier,
  buttons: @Composable () -> Unit,
) {
  val resume = card.resume
  Column(modifier) {
    Text(line, style = MyraType.menu, maxLines = 1)
    Spacer(Modifier.height(6.dp))
    Box(Modifier.testTag("hero:title").semantics(mergeDescendants = true) {}) { PlaneTitle(card.title) }
    Spacer(Modifier.height(6.dp))
    val episode = resume?.episodeLabel
    if (episode != null) {
      Text(
        listOfNotNull(episode, resume.episodeTitle).joinToString(" · "), Modifier.widthIn(max = HeroText),
        style = MyraType.menu, maxLines = 1, overflow = TextOverflow.Ellipsis,
      )
    } else {
      val match = card.match ?: insight?.match
      MetadataLine(
        listOfNotNull((insight?.year ?: card.year)?.toString(), card.genre ?: insight?.genres?.firstOrNull(), match?.let { "$it% match" }),
        Modifier.testTag("facts"), score = insight?.tmdbRating ?: card.score,
      )
    }
    if (resume != null) {
      Spacer(Modifier.height(14.dp))
      ProgressBar(resume.progress, Modifier.width(250.dp))
    } else reason?.let {
      Text(
        it, Modifier.padding(top = 5.dp).widthIn(max = HeroText).testTag("hero:reason"), style = MyraType.detail,
        color = Quiet.text2, maxLines = 1, overflow = TextOverflow.Ellipsis,
      )
    }
    Spacer(Modifier.height(18.dp))
    buttons()
    val minutes = resume?.remainingMinutes ?: card.minutes
    if (minutes != null && minutes > 0) {
      EndsAt(minutes, left = resume != null, Modifier.padding(top = 11.dp))
    }
  }
}

/** The buttons of a hero, at most three. Up from below lands on [first]; Left from the row opens [left]. */
@Composable
fun HeroButtonRow(first: FocusRequester, left: FocusRequester, content: @Composable RowScope.() -> Unit) {
  Row(
    Modifier
      .focusProperties {
        enter = { if (it == FocusDirection.Up) first else FocusRequester.Default }
        exit = { if (it == FocusDirection.Left) left else FocusRequester.Default }
      }
      .focusGroup(),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    content = content,
  )
}

/** True on a hero's plane. */
internal val onPlane: Boolean @Composable get() = LocalPlane.current != null
