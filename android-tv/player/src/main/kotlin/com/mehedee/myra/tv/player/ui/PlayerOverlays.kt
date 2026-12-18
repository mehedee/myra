package com.mehedee.myra.tv.player.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.mehedee.myra.tv.player.NextUp
import com.mehedee.myra.tv.player.PlaybackRequest
import com.mehedee.myra.tv.player.PlayerTime
import com.mehedee.myra.tv.player.UpNext

private val BubbleWidth = 96.dp
private val episodePrefix = Regex("""^S(\d+)\s*(?:·\s*)?(E\d+)\s*(?:·\s*)?""", RegexOption.IGNORE_CASE)

@Composable
internal fun ControlsOverlay(
  request: PlaybackRequest,
  positionMs: () -> Long,
  durationMs: Long,
  speed: Float,
  paused: Boolean,
  scrubbing: Boolean,
  nowMs: Long = System.currentTimeMillis(),
) {
  val position = positionMs()
  Box(Modifier.fillMaxSize().filmShade()) {
    Column(Modifier.padding(start = 50.dp, top = 32.dp, end = 50.dp)) {
      Heading(request.title)
      request.subtitle?.let { Text(it, Modifier.padding(top = 5.dp), color = Tokens.text2, fontSize = 14.sp, maxLines = 1) }
    }
    Column(Modifier.align(Alignment.BottomStart).padding(horizontal = 50.dp).padding(bottom = 55.dp)) {
      SeekBar(position, durationMs, request.chapterMarks, scrubbing)
      Row(Modifier.fillMaxWidth().padding(top = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(if (paused) "▶" else "❚❚", color = Tokens.text, fontSize = 15.sp)
        val elapsed = PlayerTime.duration(position).padStart(5, '0')
        val total = if (durationMs > 0) "   /   ${PlayerTime.duration(durationMs)}" else ""
        Text(elapsed + total, Modifier.padding(start = 13.dp).weight(1f), color = Tokens.text, fontSize = 16.sp)
        val tail = listOf(
          PlayerTime.remaining(position, durationMs),
          PlayerTime.endsAt(nowMs, position, durationMs, speed),
        ).filter { it.isNotEmpty() }.joinToString("   ·   ")
        Text(tail, color = Tokens.text, fontSize = 16.sp)
      }
    }
  }
}

private fun Modifier.filmShade() = background(Brush.verticalGradient(
  0f to Color(0xCF020717), .35f to Color.Transparent, .48f to Color.Transparent,
  .81f to Color(0xDC060D19), 1f to Color(0xF7050911),
)).background(Brush.horizontalGradient(0f to Color(0x78060916), .46f to Color.Transparent))

@Composable
private fun Heading(title: String) {
  Text(title, color = Tokens.text, fontSize = 19.sp, fontWeight = FontWeight.SemiBold,
    maxLines = 1, overflow = TextOverflow.Ellipsis)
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
        }
        drawCircle(Color.White, 7.dp.toPx(), Offset(size.width * fraction, size.height / 2))
      }
    }
  }
}

/**
 * Skip Intro. It takes focus at once, so one press of OK skips. Play/Pause still pauses, and Back
 * hides it; the player hides it after 8 s.
 */
@Composable
internal fun SkipIntroButton(focusRequester: FocusRequester, onClick: () -> Unit, modifier: Modifier = Modifier) {
  PillButton("Skip Intro", onClick, modifier.padding(start = 50.dp, top = 335.dp).focusRequester(focusRequester), "»")
}

/** Skip Credits, offered only when a marked scene follows the credits. It says why it is there. */
@Composable
internal fun SkipCreditsButton(focusRequester: FocusRequester, onClick: () -> Unit, modifier: Modifier = Modifier) {
  Row(modifier.padding(start = 50.dp, top = 335.dp), verticalAlignment = Alignment.CenterVertically) {
    PillButton("Skip Credits", onClick, Modifier.focusRequester(focusRequester), "»")
    Text(
      "There is a scene after the credits", Modifier.padding(start = 16.dp), color = Tokens.text, fontSize = 14.sp,
      style = androidx.compose.ui.text.TextStyle(shadow = androidx.compose.ui.graphics.Shadow(Color.Black, blurRadius = 12f)),
    )
  }
}

