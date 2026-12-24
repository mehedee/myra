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

/** The Mac's hues, and one for each genre, so that a tile stays recognisable whatever picture leads it. */
private val hues = mapOf(
  HomeCategoryKind.ENGLISH_MOVIES.id to .54, HomeCategoryKind.HINDI_MOVIES.id to .95, HomeCategoryKind.ANIME.id to .99,
  HomeCategoryKind.OTHER_LANGUAGES.id to .49, HomeCategoryKind.TV_SERIES.id to .58, HomeCategoryKind.KOREAN_SERIES.id to .75,
  HomeCategoryKind.DOCUMENTARIES.id to .36, HomeCategoryKind.KIDS_AND_FAMILY.id to .10,
  "genre:Action" to .03, "genre:Adventure" to .08, "genre:Animation" to .13, "genre:Comedy" to .10, "genre:Crime" to .97,
  "genre:Documentary" to .36, "genre:Drama" to .60, "genre:Family" to .47, "genre:Fantasy" to .77, "genre:History" to .07,
  "genre:Horror" to .99, "genre:Music" to .87, "genre:Mystery" to .72, "genre:Romance" to .93, "genre:Science Fiction" to .54,
  "genre:Thriller" to .66, "genre:War" to .25, "genre:Western" to .06,
)

private fun plane(card: CategoryCard): Color {
  if (card.id == CategoryCard.ALL) return MyraColors.surfaceRaised
  return Color(PlaneColour.of(hues[card.id] ?: Math.floorMod(card.id.hashCode(), 100) / 100.0, .58))
}

/** A Browse tile: the category's name and size on its colour, beside its leading poster. */
@Composable
fun CategoryTile(card: CategoryCard, onClick: () -> Unit, modifier: Modifier = Modifier) {
  FocusSurface(onClick, "${card.name}, ${titles(card.count)}", MyraShapes.card, modifier.size(TileSize)) {
    Box(Modifier.fillMaxSize().background(plane(card)))
    if (card.id == CategoryCard.ALL) Icon(MyraIcons.grid, null, Modifier.align(Alignment.CenterEnd).padding(end = 18.dp).size(30.dp), tint = MyraColors.text2)
    else CardArt(card.art, artSize, Modifier.align(Alignment.CenterEnd).size(artSize).clip(slanted))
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
