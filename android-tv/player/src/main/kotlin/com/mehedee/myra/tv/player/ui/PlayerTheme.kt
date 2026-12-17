package com.mehedee.myra.tv.player.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import androidx.tv.material3.darkColorScheme

/** Tokens from docs/DESIGN.md. */
internal object Tokens {
  val bg = Color(0xFF0E0F11)
  val surfaceRaised = Color(0xFF212226)
  val text = Color(0xFFF4F4F3)
  val text2 = Color(0xFFACADB0)
  val accent = Color(0xFF0A84FF)
  val focusRing = Color(0xE6FFFFFF)
}

internal val OverscanX = 48.dp
internal val OverscanY = 27.dp

/** Keeps floating buttons clear of the seek bar. */
internal val AboveControls = 120.dp

@Composable
internal fun PlayerTheme(content: @Composable () -> Unit) {
  MaterialTheme(
    colorScheme = darkColorScheme(
      primary = Tokens.accent,
      background = Tokens.bg,
      surface = Tokens.surfaceRaised,
      onSurface = Tokens.text,
    ),
    content = content,
  )
}

@Composable
internal fun PillButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
  Button(
    onClick = onClick,
    modifier = modifier,
    scale = ButtonDefaults.scale(focusedScale = 1.08f),
    border = ButtonDefaults.border(focusedBorder = Border(BorderStroke(2.dp, Tokens.focusRing))),
  ) {
    Text(label)
  }
}
