package com.mehedee.myra.tv.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.mehedee.myra.tv.core.home.HomeCategoryKind
import com.mehedee.myra.tv.ui.model.CategoryCard
import com.mehedee.myra.tv.ui.theme.MyraColors
import com.mehedee.myra.tv.ui.theme.MyraShapes
import com.mehedee.myra.tv.ui.theme.MyraType
import com.mehedee.myra.tv.ui.theme.PlaneColour

private val artSize = DpSize(78.dp, 106.dp)

/** The artwork leans in from the right, as on the Mac. */
private val slanted = GenericShape { size, _ ->
  moveTo(size.width * .24f, 0f)
  lineTo(size.width, 0f)
  lineTo(size.width, size.height)
  lineTo(0f, size.height)
  close()
}

fun titles(count: Int) = if (count == 1) "1 title" else "%,d titles".format(count)

/** A category keeps one colour whatever picture leads it, so that tiles stay recognisable. The Mac's hues. */
private fun plane(card: CategoryCard): Color {
  val hue = when (HomeCategoryKind.fromId(card.id)) {
    HomeCategoryKind.ENGLISH_MOVIES -> .54
    HomeCategoryKind.HINDI_MOVIES -> .95
    HomeCategoryKind.ANIME -> .99
    HomeCategoryKind.OTHER_LANGUAGES -> .49
    HomeCategoryKind.TV_SERIES, null -> .58
    HomeCategoryKind.KOREAN_SERIES -> .75
    HomeCategoryKind.DOCUMENTARIES -> .36
    HomeCategoryKind.KIDS_AND_FAMILY -> .10
  }
  return Color(PlaneColour.of(hue, .58))
}

/** A Browse tile: the category's name and size on its colour, beside its leading poster. */
@Composable
fun CategoryTile(card: CategoryCard, onClick: () -> Unit, modifier: Modifier = Modifier) {
  FocusSurface(onClick, "${card.name}, ${titles(card.count)}", MyraShapes.card, modifier.size(TileSize)) {
    Box(Modifier.fillMaxSize().background(plane(card)))
    CardArt(card.art, artSize, Modifier.align(Alignment.CenterEnd).size(artSize).clip(slanted))
    Column(Modifier.padding(12.dp).width(106.dp).fillMaxHeight()) {
      Text(
        // A long word must fit on one line: "Documentaries".
        card.name, style = if (card.name.split(" ").any { it.length > 10 }) MyraType.cover.copy(fontSize = 12.5.sp, lineHeight = 16.sp) else MyraType.cover,
        color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis,
      )
      Spacer(Modifier.weight(1f))
      Text(titles(card.count), style = MyraType.caption, color = Color.White.copy(alpha = PlaneColour.QUIET), maxLines = 1)
    }
  }
}

/** The last Browse tile: every title of the library with the filters. [total] is null until it is known. */
@Composable
fun FiltersTile(total: Int?, onClick: () -> Unit, modifier: Modifier = Modifier) {
  val all = total?.let { "All ${titles(it)}" } ?: "All titles"
  FocusSurface(onClick, "Filters, $all", MyraShapes.card, modifier.size(TileSize), containerColor = MyraColors.surfaceRaised) {
    Column(Modifier.padding(12.dp).fillMaxSize()) {
      Icon(MyraIcons.filters, null, Modifier.size(22.dp))
      Spacer(Modifier.weight(1f))
      Text("Filters", style = MyraType.cover, color = Color.White)
      Text(all, Modifier.padding(top = 2.dp), style = MyraType.caption, color = MyraColors.text2, maxLines = 1)
    }
  }
}
