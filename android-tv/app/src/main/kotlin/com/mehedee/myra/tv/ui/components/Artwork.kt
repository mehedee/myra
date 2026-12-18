package com.mehedee.myra.tv.ui.components

import androidx.compose.foundation.Image
import androidx.compose.ui.res.painterResource
import com.mehedee.myra.tv.ui.theme.Motion
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.DpSize
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.request.ImageRequest
import coil3.request.allowRgb565
import coil3.request.bitmapConfig
import coil3.size.Precision
import com.mehedee.myra.tv.ui.model.Art
import com.mehedee.myra.tv.ui.theme.LocalReducedMotion
import com.mehedee.myra.tv.ui.theme.MyraColors
import kotlinx.coroutines.delay
import okio.Path.Companion.toOkioPath

/** The global image loader, within the memory budget in ARCHITECTURE.md. */
fun myraImageLoader(context: Context): ImageLoader = ImageLoader.Builder(context)
  .memoryCache { MemoryCache.Builder().maxSizePercent(context, 0.15).build() }
  .diskCache {
    DiskCache.Builder()
      .directory(context.cacheDir.resolve("images").toOkioPath())
      .maxSizeBytes(100L * 1024 * 1024)
      .build()
  }
  .build()

private const val BACKDROP_MAX_WIDTH = 1280
private const val BACKDROP_MAX_HEIGHT = 720

/** Stable, flat bands for unmatched titles. Only build brushes when the bounds change. */
internal fun Modifier.placeholderArt(art: Art) = drawWithCache {
  val start = Color(art.startColor)
  val end = Color(art.endColor)
  val dx = size.width + .404f * size.height
  val bands = Brush.linearGradient(
    .46f to start, .46f to Color(0xFF337479), .62f to Color(0xFF337479),
    .62f to Color(0xFFDA9163), .74f to Color(0xFFDA9163), .74f to Color(0xFF75383F),
    end = Offset(dx / 1.163f, dx * .404f / 1.163f),
  )
  val shade = Brush.verticalGradient(.25f to Color.Transparent, .89f to end)
  onDrawBehind {
    drawRect(bands)
    drawRect(shade)
  }
}

/** Card artwork, decoded at the card's pixel size in RGB_565. */
@Composable
fun CardArt(art: Art, size: DpSize, modifier: Modifier = Modifier) {
  if (art.drawable != null) {
    Image(painterResource(art.drawable), null, modifier, contentScale = ContentScale.Crop)
    return
  }
  Box(modifier.placeholderArt(art)) {
    if (art.url != null) {
      val context = LocalContext.current
      val density = LocalDensity.current
      val request = remember(art.url, size, density) {
        with(density) {
          ImageRequest.Builder(context)
            .data(art.url)
            .size(size.width.roundToPx(), size.height.roundToPx())
            .precision(Precision.EXACT)
            .allowRgb565(true)
            .bitmapConfig(Bitmap.Config.RGB_565)
            .build()
        }
      }
      AsyncImage(request, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
    }
  }
}

/** How a poster that stands in for a missing backdrop is drawn. */
internal enum class PosterTreatment { NONE, BLUR, SCRIM }

internal object BackdropTreatment {
  /** [Modifier.blur] does nothing below Android 12 (API 31). */
  const val BLUR_MIN_SDK = 31

  /**
   * Only the settled poster is blurred: a blur on both layers of a crossfade is two full-screen
   * blurs at once, which a TV cannot draw smoothly. Below API 31 the poster would show sharp and
   * bright behind the text, so it gets a dark scrim, also during the fade.
   */
  fun of(blurred: Boolean, settled: Boolean, sdk: Int): PosterTreatment = when {
    !blurred -> PosterTreatment.NONE
    sdk < BLUR_MIN_SDK -> PosterTreatment.SCRIM
    settled -> PosterTreatment.BLUR
    else -> PosterTreatment.NONE
  }
}

/**
 * Full-screen backdrop with left and bottom scrims. A new [art] is shown after focus has
 * settled for 350 ms, with a 400 ms crossfade.
 */
@Composable
fun Backdrop(art: Art?, modifier: Modifier = Modifier, compact: Boolean = false, series: Boolean = false, pick: Boolean = false) {
  val reduced = LocalReducedMotion.current
  var shown by remember { mutableStateOf(art) }
  LaunchedEffect(art) {
    if (shown != null && shown != art && !reduced) delay(Motion.settle)
    shown = art
  }
  // False from the moment a new picture is chosen until its crossfade has ended.
  var settled by remember { mutableStateOf(true) }
  LaunchedEffect(shown) {
    settled = false
    if (!reduced) delay(Motion.backdrop.toLong())
    settled = true
  }
  Box(modifier.fillMaxSize()) {
    Crossfade(shown, animationSpec = if (reduced) snap() else tween(Motion.backdrop), label = "backdrop") { current ->
      if (current?.drawable != null) {
        Image(painterResource(current.drawable), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
      } else if (current != null) {
        Box(Modifier.fillMaxSize().placeholderArt(current)) {
          if (current.url != null) {
            val context = LocalContext.current
            val request = remember(current.url) {
              ImageRequest.Builder(context)
                .data(current.url)
                .size(BACKDROP_MAX_WIDTH, BACKDROP_MAX_HEIGHT)
                .precision(Precision.EXACT)
                .build()
            }
            val treatment = BackdropTreatment.of(current.blurred, settled && current == shown, Build.VERSION.SDK_INT)
            AsyncImage(
              request, contentDescription = null, contentScale = ContentScale.Crop,
              modifier = if (treatment == PosterTreatment.BLUR) Modifier.fillMaxSize().blur(24.dp) else Modifier.fillMaxSize(),
            )
            if (treatment == PosterTreatment.SCRIM) Box(Modifier.fillMaxSize().background(MyraColors.bg.copy(alpha = .6f)))
          }
        }
      }
    }
    Box(Modifier.fillMaxSize().scrims(compact, series, pick))
  }
}

private fun Modifier.scrims(compact: Boolean, series: Boolean, pick: Boolean) = drawWithCache {
  val bg = MyraColors.bg
  val clear = bg.copy(alpha = 0f)
  val left = when {
    pick -> Brush.horizontalGradient(0f to bg, .21f to bg.copy(.91f), .39f to bg.copy(.74f), .65f to clear)
    series -> Brush.horizontalGradient(0f to bg, .26f to bg.copy(.92f), .4f to bg.copy(.79f), .66f to clear)
    compact -> Brush.horizontalGradient(.04f to bg, .22f to bg.copy(.94f), .36f to bg.copy(.8f), .6f to clear)
    else -> Brush.horizontalGradient(.01f to bg, .18f to bg.copy(.93f), .34f to bg.copy(.79f), .64f to clear)
  }
  val bottom = when {
    pick -> Brush.verticalGradient(0f to bg.copy(.94f), .18f to bg.copy(.7f), .38f to clear, .6f to clear, .92f to bg.copy(.9f), 1f to bg)
    series -> Brush.verticalGradient(.15f to clear, .33f to bg.copy(.6f), .46f to bg)
    compact -> Brush.verticalGradient(.27f to clear, .43f to bg.copy(.72f), .51f to bg)
    else -> Brush.verticalGradient(.34f to clear, .61f to bg.copy(.93f), .72f to bg)
  }
  val top = Brush.verticalGradient(0f to Color(0xFF080E1A).copy(if (series) .79f else .65f), .22f to Color.Transparent)
  onDrawBehind {
    if (!pick) drawRect(top)
    drawRect(bottom)
    drawRect(left)
  }
}
