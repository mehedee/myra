package com.mehedee.myra.tv.player.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.tv.material3.Text
import com.mehedee.myra.tv.player.subtitles.SubtitleEdge
import com.mehedee.myra.tv.player.subtitles.SubtitleStyle

/** Sample lines in the languages that the Subtitles settings preview offers. */
enum class PreviewSample(val label: String, val lines: List<String>) {
  ENGLISH("English", listOf("I kept the light on every night.", "In case you came back.")),
  BANGLA("বাংলা", listOf("আমি প্রতি রাতে আলো জ্বালিয়ে রাখতাম।", "যদি তুমি ফিরে আসো।")),
  HINDI("हिन्दी", listOf("मैं हर रात बत्ती जलाए रखता था।", "कि कहीं तुम लौट आओ।")),
}

/**
 * Draws [lines] over the area that it fills the way the player would draw them: the text is
 * [SubtitleStyle.textScale] times the default size of the picture height, and sits
 * [SubtitleStyle.bottomPaddingFraction] above the bottom. The caller draws the picture behind it.
 */
@Composable
fun SubtitlePreview(style: SubtitleStyle, lines: List<String>, modifier: Modifier = Modifier) {
  var heightPx by remember { mutableIntStateOf(0) }
  val density = LocalDensity.current
  Box(modifier.onSizeChanged { heightPx = it.height }) {
    if (heightPx > 0) {
      val frameHeight = with(density) { heightPx.toDp() }
      val size = (frameHeight.value * DEFAULT_TEXT_FRACTION * style.textScale).sp
      val ink = Color(style.color.argb)
      val box = Color.Black.copy(alpha = style.background.percent / 100f)
      Column(
        Modifier.align(Alignment.BottomCenter).padding(bottom = frameHeight * style.bottomPaddingFraction),
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        lines.forEach { line ->
          Box(Modifier.background(box).padding(horizontal = 6.dp, vertical = 1.dp)) {
            val text = TextStyle(fontSize = size, lineHeight = size * 1.25f, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
            when (style.edge) {
              SubtitleEdge.NONE -> Unit
              SubtitleEdge.OUTLINE -> EDGE_OFFSETS.forEach { (dx, dy) ->
                Text(line, Modifier.clearAndSetSemantics { }.offset(dx.dp * (size.value / 18f), dy.dp * (size.value / 18f)), color = Color.Black, style = text)
              }
              SubtitleEdge.DROP_SHADOW -> Text(line, Modifier.clearAndSetSemantics { }.offset((size.value / 14f).dp, (size.value / 14f).dp), color = Color.Black.copy(alpha = 0.85f), style = text)
            }
            Text(line, color = ink, style = text)
          }
        }
      }
    }
  }
}

/** Media3's SubtitleView default: the text is this share of the picture height. */
private const val DEFAULT_TEXT_FRACTION = 0.0533f

private val EDGE_OFFSETS = listOf(-1f to -1f, -1f to 0f, -1f to 1f, 0f to -1f, 0f to 1f, 1f to -1f, 1f to 0f, 1f to 1f)
