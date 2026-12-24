package com.mehedee.myra.tv.player.ui

import android.text.format.DateFormat
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import androidx.tv.material3.Typography
import androidx.tv.material3.darkColorScheme

/** The app's palette, for the player. */
internal object Tokens {
  val bg = Color(0xFF121314)
  val surfaceRaised = Color(0xFF2C2D2E)
  val text = Color(0xFFF4F4F3)
  val text2 = Color(0xFFC6C7C9)
  val accent = Color(0xFF8B7CFF)
  val line = Color.White.copy(alpha = .08f)
  val selected = accent.copy(alpha = .30f)
  val selectedText = text
  val sheet = Color(0xF7191A1C)
  val section = Color(0xFFACADB0)
  val card = Color(0xFF353638)
}

/** Whether the TV shows 24 hours. */
@Composable
internal fun hours24(): Boolean {
  val context = LocalContext.current
  return remember(context) { DateFormat.is24HourFormat(context) }
}

@Composable
internal fun PlayerTheme(content: @Composable () -> Unit) {
  MaterialTheme(
    colorScheme = darkColorScheme(
      primary = Tokens.accent, background = Tokens.bg,
      surface = Tokens.surfaceRaised, onSurface = Tokens.text,
    ),
    // Every text of the player takes its size at the call and its face from here.
    typography = Typography(bodyLarge = TextStyle(fontFamily = MyraFonts.text)),
    content = content,
  )
}

@Composable
internal fun PlayerAction(
  onClick: () -> Unit,
  modifier: Modifier,
  pill: Boolean = false,
  chosen: Boolean = false,
  /** Draws the button as the one whose menu is open. */
  open: Boolean = false,
  content: @Composable (Color) -> Unit,
) {
  var focused by remember { mutableStateOf(false) }
  var pressed by remember { mutableStateOf(false) }
  val fill by animateColorAsState(
    when {
      focused -> Color.White
      open -> Tokens.selected
      pill -> Tokens.surfaceRaised
      else -> Color.Transparent
    }, tween(120), label = "player focus",
  )
  Row(
    modifier.onFocusChanged {
      focused = it.isFocused
      if (!focused) pressed = false
    }
      .drawBehind {
        if (focused) {
          val gap = 3.75.dp.toPx()
          val radius = if (pill) size.height / 2 else 7.dp.toPx()
          drawRoundRect(Color.White, Offset(-gap, -gap), Size(size.width + 2 * gap, size.height + 2 * gap),
            CornerRadius(radius + gap), style = Stroke(2.5.dp.toPx()))
        }
      }
      .background(fill, RoundedCornerShape(if (pill) 99.dp else 7.dp))
      .semantics(mergeDescendants = true) {
        role = Role.Button
        if (chosen) selected = true
        onClick { onClick(); true }
      }
      .onKeyEvent {
        when (it.key) {
          Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
            if (it.type == KeyEventType.KeyDown) {
              if (it.nativeKeyEvent.repeatCount == 0) pressed = true
            } else if (pressed) {
              pressed = false
              onClick()
            }
            true
          }
          else -> false
        }
      }
      .focusable()
      .padding(horizontal = if (pill) 16.dp else 10.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
  ) { content(if (focused) Tokens.bg else Tokens.text) }
}

@Composable
internal fun PillButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: String? = null) {
  PlayerAction(onClick, modifier.height(38.dp), pill = true) { ink ->
    if (icon != null) Text(icon, color = ink, fontSize = 15.sp)
    Text(label, color = ink, letterSpacing = 0.sp, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
  }
}
