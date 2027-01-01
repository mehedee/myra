@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.mehedee.myra.tv.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewResponder
import androidx.compose.foundation.relocation.bringIntoViewResponder
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalConfiguration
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
import com.mehedee.myra.tv.ui.theme.LocalPlane
import com.mehedee.myra.tv.ui.theme.MyraType
import kotlin.math.ceil
import kotlin.math.max
import kotlinx.coroutines.flow.firstOrNull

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
 * What a hero says: a plain [line], the title, one facts line or the progress, then
 * [buttons] and when it ends. Nothing more, so that it is read in one glance.
 */
@Composable
fun HeroContent(
  line: String,
  card: TitleCard,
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
      MetadataLine(listOfNotNull(card.year?.toString(), card.genre, card.language), Modifier.testTag("facts"), score = card.score)
    }
    if (resume != null) {
      Spacer(Modifier.height(14.dp))
      ProgressBar(resume.progress, Modifier.width(250.dp))
    }
    Spacer(Modifier.height(18.dp))
    buttons()
    val minutes = resume?.remainingMinutes ?: card.minutes
    if (minutes != null && minutes > 0) {
      EndsAt(minutes, left = resume != null, Modifier.padding(top = 11.dp))
    }
  }
}

/**
 * A focused button of the hero shows the page from its top, as far down as the button. A TV scrolls the focused
 * element to a fixed height by itself, which would push the title out of view. What no longer fits scrolls as usual.
 */
@Composable
internal fun Modifier.showsFromTop(): Modifier {
  val screen = with(LocalDensity.current) { LocalConfiguration.current.screenHeightDp.dp.toPx() }
  return bringIntoViewResponder(remember(screen) { FromTheTop(screen) })
}

private class FromTheTop(private val screen: Float) : BringIntoViewResponder {
  override fun calculateRectForParent(localRect: Rect) =
    if (localRect.bottom <= screen) Rect(localRect.left, 0f, localRect.right, localRect.bottom) else localRect
  override suspend fun bringChildIntoView(localRect: () -> Rect?) {}
}

/** True on a hero's plane. */
internal val onPlane: Boolean @Composable get() = LocalPlane.current != null
