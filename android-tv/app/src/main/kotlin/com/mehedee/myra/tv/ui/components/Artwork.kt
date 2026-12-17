package com.mehedee.myra.tv.ui.components

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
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

/** Gradient drawn when there is no artwork. Brushes are built once per size, not per frame. */
private fun Modifier.placeholderArt(art: Art) = drawWithCache {
  val start = Color(art.startColor)
  val end = Color(art.endColor)
  val base = Brush.linearGradient(listOf(start, end), Offset.Zero, Offset(size.width, size.height))
  val glow = Brush.radialGradient(
    listOf(Color.White.copy(alpha = 0.16f), Color.Transparent),
    center = Offset(size.width * 0.72f, size.height * 0.24f),
    radius = size.maxDimension * 0.45f,
  )
  val shade = Brush.radialGradient(
    listOf(Color.Black.copy(alpha = 0.35f), Color.Transparent),
    center = Offset(size.width * 0.3f, size.height * 0.95f),
    radius = size.maxDimension * 0.6f,
  )
  onDrawBehind {
    drawRect(base)
    drawRect(glow)
    drawRect(shade)
  }
}

/** Card artwork, decoded at the card's pixel size in RGB_565. */
@Composable
fun CardArt(art: Art, size: DpSize, modifier: Modifier = Modifier) {
  Box(modifier.placeholderArt(art)) {
    if (art.url != null) {
      val context = LocalContext.current
      val density = LocalDensity.current
      val request = remember(art.url, size, density) {
        with(density) {
          ImageRequest.Builder(context)
            .data(art.url)
            .size(size.width.roundToPx(), size.height.roundToPx())
            .precision(Precision.INEXACT)
            .allowRgb565(true)
            .bitmapConfig(Bitmap.Config.RGB_565)
            .build()
        }
      }
      AsyncImage(request, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
    }
  }
}

/**
 * Full-screen backdrop with left and bottom scrims. A new [art] is shown after focus has
 * settled for 350 ms, with a 400 ms crossfade.
 */
@Composable
fun Backdrop(art: Art?, modifier: Modifier = Modifier) {
  val reduced = LocalReducedMotion.current
  var shown by remember { mutableStateOf(art) }
  LaunchedEffect(art) {
    if (shown != null) delay(350)
    shown = art
  }
  Box(modifier.fillMaxSize()) {
    Crossfade(shown, animationSpec = if (reduced) snap() else tween(400), label = "backdrop") { current ->
      if (current != null) {
        Box(Modifier.fillMaxSize().placeholderArt(current)) {
          if (current.url != null) {
            val context = LocalContext.current
            val request = remember(current.url) {
              ImageRequest.Builder(context)
                .data(current.url)
                .size(BACKDROP_MAX_WIDTH, BACKDROP_MAX_HEIGHT)
                .precision(Precision.INEXACT)
                .build()
            }
            AsyncImage(request, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
          }
        }
      }
    }
    Box(Modifier.fillMaxSize().scrims())
  }
}

private fun Modifier.scrims() = drawWithCache {
  val bg = MyraColors.bg
  val left = Brush.horizontalGradient(
    0f to bg.copy(alpha = 0.95f),
    0.45f to bg.copy(alpha = 0.72f),
    0.85f to Color.Transparent,
  )
  val bottom = Brush.verticalGradient(
    0.25f to Color.Transparent,
    0.6f to bg.copy(alpha = 0.78f),
    0.88f to bg,
  )
  val top = Brush.verticalGradient(0f to bg.copy(alpha = 0.55f), 0.2f to Color.Transparent)
  onDrawBehind {
    drawRect(left)
    drawRect(bottom)
    drawRect(top)
  }
}
