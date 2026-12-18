package com.mehedee.myra.tv.player.subtitles

/** The rows of a subtitle style that a person can change, in the order that the screens list them. */
enum class StyleField(val label: String) {
  SIZE("Size"), COLOR("Text colour"), EDGE("Edge style"), BACKGROUND("Background"), POSITION("Position");

  /** The value as text, for the row. */
  fun valueOf(style: SubtitleStyle): String = when (this) {
    SIZE -> style.size.label
    COLOR -> style.color.label
    EDGE -> style.edge.label
    BACKGROUND -> if (style.background.percent == 0) "None" else "${style.background.percent}%"
    POSITION -> SubtitleStyleOptions.positionLabel(style.bottomOffset)
  }

  /** The style one step on from [style]; [delta] is 1 or -1. The steps stop at both ends. */
  fun step(style: SubtitleStyle, delta: Int): SubtitleStyle = when (this) {
    SIZE -> style.copy(size = moved(SubtitleSizeStep.entries, style.size, delta))
    COLOR -> style.copy(color = moved(SubtitleColor.entries, style.color, delta))
    EDGE -> style.copy(edge = moved(SubtitleEdge.entries, style.edge, delta))
    BACKGROUND -> style.copy(background = moved(SubtitleBackground.entries, style.background, delta))
    POSITION -> style.copy(bottomOffset = (style.bottomOffset + delta).coerceIn(0, SubtitleStyle.POSITIONS - 1))
  }

  private fun <T> moved(all: List<T>, current: T, delta: Int): T =
    all[(all.indexOf(current) + delta).coerceIn(0, all.lastIndex)]
}

object SubtitleStyleOptions {
  /** "Low", "Standard" and "High" are the three steps people ask for; the two outer steps go further. */
  fun positionLabel(step: Int): String = when (step.coerceIn(0, SubtitleStyle.POSITIONS - 1)) {
    0 -> "Low"
    1 -> "Standard"
    2 -> "High"
    3 -> "Higher"
    else -> "Highest"
  }

  /** "Large, outline": the short form for a row that leads to the settings. */
  fun summary(style: SubtitleStyle): String = "${style.size.label}, ${style.edge.label.lowercase()}"
}
