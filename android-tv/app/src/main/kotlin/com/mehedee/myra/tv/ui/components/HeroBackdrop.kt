package com.mehedee.myra.tv.ui.components

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import coil3.BitmapImage
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.request.bitmapConfig
import coil3.size.Precision
import coil3.toBitmap
import com.mehedee.myra.tv.ui.model.Art
import com.mehedee.myra.tv.ui.theme.LocalReducedMotion
import com.mehedee.myra.tv.ui.theme.Motion
import com.mehedee.myra.tv.ui.theme.MyraColors
import com.mehedee.myra.tv.ui.theme.MyraShapes
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay

/** Where the hero picture sits: the top right three quarters of the screen, 1440 x 810 px at 1080p. */
private const val REGION = .75f

/** The tiny copy of a poster that stands in for a missing backdrop. It is stretched once, never blurred live. */
private const val SOFT_WIDTH = 40
private const val SOFT_HEIGHT = 60

private val sharpSize = androidx.compose.ui.unit.DpSize(168.dp, 252.dp)
private val sharpSizeCompact = androidx.compose.ui.unit.DpSize(112.dp, 168.dp)

/** What is on screen: the art and the pictures decoded for it. A picture that is null is drawn from the art itself. */
private class HeroLayer(val art: Art, val backdrop: ImageBitmap? = null, val soft: ImageBitmap? = null, val sharp: ImageBitmap? = null)

private fun Art.needsLoading() = drawable == null && url != null

/**
 * The one picture behind the Home hero and the title page. It fills the top right 1440 x 810 px, not the
 * whole screen, and fades into the background through the scrims.
 *
 * Only one picture is ever drawn. A new [art] waits 350 ms after focus settles, then loads off screen
 * while the old picture stays. Only when it is ready does it replace the old one and fade in over 200 ms.
 * A newer choice cancels the request of an older one. A title without a backdrop shows its poster as a soft,
 * dark copy over the region and the sharp poster on top at the right.
 */
@Composable
fun HeroBackdrop(art: Art?, modifier: Modifier = Modifier, compact: Boolean = false) {
  val reduced = LocalReducedMotion.current
  val context = LocalContext.current
  val density = LocalDensity.current
  var wanted by remember { mutableStateOf(art) }
  LaunchedEffect(art) {
    if (wanted != art) {
      if (wanted != null && !reduced) delay(Motion.settle)
      wanted = art
    }
  }
  var layer by remember { mutableStateOf<HeroLayer?>(null) }
  val fade = remember { Animatable(0f) }
  LaunchedEffect(wanted) {
    val target = wanted
    layer = when {
      target == null -> null
      !target.needsLoading() -> HeroLayer(target)
      // Cancelled with this effect when a newer art is chosen, which also cancels the requests.
      else -> loadLayer(context, density, target) ?: HeroLayer(target)
    }
  }
  LaunchedEffect(layer) {
    if (layer == null) return@LaunchedEffect
    if (reduced) {
      fade.snapTo(1f)
    } else {
      fade.snapTo(0f)
      fade.animateTo(1f, tween(Motion.page))
    }
  }

  Box(modifier.fillMaxSize()) {
    val current = layer
    if (current != null) {
      Box(
        Modifier.align(Alignment.TopEnd).fillMaxWidth(REGION).fillMaxHeight(REGION)
          .graphicsLayer { alpha = fade.value }.clipToBounds().testTag("hero:art"),
      ) { RegionArt(current) }
    }
    Box(Modifier.fillMaxSize().heroScrims(compact))
    if (current != null && current.art.blurred) {
      val size = if (compact) sharpSizeCompact else sharpSize
      Box(
        Modifier.align(Alignment.TopEnd)
          .padding(end = 102.dp, top = if (compact) 38.dp else 66.dp)
          .size(size).graphicsLayer { alpha = fade.value }.clip(MyraShapes.card),
      ) { SharpPoster(current) }
    }
  }
}

