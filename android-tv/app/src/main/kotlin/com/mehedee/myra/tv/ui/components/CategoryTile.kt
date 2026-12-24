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
import androidx.compose.ui.text.font.FontWeight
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
private fun plane(id: String): Color {
  val hue = when (HomeCategoryKind.fromId(id)) {
    HomeCategoryKind.ENGLISH_MOVIES -> .54f
    HomeCategoryKind.HINDI_MOVIES -> .95f
    HomeCategoryKind.ANIME -> .99f
    HomeCategoryKind.OTHER_LANGUAGES -> .49f
    HomeCategoryKind.TV_SERIES, null -> .58f
    HomeCategoryKind.KOREAN_SERIES -> .75f
    HomeCategoryKind.DOCUMENTARIES -> .36f
    HomeCategoryKind.KIDS_AND_FAMILY -> .10f
  }
  return Color.hsv(hue * 360, .58f, .42f)
}

/** A Browse tile: the category's name and size on its colour, beside its leading poster. */
@Composable
fun CategoryTile(card: CategoryCard, onClick: () -> Unit, modifier: Modifier = Modifier) {
  FocusSurface(onClick, "${card.name}, ${titles(card.count)}", MyraShapes.card, modifier.size(TileSize)) {
    Box(Modifier.fillMaxSize().background(plane(card.id)))
    CardArt(card.art, artSize, Modifier.align(Alignment.CenterEnd).size(artSize).clip(slanted))
    Column(Modifier.padding(12.dp).width(106.dp).fillMaxHeight()) {
      Text(
        card.name, style = MyraType.title.copy(
          // A long word must fit on one line: "Documentaries".
          fontSize = if (card.name.split(" ").any { it.length > 11 }) 15.sp else 17.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold,
        ),
        color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis,
      )
      Spacer(Modifier.weight(1f))
      Text(titles(card.count), style = MyraType.caption, color = Color.White.copy(alpha = .88f), maxLines = 1)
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
      Text("Filters", style = MyraType.title.copy(fontSize = 17.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold), color = Color.White)
      Text(all, Modifier.padding(top = 2.dp), style = MyraType.caption, color = MyraColors.text2, maxLines = 1)
    }
  }
}
