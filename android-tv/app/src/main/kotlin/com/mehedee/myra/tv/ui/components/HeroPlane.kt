package com.mehedee.myra.tv.ui.components

import android.content.Context
import android.graphics.Bitmap
import androidx.collection.LruCache
import androidx.compose.animation.Animatable
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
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
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Height of a hero, and the part of its width that the picture takes at the right. */
val HeroHeight = 318.dp
private const val PICTURE = .56f

/** The one diagonal that joins plane and picture: 78 dp over a hero of 318 dp, and the same angle at any height. */
private const val SLANT = 78f / 318f

/** Faces sit in the upper part of a poster, so a cropped one is not centred. */
private val upper = BiasAlignment(0f, -.4f)

private class Layer(val art: Art, val colour: Color, val picture: ImageBitmap?)

/**
 * What a hero shows: the colour of [art]'s picture and the picture. [colour] fades from one to the next and is read
 * only while drawing. [ink] is the colour at the end of that fade, for what must be composed with it.
 */
class Plane internal constructor(
  internal val colour: State<Color>, internal val ink: State<Color>, private val layer: State<Any?>, internal val alpha: () -> Float,
) {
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
  val current = rememberUpdatedState(art)
  return rememberPlane { current.value }
}

/** Like the other one, for an [art] that follows the focus: the page that calls this is not composed again for it. */
@Composable
fun rememberPlane(art: () -> Art?): Plane {
  val reduced = LocalReducedMotion.current
  val context = LocalContext.current
  val latest by rememberUpdatedState(art)
  val wanted = remember { mutableStateOf(Snapshot.withoutReadObservation { art() }) }
  val layer = remember { mutableStateOf(Snapshot.withoutReadObservation { wanted.value }?.let { Layer(it, Color(it.startColor), null) }) }
  val fade = remember { Animatable(1f) }
  val colour = remember { Animatable(Snapshot.withoutReadObservation { layer.value }.ink) }
  LaunchedEffect(reduced) {
    snapshotFlow { latest() }.collectLatest {
      if (wanted.value != it) {
        if (wanted.value != null && !reduced) delay(Motion.settle)
        wanted.value = it
      }
    }
  }
  LaunchedEffect(reduced) {
    val animations = this
    snapshotFlow { wanted.value }.collectLatest { art ->
      val next = art?.let { load(context, it) }
      // The first picture of a page simply appears with its colour.
      if (!reduced && next != null && layer.value != null) fade.snapTo(0f)
      layer.value = next
      // Not cancelled by the next choice: it goes on until that one has loaded.
      animations.launch { colour.animateTo(next.ink, if (reduced) snap() else tween(Motion.page)) }
      animations.launch { fade.animateTo(1f, tween(Motion.page)) }
    }
  }
  return remember { Plane(colour.asState(), derivedStateOf { layer.value.ink }, layer) { fade.value } }
}

private val Layer?.ink: Color get() = this?.colour ?: Color(NO_ART)

private const val NO_ART = 0xFF242527

/**
 * A flat plane of colour with the picture at its right, cut on one diagonal. No scrim and no blur. The plane's own
 * corner lies over the picture: that costs a TV less than a picture clipped to a path.
 */
@Composable
fun HeroPlane(plane: Plane, modifier: Modifier = Modifier) {
  val picture = plane.picture
  // Nothing shows through a whole picture, so the plane is not painted under it.
  val covers = remember(picture) { picture?.asAndroidBitmap()?.hasAlpha() == false }
  Box(modifier.drawBehind {
    val width = if (covers && plane.alpha() == 1f) size.width * (1 - PICTURE) + 1f else size.width
    drawRect(plane.colour.value, size = Size(width, size.height))
  }) {
    val art = plane.art ?: return@Box
    Box(
      Modifier.align(Alignment.TopEnd).fillMaxWidth(PICTURE).fillMaxHeight().drawWithCache {
        val corner = Path().apply {
          moveTo(-1f, 0f)
          lineTo(size.height * SLANT, 0f)
          lineTo(0f, size.height)
          lineTo(-1f, size.height)
          close()
        }
        onDrawWithContent {
          drawContent()
          drawPath(corner, plane.colour.value)
        }
      }.testTag("hero:art"),
    ) {
      if (picture != null) Image(
        picture, null,
        // One picture fades without a buffer of its own.
        Modifier.fillMaxSize().graphicsLayer {
          alpha = plane.alpha()
          compositingStrategy = CompositingStrategy.ModulateAlpha
        },
        alignment = if (picture.height > picture.width) upper else Alignment.Center, contentScale = ContentScale.Crop,
      )
      else Box(Modifier.fillMaxSize().graphicsLayer { alpha = plane.alpha() }.coverArt(art))
    }
  }
}

