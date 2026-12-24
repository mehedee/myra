package com.mehedee.myra.tv.ui.theme

import android.provider.Settings
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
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
import com.mehedee.myra.tv.player.ui.MyraFonts

/** The Mac app's palette. Accent marks what is selected and how far along; focus is always a white ring. */
object MyraColors {
  val bg = Color(0xFF121314)
  val menu = Color(0xFF191A1C)
  val text = Color(0xFFF4F4F3)
  val text2 = Color(0xFFACADB0)
  val text3 = Color(0xFF8B8C91)
  /** Fills over the background or a plane. */
  val surface = Color.White.copy(alpha = .06f)
  val surfaceRaised = Color.White.copy(alpha = .11f)
  val line = Color.White.copy(alpha = .08f)
  val track = Color.White.copy(alpha = .28f)
  val accent = Color(0xFF8B7CFF)
  val selected = accent.copy(alpha = .30f)
  val focusRing = Color.White
  val focusFill = Color.White
  val ink = bg
  /** Under a label on a picture. */
  val overlay = Color(0xE0121314)
  /** Behind a panel. */
  val veil = Color(0x99000000)
  val gold = Color(0xFFFFCE72)
  val success = Color(0xFF30D158)
  val warning = Color(0xFFFFD60A)
  val danger = Color(0xFFFF453A)
}

/** The colour of the plane this content sits on, or null on the plain background. */
val LocalPlane = staticCompositionLocalOf<State<Color>?> { null }

/** Second and third text colour. On a plane both are white, a little back, because the greys would not be legible. */
object Quiet {
  private val onPlane = Color.White.copy(alpha = PlaneColour.QUIET)
  val text2: Color @Composable get() = if (LocalPlane.current != null) onPlane else MyraColors.text2
  val text3: Color @Composable get() = if (LocalPlane.current != null) onPlane else MyraColors.text3
}

object MyraType {
  private fun style(size: Number, weight: FontWeight, line: Number, family: FontFamily = MyraFonts.text) =
    TextStyle(fontFamily = family, fontSize = size.toFloat().sp, fontWeight = weight, lineHeight = line.toFloat().sp)

  // The display face, for page titles, hero titles, generated covers and tiles only.
  val display = style(38, FontWeight.Bold, 41, MyraFonts.display).copy(letterSpacing = (-.5).sp)
  val headline = style(28, FontWeight.Bold, 32, MyraFonts.display).copy(letterSpacing = (-.4).sp)
  /** A name of three lines or more, and a panel's title. */
  val compact = style(21, FontWeight.Bold, 25, MyraFonts.display).copy(letterSpacing = (-.2).sp)
  val cover = style(15, FontWeight.Bold, 18, MyraFonts.display)

  val wordmark = style(20, FontWeight.Bold, 26)
  val title = style(17, FontWeight.Bold, 22)
  val body = style(14, FontWeight.Normal, 20)
  val episode = style(15, FontWeight.SemiBold, 20)
  val menu = style(15, FontWeight.Normal, 20)
  val clock = menu.copy(fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum")
  val label = style(14, FontWeight.Normal, 19)
  val action = style(14, FontWeight.SemiBold, 19)
  val similar = style(13, FontWeight.SemiBold, 18)
  val poster = style(13, FontWeight.SemiBold, 17)
  val detail = style(13, FontWeight.Normal, 17)
  val caption = style(13, FontWeight.Normal, 17)
  /** Names a group. Sentence case, no tracking. */
  val section = style(13, FontWeight.SemiBold, 17)
}

/** Nothing moves for longer than 250 ms. */
object Motion {
  const val focus = 120
  /** How long focus rests on a card before the plane follows it. */
  const val settle = 250L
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
  val contentStart = 104.dp
  /** The same on the pages of one title, which have no rail. */
  val titleStart = 56.dp
  /** Nothing is drawn left of this while a row scrolls, so posters never pass under the rail. */
  val railEdge = 94.dp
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
      surface = MyraColors.menu,
      onSurface = MyraColors.text,
      surfaceVariant = Color(0xFF2C2D2E),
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
