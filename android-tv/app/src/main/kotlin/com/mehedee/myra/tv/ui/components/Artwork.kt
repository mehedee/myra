package com.mehedee.myra.tv.ui.components

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.request.ImageRequest
import coil3.request.allowRgb565
import coil3.request.bitmapConfig
import coil3.size.Precision
import com.mehedee.myra.tv.ui.model.Art
import com.mehedee.myra.tv.ui.theme.MyraType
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

/** The Mac's generated cover: the title's own colour, cut by one lighter diagonal. Not drawn while [hidden]. */
internal fun Modifier.coverArt(art: Art, hidden: () -> Boolean = { false }) = drawWithCache {
  val start = size.width * if (size.width > size.height) .62f else .5f
  val cut = Path().apply {
    moveTo(start + size.width * .28f, 0f)
    lineTo(size.width, 0f)
    lineTo(size.width, size.height)
    lineTo(start, size.height)
    close()
  }
  onDrawBehind {
    if (hidden()) return@onDrawBehind
    drawRect(Color(art.startColor))
    clipRect { drawPath(cut, Color(art.endColor)) }
  }
}

/** The name on a generated cover, bottom left in the display face. */
@Composable
private fun BoxScope.CoverName(name: String, size: DpSize) {
  val wide = size.width > size.height
  // A long word must fit on one line.
  val longest = remember(name) { name.split(' ', '-').maxOf { it.length } }
  val fit = (size.width.value - 20) / (longest * .74f)
  val font = fit.coerceIn(11f, 15f)
  Text(
    name, Modifier.align(Alignment.BottomStart).padding(10.dp),
    style = MyraType.cover.copy(fontSize = font.sp, lineHeight = (font * 1.2f).sp),
    color = Color.White, maxLines = if (wide) 2 else 5, overflow = TextOverflow.Ellipsis,
  )
}

/**
 * Card artwork, decoded at the card's pixel size in RGB_565. Without a picture, or when it cannot be
 * read, the generated cover stands there. [name] is written on it; null where the name is beside it.
 */
@Composable
fun CardArt(art: Art, size: DpSize, modifier: Modifier = Modifier, name: String? = null) {
  if (art.drawable != null) {
    Box(modifier) {
      Image(painterResource(art.drawable), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
      if (art.overlayTitle && name != null) CoverName(name, size)
    }
    return
  }
  // The picture fills the card, so the cover under it is drawn only until it is there.
  val loaded = remember(art.url) { mutableStateOf(false) }
  Box(modifier.coverArt(art) { loaded.value }) {
    var missing by remember(art.url) { mutableStateOf(art.url == null) }
    if (missing && name != null) CoverName(name, size)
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
      AsyncImage(
        request, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(),
        onSuccess = { loaded.value = true }, onError = { missing = true },
      )
    }
  }
}
