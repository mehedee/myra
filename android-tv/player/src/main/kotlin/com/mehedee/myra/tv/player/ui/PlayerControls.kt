package com.mehedee.myra.tv.player.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.draw.alpha
import androidx.tv.material3.Text
import com.mehedee.myra.tv.player.PlaybackRequest
import com.mehedee.myra.tv.player.PlayerTime

private val BubbleWidth = 150.dp
private val episodePart = Regex("""^S(\d+)\s*(?:·\s*)?(E\d+)""", RegexOption.IGNORE_CASE)

/** True when the item is an episode: its second line starts with "S4 E5". */
internal fun PlaybackRequest.isEpisode(): Boolean = subtitle?.let { episodePart.containsMatchIn(it) } == true

/** What the quick buttons show next to their names. A null [sleep] shows no value. */
internal data class QuickValues(
  val audio: String,
  val subtitles: String,
  val speed: String,
  val sleep: String? = null,
)

/**
 * The seek bar scrub while the remote is held: where it started, and where it will land.
 * [fromMs] is the old place and [toMs] the new one.
 */
internal data class Scrub(val fromMs: Long, val toMs: Long)

@Composable
internal fun ControlsOverlay(
  request: PlaybackRequest,
  positionMs: Long,
  durationMs: Long,
  speed: Float,
  paused: Boolean,
  scrub: Scrub?,
  state: OverlayState,
  values: QuickValues,
  onOpen: (Sheet) -> Unit,
  nowMs: Long = System.currentTimeMillis(),
) {
  Box(Modifier.fillMaxSize().filmShade()) {
    Column(Modifier.padding(start = 50.dp, top = 32.dp, end = 50.dp)) {
      Heading(request.title)
      request.subtitle?.let { Text(it, Modifier.padding(top = 5.dp), color = Tokens.text2, fontSize = 14.sp, maxLines = 1) }
    }
    Text(
      PlayerTime.clock(nowMs, hours24 = hours24()), Modifier.align(Alignment.TopEnd).padding(top = 31.dp, end = 51.dp),
      color = Tokens.text, fontSize = 15.sp,
    )
    Column(Modifier.align(Alignment.BottomStart).padding(horizontal = 50.dp).padding(bottom = 40.dp)) {
      // A menu hides the bar but keeps its place, so the buttons do not move.
      val barAlpha = if (state.sheet == null) 1f else 0f
      SeekBar(positionMs, durationMs, request.chapterMarks, scrub, Modifier.alpha(barAlpha))
      Row(Modifier.fillMaxWidth().padding(top = 5.dp).alpha(barAlpha), verticalAlignment = Alignment.CenterVertically) {
        Text(if (paused) "▶" else "❚❚", color = Tokens.text, fontSize = 15.sp)
        val elapsed = PlayerTime.duration(positionMs).padStart(5, '0')
        val total = if (durationMs > 0) "   /   ${PlayerTime.duration(durationMs)}" else ""
        Text(elapsed + total, Modifier.padding(start = 13.dp).weight(1f), color = Tokens.text, fontSize = 16.sp)
        val tail = listOf(
          PlayerTime.remaining(positionMs, durationMs),
          PlayerTime.endsAt(nowMs, positionMs, durationMs, speed, hours24 = hours24()),
        ).filter { it.isNotEmpty() }.joinToString("   ·   ")
        Text(tail, color = Tokens.text, fontSize = 16.sp)
      }
      QuickButtons(state, values, onOpen, Modifier.padding(top = 19.dp))
    }
  }
}

@Composable
internal fun QuickButtons(state: OverlayState, values: QuickValues, onOpen: (Sheet) -> Unit, modifier: Modifier = Modifier) {
  Row(modifier.focusGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
    QuickButton.entries.forEach { button ->
      val sheet = when (button) {
        QuickButton.AUDIO -> Sheet.AUDIO
        QuickButton.SUBTITLES -> Sheet.SUBTITLES
        QuickButton.SPEED -> Sheet.SPEED
        QuickButton.SLEEP -> Sheet.SLEEP
        QuickButton.MORE -> Sheet.MORE
        QuickButton.INFO -> Sheet.INFO
      }
      val value = when (button) {
        QuickButton.AUDIO -> values.audio
        QuickButton.SUBTITLES -> values.subtitles
        QuickButton.SPEED -> values.speed
        QuickButton.SLEEP -> values.sleep
        QuickButton.MORE, QuickButton.INFO -> null
      }
      val isOpen = state.sheet == sheet || (sheet == Sheet.SUBTITLES && state.sheet == Sheet.SYNC)
      PlayerAction(
        { onOpen(sheet) },
        Modifier.height(38.dp)
          .focusRequester(state.buttons.getValue(button))
          .onGloballyPositioned { state.buttonLeft[button] = it.positionInRoot().x },
        pill = true,
        open = isOpen,
      ) { ink ->
        Text(button.label, color = ink, letterSpacing = 0.sp, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        if (!value.isNullOrEmpty()) {
          Text(value, color = if (ink == Tokens.text) Tokens.text2 else ink, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
      }
    }
  }
}

@Composable
private fun SeekBar(positionMs: Long, durationMs: Long, chapters: List<Long>, scrub: Scrub?, modifier: Modifier = Modifier) {
  fun fraction(ms: Long) = if (durationMs > 0) (ms.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
  val fraction = fraction(positionMs)
  BoxWithConstraints(modifier.fillMaxWidth()) {
    val x = (maxWidth * fraction - BubbleWidth / 2).coerceIn(0.dp, maxWidth - BubbleWidth)
    Column {
      Box(Modifier.height(54.dp)) {
        if (scrub != null) {
          Column(
            Modifier.offset(x = x).align(Alignment.BottomStart).width(BubbleWidth)
              .background(Tokens.surfaceRaised, RoundedCornerShape(12.dp))
              .padding(horizontal = 12.dp, vertical = 6.dp),
          ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
              Text(PlayerTime.duration(scrub.toMs), color = Tokens.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
              Text(PlayerTime.jump(scrub.fromMs, scrub.toMs), color = Tokens.section, fontSize = 13.sp)
            }
            if (chapters.isNotEmpty()) {
              Text("Chapter ${PlayerTime.chapterAt(scrub.toMs, chapters)}", color = Tokens.text2, fontSize = 12.sp, maxLines = 1)
            }
          }
        }
      }
      Canvas(Modifier.fillMaxWidth().height(16.dp)) {
        val bar = 5.dp.toPx()
        val top = (size.height - bar) / 2
        val radius = CornerRadius(bar / 2)
        drawRoundRect(Color.White.copy(alpha = 0.38f), Offset(0f, top), Size(size.width, bar), radius)
        drawRoundRect(Tokens.accent, Offset(0f, top), Size(size.width * fraction, bar), radius)
        if (durationMs > 0) {
          chapters.forEach { mark ->
            if (mark > 0 && mark < durationMs) {
              val tick = size.width * mark / durationMs
              drawRect(Color.White, Offset(tick - 1.dp.toPx(), top - bar / 2), Size(2.dp.toPx(), bar * 2))
            }
          }
          // The faint mark keeps the old place while the knob moves.
          if (scrub != null) {
            val old = size.width * fraction(scrub.fromMs)
            drawRect(Color.White.copy(alpha = 0.55f), Offset(old - 1.dp.toPx(), top - bar), Size(2.dp.toPx(), bar * 3))
          }
        }
        drawCircle(Color.White, 7.dp.toPx(), Offset(size.width * fraction, size.height / 2))
      }
    }
  }
}
