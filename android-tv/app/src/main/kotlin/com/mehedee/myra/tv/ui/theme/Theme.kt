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

object MyraColors {
  val bg = Color(0xFF0B0E14)
  val surface = Color(0xFF171D26)
  val menu = Color(0xFF161D27)
  val surfaceRaised = Color(0xFF252D39)
  val mood = Color(0xFF202836)
  val season = Color(0xFF202733)
  val episodeFocus = Color(0xFF222F40)
  val text = Color(0xFFF6F8FB)
  val body = Color(0xFFEBEFF5)
  val metadata = Color(0xFFEDF1F6)
  val action = Color(0xFFF4F6FC)
  val text2 = Color(0xFFCDD6E2)
  val text3 = Color(0xFFBEC8D6)
  val missing = Color(0xFFB3BDCC)
  val line = Color(0x14FFFFFF)
  val track = Color(0x38FFFFFF)
  val accent = Color(0xFF309AFF)
  val seasonProgress = Color(0xFF53ABFF)
  val section = Color(0xFF92CBFF)
  val selected = Color(0xFF193857)
  val selectedText = Color(0xFFBAE0FF)
  val currentSeason = Color(0xFFA5D5FF)
  val currentIcon = Color(0xFF7CC4FF)
  val tick = Color(0xFF409CFF)
  val focusRing = Color.White
  val focusFill = Color(0xFFF8FBFF)
  val ink = Color(0xFF0A1421)
  val gold = Color(0xFFFFCE72)
  val success = Color(0xFF30D158)
  val warning = Color(0xFFFFD60A)
  val danger = Color(0xFFFF453A)
}

object MyraType {
  private fun style(size: Number, weight: FontWeight, line: Number, tracking: Number = 0) =
    TextStyle(
      fontFamily = FontFamily.SansSerif, fontSize = size.toFloat().sp, fontWeight = weight,
      lineHeight = line.toFloat().sp, letterSpacing = tracking.toFloat().sp,
    )

  val display = style(46, FontWeight.Bold, 50, -1.8)
  val compact = style(40, FontWeight.Bold, 44, -1.8)
  val headline = style(28, FontWeight.Bold, 32, -.9)
  val wordmark = style(21, FontWeight.Bold, 28, -1)
  val title = style(19, FontWeight.SemiBold, 23, -.4)
  val body = style(16, FontWeight.Normal, 22, -.22)
  val episode = style(16, FontWeight.SemiBold, 20, -.4)
  val menu = style(15, FontWeight.Normal, 20)
  val clock = menu.copy(fontWeight = FontWeight.Medium, letterSpacing = .5.sp, fontFeatureSettings = "tnum")
  val label = style(14, FontWeight.Normal, 19)
  val action = style(14, FontWeight.Bold, 19, -.15)
  val similar = style(13.5, FontWeight.SemiBold, 18)
  val poster = style(13, FontWeight.SemiBold, 17, -.18)
  val detail = style(13, FontWeight.Normal, 17)
  val caption = style(12, FontWeight.Normal, 16)
  val section = style(12, FontWeight.Bold, 16, 2)
}

object Motion {
  const val focus = 120
  const val settle = 350L
  const val backdrop = 400
  const val page = 200
}

object Spacing {
  val gutter = 10.dp
  val xs = 4.dp
  val s = 8.dp
  val m = 12.dp
  val l = 16.dp
  val xl = 24.dp
  val xxl = 32.dp
  val xxxl = 48.dp
}

object MyraShapes {
  val badge = RoundedCornerShape(4.dp)
  val still = RoundedCornerShape(6.5.dp)
  val option = RoundedCornerShape(7.dp)
  val card = RoundedCornerShape(10.dp)
  val pill = RoundedCornerShape(50)
  val panel = RoundedCornerShape(16.dp)
}

/** Screen geometry on the 960 x 540 dp canvas. */
object Layout {
  val safeX = 48.dp
  val safeY = 27.dp
  val ring = 2.5.dp
  val ringSpace = 5.dp
  val railItem = 32.dp
  val railExpanded = 240.dp
  /** Left edge of content on pages with the rail. */
  val contentStart = 112.dp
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
