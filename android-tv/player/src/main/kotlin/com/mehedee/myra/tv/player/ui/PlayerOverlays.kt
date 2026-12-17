package com.mehedee.myra.tv.player.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.mehedee.myra.tv.player.PlaybackRequest
import com.mehedee.myra.tv.player.PlayerTime

private val BubbleWidth = 96.dp

@Composable
internal fun ControlsOverlay(
  request: PlaybackRequest,
  positionMs: () -> Long,
  durationMs: Long,
  speed: Float,
  paused: Boolean,
  scrubbing: Boolean,
) {
  val position = positionMs()
  Box(Modifier.fillMaxSize()) {
    Column(
      Modifier
        .align(Alignment.TopStart)
        .fillMaxWidth()
        .background(Brush.verticalGradient(listOf(Tokens.bg.copy(alpha = 0.85f), Color.Transparent)))
        .padding(start = OverscanX, end = OverscanX, top = OverscanY, bottom = 32.dp),
    ) {
      Text(request.title, color = Tokens.text, fontSize = 28.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
      request.subtitle?.let { Text(it, color = Tokens.text2, fontSize = 16.sp, maxLines = 1) }
    }
    Column(
      Modifier
        .align(Alignment.BottomStart)
        .fillMaxWidth()
        .background(Brush.verticalGradient(listOf(Color.Transparent, Tokens.bg.copy(alpha = 0.92f))))
        .padding(start = OverscanX, end = OverscanX, top = 32.dp, bottom = OverscanY),
    ) {
      SeekBar(position, durationMs, request.chapterMarks, scrubbing)
      Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        val elapsed = PlayerTime.duration(position)
        Text(if (paused) "Paused · $elapsed" else elapsed, color = Tokens.text, fontSize = 14.sp)
        val tail = listOf(
          PlayerTime.remaining(position, durationMs),
          PlayerTime.endsAt(System.currentTimeMillis(), position, durationMs, speed),
        ).filter { it.isNotEmpty() }.joinToString(" · ")
        Text(tail, color = Tokens.text2, fontSize = 14.sp)
      }
    }
  }
}

@Composable
private fun SeekBar(positionMs: Long, durationMs: Long, chapters: List<Long>, scrubbing: Boolean) {
  val fraction = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
  BoxWithConstraints(Modifier.fillMaxWidth()) {
    val x = (maxWidth * fraction - BubbleWidth / 2).coerceIn(0.dp, maxWidth - BubbleWidth)
    Column {
      Box(Modifier.height(32.dp)) {
        if (scrubbing) {
          Box(
            Modifier.offset(x = x).width(BubbleWidth)
              .background(Tokens.surfaceRaised, RoundedCornerShape(999.dp))
              .padding(vertical = 4.dp),
            contentAlignment = Alignment.Center,
          ) {
            Text(PlayerTime.duration(positionMs), color = Tokens.text, fontSize = 14.sp)
          }
        }
      }
      Canvas(Modifier.fillMaxWidth().height(16.dp)) {
        val bar = 6.dp.toPx()
        val top = (size.height - bar) / 2
        val radius = CornerRadius(bar / 2)
        drawRoundRect(Color.White.copy(alpha = 0.25f), Offset(0f, top), Size(size.width, bar), radius)
        drawRoundRect(Tokens.accent, Offset(0f, top), Size(size.width * fraction, bar), radius)
        if (durationMs > 0) {
          chapters.forEach { mark ->
            if (mark > 0 && mark < durationMs) {
              val tick = size.width * mark / durationMs
              drawRect(Tokens.bg, Offset(tick - 1.dp.toPx(), top), Size(2.dp.toPx(), bar))
            }
          }
        }
        drawCircle(Color.White, if (scrubbing) 8.dp.toPx() else 6.dp.toPx(), Offset(size.width * fraction, size.height / 2))
      }
    }
  }
}

@Composable
internal fun SkipIntroButton(focusRequester: FocusRequester, onClick: () -> Unit, modifier: Modifier = Modifier) {
  PillButton("Skip Intro", onClick, modifier.focusRequester(focusRequester))
}

@Composable
internal fun UpNextCard(
  title: String,
  secondsLeft: Int,
  focusRequester: FocusRequester,
  onPlayNow: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier.width(320.dp).background(Tokens.surfaceRaised, RoundedCornerShape(16.dp)).padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Text("Up Next in $secondsLeft s", color = Tokens.text2, fontSize = 14.sp)
    Text(title, color = Tokens.text, fontSize = 20.sp, fontWeight = FontWeight.Medium, maxLines = 2)
    PillButton("Play now", onPlayNow, Modifier.focusRequester(focusRequester))
  }
}

@Composable
internal fun MessagePanel(
  message: String,
  focusRequester: FocusRequester,
  onRetry: (() -> Unit)?,
  onPlayInVlc: (() -> Unit)?,
  onExit: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier.width(520.dp).background(Tokens.surfaceRaised, RoundedCornerShape(16.dp)).padding(24.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp),
  ) {
    Text(message, color = Tokens.text, fontSize = 16.sp)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      val first = Modifier.focusRequester(focusRequester)
      onRetry?.let { PillButton("Retry", it, first) }
      onPlayInVlc?.let { PillButton("Play in VLC", it) }
      PillButton("Back", onExit, if (onRetry == null) first else Modifier)
    }
  }
}