@Composable
private fun RegionArt(layer: HeroLayer) {
  val art = layer.art
  when {
    art.blurred && art.drawable != null -> {
      val source = ImageBitmap.imageResource(art.drawable)
      val soft = remember(source) { source.softCopy() }
      SoftPicture(soft)
    }
    art.blurred && layer.soft != null -> SoftPicture(layer.soft)
    art.drawable != null -> Image(painterResource(art.drawable), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    layer.backdrop != null -> Image(layer.backdrop, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    else -> Box(Modifier.fillMaxSize().placeholderArt(art))
  }
}

/** Soft and dark: a tiny picture stretched once, with the colour lifted a little and the light taken down. */
@Composable
private fun SoftPicture(soft: ImageBitmap) {
  Box(Modifier.fillMaxSize()) {
    Image(soft, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, filterQuality = FilterQuality.Medium)
    Box(Modifier.fillMaxSize().background(Color(0x61000000)))
  }
}

@Composable
private fun SharpPoster(layer: HeroLayer) {
  val art = layer.art
  when {
    art.drawable != null -> Image(painterResource(art.drawable), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    layer.sharp != null -> Image(layer.sharp, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    else -> Box(Modifier.fillMaxSize().placeholderArt(art))
  }
}

private fun ImageBitmap.softCopy(): ImageBitmap =
  Bitmap.createScaledBitmap(asAndroidBitmap(), SOFT_WIDTH, SOFT_HEIGHT, true).asImageBitmap()

private fun request(context: Context, url: String, width: Int, height: Int) = ImageRequest.Builder(context)
  .data(url).size(width, height).precision(Precision.EXACT).allowHardware(false).bitmapConfig(Bitmap.Config.ARGB_8888).build()

private fun coil3.Image.bitmap(): ImageBitmap = ((this as? BitmapImage)?.bitmap ?: toBitmap()).asImageBitmap()

/** Null when the picture cannot be loaded; the caller then keeps the gradient of the art. */
private suspend fun loadLayer(context: Context, density: Density, art: Art): HeroLayer? = coroutineScope {
  val url = art.url ?: return@coroutineScope null
  val loader = SingletonImageLoader.get(context)
  if (!art.blurred) {
    val result = loader.execute(request(context, url, BACKDROP_WIDTH, BACKDROP_HEIGHT)) as? SuccessResult
    return@coroutineScope result?.let { HeroLayer(art, backdrop = it.image.bitmap()) }
  }
  val soft = async { loader.execute(request(context, url, SOFT_WIDTH, SOFT_HEIGHT)) as? SuccessResult }
  val sharp = async {
    val (w, h) = with(density) { sharpSize.width.roundToPx() to sharpSize.height.roundToPx() }
    loader.execute(request(context, url, w, h)) as? SuccessResult
  }
  val softResult = soft.await()
  val sharpResult = sharp.await()
  if (softResult == null && sharpResult == null) null
  else HeroLayer(art, soft = softResult?.image?.bitmap(), sharp = sharpResult?.image?.bitmap())
}

private const val BACKDROP_WIDTH = 1280
private const val BACKDROP_HEIGHT = 720

/**
 * Scrims for the region picture. The left scrim is solid up to the region's edge (25%), so the picture
 * fades into the background; the bottom one makes room for the rows.
 */
private fun Modifier.heroScrims(compact: Boolean) = drawWithCache {
  val bg = MyraColors.bg
  val clear = bg.copy(alpha = 0f)
  val left = if (compact) {
    Brush.horizontalGradient(.25f to bg, .33f to bg.copy(.9f), .45f to bg.copy(.6f), .64f to clear)
  } else {
    Brush.horizontalGradient(.25f to bg, .34f to bg.copy(.9f), .48f to bg.copy(.6f), .70f to clear)
  }
  val bottom = if (compact) {
    Brush.verticalGradient(.27f to clear, .43f to bg.copy(.72f), .51f to bg)
  } else {
    Brush.verticalGradient(.36f to clear, .61f to bg.copy(.88f), .72f to bg)
  }
  val top = Brush.verticalGradient(0f to Color(0xFF080E1A).copy(.65f), .22f to Color.Transparent)
  onDrawBehind {
    drawRect(top)
    drawRect(bottom)
    drawRect(left)
  }
}
