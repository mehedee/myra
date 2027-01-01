package com.mehedee.myra.tv.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

object MyraIcons {
  val mark = ImageVector.Builder("Myra", 27.dp, 23.dp, 54f, 46f)
    .addPath(nodes("M0 42V8Q0 -2 9 4L27 23V42L13 27V42Z"), fill = SolidColor(Color(0xFFF4F4F3)))
    .addPath(nodes("M27 23L45 4Q54 -2 54 8V42H41V27L27 42Z"), fill = SolidColor(Color(0xFF8B7CFF)))
    .build()
  val mic = icon("mic", "M9 5a3 3 0 1 1 6 0v7a3 3 0 1 1 -6 0zM5 10v2a7 7 0 0 0 14 0v-2M12 19v4")
  val clock = icon("clock", "M12 2a10 10 0 1 0 0 20a10 10 0 1 0 0 -20M12 6v6l4 3")
  val shuffle = icon("shuffle", "M2 6h3c6 0 8 12 14 12h3l-4 -4m4 4l-4 4M2 18h3l4 -3M14 8l4 -2h4l-4 -4m4 4l-4 4")
  val moon = icon("moon", "M10 3a9 9 0 1 0 11 12A10 10 0 0 1 10 3Z")
  val delete = icon("delete", "M8 4h14v16H8L1 12zM11 8l7 8m0 -8l-7 8")
  val search = icon("search", "M2.5 10a7.5 7.5 0 1 0 15 0a7.5 7.5 0 1 0 -15 0 M16 16l6 6")
  val home = icon("home", "M3 10l9 -8 9 8v11h-6v-7H9v7H3z")
  val thumbUp = icon("thumbUp", "M7 10v11H3V10zM7 10l5 -8q3 0 2.5 3L14 9h6q2 0 1.5 2.5l-2 8q-.5 1.5 -2 1.5H7")
  val thumbDown = icon("thumbDown", "M7 14V3H3v11zM7 14l5 8q3 0 2.5 -3L14 15h6q2 0 1.5 -2.5l-2 -8q-.5 -1.5 -2 -1.5H7")
  val heart = icon("heart", "M12 21L3.5 12.5a5.5 5.5 0 0 1 8.5 -7a5.5 5.5 0 0 1 8.5 7z")
  val movie = icon("movie", "M2 10h20v10H2zM2 10L1 5l20 -4 1 5zM6 4l4 4m3 -5 4 4")
  val series = icon("series", "M3.5 4h17q2 0 2 2v10q0 2 -2 2h-17q-2 0 -2 -2V6q0 -2 2 -2zM8 21h8")
  private const val bookmarkPath = "M5 3h14v19l-7 -5 -7 5z"
  val filters = icon("filters", "M3 6h18M6 12h12M10 18h4")
  val grid = icon("grid", "M3 3h7v7H3zM14 3h7v7h-7zM3 14h7v7H3zM14 14h7v7h-7z")
  val globe = icon("globe", "M2 12a10 10 0 1 0 20 0a10 10 0 1 0 -20 0M2 12h20M12 2c3 3 4.5 6.5 4.5 10S15 19 12 22C9 19 7.5 15.5 7.5 12S9 5 12 2")
  val bookmark = icon("bookmark", bookmarkPath)
  val bookmarkFilled = icon("bookmarkFilled", bookmarkPath, true)
  val settings = icon("settings", "M10 2h4l1 3 2 1 3 -.5 2 3 -2 3v2l2 3 -2 3 -3 -.5 -2 1 -1 3h-4l-1 -3 -2 -1 -3 .5 -2 -3 2 -3v-2l-2 -3 2 -3 3 .5 2 -1Z M8.5 12a3.5 3.5 0 1 0 7 0a3.5 3.5 0 1 0 -7 0")
  val folder = icon("folder", "M2 5h7l2 3h11v12H2z")
  val play = icon("play", "M6 3Q6 1 8 2L22 11Q23 12 22 13L8 22Q6 23 6 21Z", true)
  val info = icon("info", "M2 12a10 10 0 1 0 20 0a10 10 0 1 0 -20 0M12 11v6m0 -11v.5")
  val check = icon("check", "M3 12l6 6L21 5")
  val versions = icon("versions", "M1 8l11 -6 11 6 -11 6zM2 13l10 5 10 -5M2 17l10 5 10 -5")
  val external = icon("external", "M12 4H4v16h16v-8M10 14L21 3h-6M21 3v6")
  val similar = icon("similar", "M10 4Q10 13 2 14Q10 15 10 23Q11 15 19 14Q11 13 10 4ZM19 1v7m-3 -3.5h6")
  val trailer = movie
  private const val starPath = "M12 1l3.4 7.1 7.6 1.1 -5.5 5.4 1.3 7.4 -6.8 -3.5L5.2 22l1.3 -7.4L1 9.2 8.6 8.1z"
  val star = icon("star", starPath, true)
  val emptyStar = icon("emptyStar", starPath)
  val bell = icon("bell", "M6 17V10a6 6 0 0 1 12 0v7l2 2H4zM10 22h4")
  val note = icon("note", "M4 2h16v13l-6 6H4zM14 21v-6h6M8 8h8M8 12h3")
  val audio = icon("audio", "M3 9v6h4l5 4V5L7 9zM16 8.5a5 5 0 0 1 0 7M19 5.5a9 9 0 0 1 0 13")
  val subtitles = icon("subtitles", "M3 5h18v14H3zM7 11h4M13 11h4M7 15h2M12 15h5")
  val plus = icon("plus", "M12 3v18M3 12h18")
  val back = icon("back", "M21 12H3l8 -8M3 12l8 8")
  val next = icon("next", "M9 5l7 7 -7 7")
  val hide = icon("hide", "M3 3l18 18M10.6 6.1A9.5 9.5 0 0 1 12 6c5 0 9 6 9 6a15 15 0 0 1 -3 3.5M6.5 7.5C4 9.2 3 12 3 12s4 6 9 6c1.3 0 2.5 -.3 3.5 -.8M9.9 10a3 3 0 0 0 4.1 4.1")
  val lock = icon("lock", "M5 11h14v10H5zM8 11V7a4 4 0 0 1 8 0v4")
  val franchise = icon("franchise", "M2 7l10 -5 10 5 -10 5zM2 12l10 5 10 -5M2 17l10 5 10 -5")

  private fun nodes(path: String) = PathParser().parsePathString(path).toNodes()

  private fun icon(name: String, path: String, solid: Boolean = false): ImageVector =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
      .addPath(
        nodes(path), fill = if (solid) SolidColor(Color.White) else null,
        stroke = if (solid) null else SolidColor(Color.White), strokeLineWidth = 1.9f,
        strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
      ).build()
}
