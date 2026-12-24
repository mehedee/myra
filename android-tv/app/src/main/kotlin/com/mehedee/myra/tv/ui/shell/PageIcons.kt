package com.mehedee.myra.tv.ui.shell

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/** Icons of the library pages, drawn with the same line as MyraIcons. The tint of an Icon replaces the colour. */
object PageIcons {
  val collection: ImageVector = ImageVector.Builder("collection", 24.dp, 24.dp, 24f, 24f)
    .addPath(
      PathParser().parsePathString("M2 5h7l2 3h11v12H2z").toNodes(),
      stroke = SolidColor(Color.White), strokeLineWidth = 1.9f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
    ).build()
}
