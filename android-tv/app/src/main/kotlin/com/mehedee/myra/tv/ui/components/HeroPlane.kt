package com.mehedee.myra.tv.ui.components

import android.content.Context
import android.graphics.Bitmap
import androidx.collection.LruCache
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.LocalContentColor
import coil3.BitmapImage
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.request.bitmapConfig
import coil3.size.Precision
import coil3.toBitmap
import com.mehedee.myra.tv.ui.model.Art
import com.mehedee.myra.tv.ui.theme.LocalPlane
import com.mehedee.myra.tv.ui.theme.LocalReducedMotion
import com.mehedee.myra.tv.ui.theme.Motion
import com.mehedee.myra.tv.ui.theme.PlaneColour
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Height of a hero, and the part of its width that the picture takes at the right. */
val HeroHeight = 318.dp
private const val PICTURE = .56f

/** The one diagonal that joins plane and picture: 78 dp over a hero of 318 dp, and the same angle at any height. */
private const val SLANT = 78f / 318f
private val diagonal = GenericShape { size, _ ->
  moveTo(size.height * SLANT, 0f)
  lineTo(size.width, 0f)
  lineTo(size.width, size.height)
  lineTo(0f, size.height)
  close()
}

/** Faces sit in the upper part of a poster, so a cropped one is not centred. */
private val upper = BiasAlignment(0f, -.4f)

private class Layer(val art: Art, val colour: Color, val picture: ImageBitmap?)

/** What a hero shows: the colour of [art]'s picture and the picture. */
class Plane internal constructor(internal val colour: State<Color>, private val layer: State<Any?>, internal val alpha: () -> Float) {
  internal val art: Art? get() = (layer.value as? Layer)?.art
  internal val picture: ImageBitmap? get() = (layer.value as? Layer)?.picture
}

/**
 * The plane and picture of [art]. A new [art] waits until focus rests, then loads off screen while the old
 * picture stays. Colour and picture change together, in 200 ms. A newer choice cancels an older one.
 * Until a first picture has loaded, the colour generated from the title stands in.
 */
@Composable
fun rememberPlane(art: Art?): Plane {
  val reduced = LocalReducedMotion.current
  val context = LocalContext.current
  var wanted by remember { mutableStateOf(art) }
  LaunchedEffect(art) {
    if (wanted != art) {
      if (wanted != null && !reduced) delay(Motion.settle)
      wanted = art
    }
  }
  val layer = remember { mutableStateOf<Layer?>(wanted?.let { Layer(it, Color(it.startColor), null) }) }
  val fade = remember { Animatable(1f) }
  LaunchedEffect(wanted) {
    val next = wanted?.let { load(context, it) }
    // The first picture of a page simply appears with its colour.
    if (!reduced && next != null && layer.value != null) fade.snapTo(0f)
    layer.value = next
    fade.animateTo(1f, tween(Motion.page))
  }
  val colour = animateColorAsState(
    layer.value?.colour ?: Color(NO_ART), if (reduced) snap() else tween(Motion.page), label = "plane",
  )
  return remember(layer, fade) { Plane(colour, layer) { fade.value } }
}

private const val NO_ART = 0xFF242527

/** A flat plane of colour with the picture at its right, cut on one diagonal. No scrim and no blur. */
@Composable
fun HeroPlane(plane: Plane, modifier: Modifier = Modifier) {
  Box(modifier.drawBehind { drawRect(plane.colour.value) }) {
    val art = plane.art ?: return@Box
    Box(
      Modifier.align(Alignment.TopEnd).fillMaxWidth(PICTURE).fillMaxHeight().clip(diagonal)
        .graphicsLayer { alpha = plane.alpha() }.testTag("hero:art"),
    ) {
      val picture = art.drawable?.let { ImageBitmap.imageResource(it) } ?: plane.picture
      if (picture != null) Image(picture, null, Modifier.fillMaxSize(), alignment = if (picture.height > picture.width) upper else Alignment.Center, contentScale = ContentScale.Crop)
      else Box(Modifier.fillMaxSize().coverArt(art))
    }
  }
}

/** Content on [plane]: white text, quieter text in white too, and buttons that take the plane's colour as ink. */
@Composable
fun OnPlane(plane: Plane, content: @Composable () -> Unit) =
  CompositionLocalProvider(LocalPlane provides plane.colour, LocalContentColor provides Color.White, content = content)

/** The plane colour of [art]'s picture alone, for a small card. Its generated colour stands in until it is known. */
@Composable
fun rememberPlaneColour(art: Art): State<Color> {
  val context = LocalContext.current
  val colour = remember(art) { mutableStateOf(Color(art.url?.let(planes::get) ?: art.startColor)) }
  LaunchedEffect(art) {
    val found = when {
      art.drawable != null -> ImageBitmap.imageResource(context.resources, art.drawable).planeColour()
      art.url != null -> planeColour(context, art.url)
      else -> null
    }
    colour.value = Color(found ?: art.startColor)
  }
  return colour
}

private suspend fun load(context: Context, art: Art): Layer = coroutineScope {
  val fallback = Color(art.startColor)
  val url = art.url
  when {
    art.drawable != null -> Layer(art, Color(ImageBitmap.imageResource(context.resources, art.drawable).planeColour()), null)
    url == null -> Layer(art, fallback, null)
    else -> {
      val colour = async { planeColour(context, url) }
      val picture = picture(context, url, PICTURE_WIDTH, PICTURE_HEIGHT)
      Layer(art, colour.await()?.let { Color(it) } ?: fallback, picture?.asImageBitmap())
    }
  }
}

private const val PICTURE_WIDTH = 1076
private const val PICTURE_HEIGHT = 636

/** Planes by picture address. A colour is eight bytes, a picture is read once. */
private val planes = LruCache<String, Long>(2_000)

private suspend fun planeColour(context: Context, url: String): Long? {
  planes[url]?.let { return it }
  val small = picture(context, url, 64, 64) ?: return null
  return withContext(Dispatchers.Default) { small.asImageBitmap().planeColour() }.also { planes.put(url, it) }
}

private fun ImageBitmap.planeColour(): Long {
  val small = Bitmap.createScaledBitmap(asAndroidBitmap(), 16, 16, true)
  return PlaneColour.of(IntArray(256).also { small.getPixels(it, 0, 16, 0, 0, 16, 16) })
}

/** Decoded off the main thread by the image loader. Null when it cannot be read. */
private suspend fun picture(context: Context, url: String, width: Int, height: Int): Bitmap? {
  val request = ImageRequest.Builder(context).data(url).size(width, height).precision(Precision.EXACT)
    .allowHardware(false).bitmapConfig(Bitmap.Config.ARGB_8888).build()
  val image = (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image ?: return null
  return (image as? BitmapImage)?.bitmap ?: image.toBitmap()
}
