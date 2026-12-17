package com.mehedee.myra.tv.ui.theme

import android.provider.Settings
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Typography
import androidx.tv.material3.darkColorScheme

/** Colour tokens from DESIGN.md (dark only). */
object MyraColors {
  val bg = Color(0xFF0E0F11)
  val surface = Color(0xFF17181B)
  val surfaceRaised = Color(0xFF212226)
  val text = Color(0xFFF4F4F3)
  val text2 = Color(0xFFACADB0)
  val text3 = Color(0xFF8B8C91)
  val line = Color(0x14FFFFFF)
  val accent = Color(0xFF0A84FF)
  val focusRing = Color(0xE6FFFFFF)
  val success = Color(0xFF30D158)
  val warning = Color(0xFFFFD60A)
  val danger = Color(0xFFFF453A)
}

object MyraType {
  private fun style(size: Int, weight: FontWeight, line: Int) =
    TextStyle(fontFamily = FontFamily.SansSerif, fontSize = size.sp, fontWeight = weight, lineHeight = line.sp)

  val display = style(40, FontWeight.SemiBold, 46)
  val headline = style(28, FontWeight.SemiBold, 34)
  val title = style(20, FontWeight.Medium, 26)
  val body = style(16, FontWeight.Normal, 23)
  val label = style(14, FontWeight.Medium, 20)
  val caption = style(12, FontWeight.Normal, 16)
}

object Spacing {
  val xs = 4.dp
  val s = 8.dp
  val m = 12.dp
  val l = 16.dp
  val xl = 24.dp
  val xxl = 32.dp
  val xxxl = 48.dp
}

object MyraShapes {
  val card = RoundedCornerShape(10.dp)
  val pill = RoundedCornerShape(50)
  val panel = RoundedCornerShape(16.dp)
}

/** Screen geometry on the 960 x 540 dp canvas. */
object Layout {
  val safeX = 48.dp
  val safeY = 27.dp
  /** Collapsed rail icon pill width; it starts at the safe edge. */
  val railItem = 40.dp
  val railExpanded = 240.dp
  /** Left edge of content on pages with the rail. */
  val contentStart = 104.dp
}

/** True when the system "Remove animations" setting is on. */
val LocalReducedMotion = staticCompositionLocalOf { false }

@Composable
fun MyraTheme(content: @Composable () -> Unit) {
  val context = LocalContext.current
  val reduced = remember {
    Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
  }
  MaterialTheme(
    colorScheme = darkColorScheme(
      primary = MyraColors.accent,
      onPrimary = MyraColors.text,
      background = MyraColors.bg,
      onBackground = MyraColors.text,
      surface = MyraColors.surface,
      onSurface = MyraColors.text,
      surfaceVariant = MyraColors.surfaceRaised,
      onSurfaceVariant = MyraColors.text2,
      border = MyraColors.line,
      error = MyraColors.danger,
    ),
    typography = Typography(
      displayMedium = MyraType.display,
      headlineMedium = MyraType.headline,
      titleLarge = MyraType.title,
      bodyLarge = MyraType.body,
      labelLarge = MyraType.label,
      bodySmall = MyraType.caption,
    ),
  ) {
    CompositionLocalProvider(
      LocalContentColor provides MyraColors.text,
      LocalReducedMotion provides reduced,
      content = content,
    )
  }
}