/** Content on [plane]: white text, quieter text in white too, and buttons that take the plane's colour, or [ink], as theirs. */
@Composable
fun OnPlane(plane: Plane, ink: State<Color> = plane.ink, content: @Composable () -> Unit) =
  CompositionLocalProvider(LocalPlane provides ink, LocalContentColor provides Color.White, content = content)

/** The plane colour of [art]'s picture alone, for a small card. Its generated colour stands in until it is known. */
@Composable
fun rememberPlaneColour(art: Art): State<Color> {
  val context = LocalContext.current
  val colour = remember(art) { mutableStateOf(Color(art.source?.let(planes::get) ?: art.startColor)) }
  LaunchedEffect(art) {
    colour.value = Color(planeColour(context, art) ?: art.startColor)
  }
  return colour
}

private suspend fun load(context: Context, art: Art): Layer = coroutineScope {
  val colour = async { planeColour(context, art) }
  val picture = when {
    art.drawable != null -> bundled(context, art.drawable)
    art.url != null -> picture(context, art.url, PICTURE_WIDTH, PICTURE_HEIGHT, measured = false)?.asImageBitmap()
    else -> null
  }
  Layer(art, Color(colour.await() ?: art.startColor), picture)
}

/** Where pictures that the image loader does not handle are decoded and measured; tests replace it. */
internal var decoding: CoroutineDispatcher = Dispatchers.Default

private suspend fun bundled(context: Context, id: Int): ImageBitmap =
  withContext(decoding) { ImageBitmap.imageResource(context.resources, id) }

/** What the picture of [Art] is read from; null for a generated one. */
private val Art.source: String? get() = drawable?.let { "drawable:$it" } ?: url

private const val PICTURE_WIDTH = 1076
private const val PICTURE_HEIGHT = 636

/** Planes by [source]. A colour is eight bytes, a picture is read once. */
private val planes = LruCache<String, Long>(2_000)

private suspend fun planeColour(context: Context, art: Art): Long? {
  val source = art.source ?: return null
  planes[source]?.let { return it }
  val small = if (art.drawable != null) bundled(context, art.drawable) else picture(context, source, 64, 64)?.asImageBitmap() ?: return null
  return withContext(decoding) { small.planeColour() }.also { planes.put(source, it) }
}

private fun ImageBitmap.planeColour(): Long {
  val small = Bitmap.createScaledBitmap(asAndroidBitmap(), 16, 16, true)
  return PlaneColour.of(IntArray(256).also { small.getPixels(it, 0, 16, 0, 0, 16, 16) })
}

/**
 * Decoded off the main thread by the image loader. Null when it cannot be read. Only a [measured] one has pixels to
 * read; any other goes straight to the graphics memory, so that no frame waits for its upload.
 */
private suspend fun picture(context: Context, url: String, width: Int, height: Int, measured: Boolean = true): Bitmap? {
  val request = ImageRequest.Builder(context).data(url).size(width, height).precision(Precision.EXACT)
    .apply { if (measured) allowHardware(false).bitmapConfig(Bitmap.Config.ARGB_8888) }.build()
  val image = (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image ?: return null
  return (image as? BitmapImage)?.bitmap ?: image.toBitmap()
}
