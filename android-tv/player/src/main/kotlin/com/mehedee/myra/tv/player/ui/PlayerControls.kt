package com.mehedee.myra.tv.player.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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

/** What the buttons that open no menu do. A null [next] means that nothing follows, and hides its button. */
internal class BarActions(val previous: () -> Unit, val seekBy: (Long) -> Unit, val togglePlay: () -> Unit, val next: (() -> Unit)?)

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
  actions: BarActions,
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
      QuickButtons(state, paused, actions, Modifier.padding(top = 17.dp))
    }
  }
}

@Composable
internal fun QuickButtons(state: OverlayState, paused: Boolean, actions: BarActions, modifier: Modifier = Modifier) {
  Row(modifier.focusGroup(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
    var named by remember { mutableStateOf<QuickButton?>(null) }
    QuickButton.entries.forEach { button ->
      if (button == QuickButton.NEXT && actions.next == null) return@forEach
      val name = if (button == QuickButton.PLAY) (if (paused) "Play" else "Pause") else button.label
      PlayerAction(
        {
          state.lastButton = button
          state.show()
          when (button) {
            QuickButton.PREVIOUS -> actions.previous()
            QuickButton.BACK -> actions.seekBy(-STEP_MS)
            QuickButton.PLAY -> actions.togglePlay()
            QuickButton.FORWARD -> actions.seekBy(STEP_MS)
            QuickButton.NEXT -> actions.next?.invoke()
            // The intro's start is marked already: its end is what comes next.
            QuickButton.MORE -> state.open(if (state.introDraft == null) Sheet.MORE else Sheet.SKIP)
            else -> button.sheet?.let(state::open)
          }
        },
        Modifier.size(if (button == QuickButton.PLAY || button == QuickButton.BACK || button == QuickButton.FORWARD) 66.dp else 54.dp, 40.dp).testTag("player:${button.name}")
          .semantics { contentDescription = name }
          .focusRequester(state.buttons.getValue(button))
          .onFocusChanged { if (it.isFocused) named = button else if (named == button) named = null }
          .onGloballyPositioned { state.buttonLeft[button] = it.positionInRoot().x },
        pill = true,
        open = state.sheet != null && state.lastButton == button,
      ) { ink ->
        when (button) {
          QuickButton.BACK, QuickButton.FORWARD ->
            Text(if (button == QuickButton.BACK) "−10" else "+10", color = ink, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1)
          else -> Image(glyphs.getValue(if (button == QuickButton.PLAY && !paused) null else button), null, Modifier.size(21.dp), colorFilter = ColorFilter.tint(ink))
        }
      }
    }
    // The buttons are pictures, so the one with the focus says its name.
    Text(
      named?.let { if (it == QuickButton.PLAY) (if (paused) "Play" else "Pause") else it.label }.orEmpty(),
      Modifier.padding(start = 8.dp).clearAndSetSemantics { }, color = Tokens.text2, fontSize = 14.sp, maxLines = 1,
    )
  }
}

private const val STEP_MS = 10_000L

/** The pictures of the buttons; null is Pause. */
private val glyphs: Map<QuickButton?, ImageVector> = mapOf(
  QuickButton.TRACKS to "M3 5h18v14H3zM6 12v2h5v-2zM13 12v2h5v-2zM6 9v1.5h8V9z",
  QuickButton.PREVIOUS to "M5 4h3v16H5zM20 4v16L9 12z",
  null to "M6 4h4v16H6zM14 4h4v16h-4z",
  QuickButton.PLAY to "M6 3.5v17L20.5 12z",
  QuickButton.NEXT to "M16 4h3v16h-3zM4 4v16l11-8z",
  QuickButton.PICTURE to "M3 5h18v14H3zM5 7v10h14V7z",
  QuickButton.MORE to "M4 10h4v4H4zM10 10h4v4h-4zM16 10h4v4h-4z",
).mapValues { (_, path) ->
  ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
    .addPath(PathParser().parsePathString(path).toNodes(), PathFillType.EvenOdd, fill = SolidColor(Color.White)).build()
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