@Composable
internal fun UpNextCard(
  current: PlaybackRequest,
  next: NextUp,
  secondsLeft: Int,
  suspended: Boolean,
  focusRequester: FocusRequester,
  onPlayNow: () -> Unit,
  onCancel: () -> Unit,
  /** The remembered tracks, for example "English audio · English subtitles"; part 2 supplies it. */
  tracksLine: String? = null,
) {
  Box(Modifier.fillMaxSize().filmShade().padding(horizontal = 50.dp, vertical = 33.dp)) {
    Column(Modifier.align(Alignment.BottomStart).width(420.dp).padding(bottom = 12.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Text("FINISHING", color = Color(0xFF92CBFF), fontSize = 12.sp, letterSpacing = 2.sp, fontWeight = FontWeight.Bold)
      Heading(current.title)
      current.subtitle?.let { Text(it, color = Tokens.text2, fontSize = 14.sp, maxLines = 1) }
    }
    Column(
      Modifier.align(Alignment.BottomEnd).width(405.dp)
        .background(Color(0xFA111721), RoundedCornerShape(16.dp))
        .border(1.dp, Tokens.line, RoundedCornerShape(16.dp)).padding(21.dp),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Heading(if (suspended) "Up next · paused" else "Up next in $secondsLeft s")
        Spacer(Modifier.weight(1f))
        Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
          Canvas(Modifier.fillMaxSize().padding(1.5.dp)) {
            val stroke = Stroke(2.5.dp.toPx())
            drawCircle(Color(0x38FFFFFF), style = stroke)
            drawArc(Tokens.accent, -90f, 360f * secondsLeft * 1000 / UpNext.COUNTDOWN_MS, false, style = stroke)
          }
          Text(secondsLeft.toString(), color = Tokens.text, fontSize = 12.sp)
        }
      }
      Row(Modifier.padding(top = 15.dp), verticalAlignment = Alignment.CenterVertically) {
        val request = next.request
        val episode = request.subtitle ?: next.title
        val prefix = episodePrefix.find(episode)
        val number = prefix?.groupValues?.get(2)
        val episodeName = if (prefix != null) "$number   ${episode.removePrefix(prefix.value)}" else episode
        val metadata = listOfNotNull(
          prefix?.let { "Season ${it.groupValues[1]}" },
          request.durationHintMs?.takeIf { it >= 60000 }?.let { "${it / 60000} min" },
        ).joinToString("   ·   ")
        Box(Modifier.size(136.dp, 76.5.dp).background(
          Brush.linearGradient(listOf(Color(0xFF235365), Color(0xFF101D2E))), RoundedCornerShape(6.5.dp)),
          contentAlignment = Alignment.Center) {
          Text(number ?: "▶", color = Tokens.text2, fontSize = 28.sp, fontWeight = FontWeight.Bold)
        }
        Column(Modifier.padding(start = 13.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Text(request.title, color = Tokens.text2, fontSize = 14.sp, maxLines = 1)
          Text(episodeName, color = Tokens.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
          if (metadata.isNotEmpty()) Text(metadata, color = Tokens.text2, fontSize = 12.sp)
          tracksLine?.let { Text(it, color = Tokens.text2, fontSize = 12.sp, maxLines = 1) }
        }
      }
      Row(Modifier.padding(top = 19.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        PillButton("Play now", onPlayNow, Modifier.focusRequester(focusRequester).height(36.dp), "▶")
        // "Watch credits" says what happens next; it stops the countdown and plays nothing.
        PillButton("Watch credits", onCancel, Modifier.height(36.dp))
      }
    }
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
