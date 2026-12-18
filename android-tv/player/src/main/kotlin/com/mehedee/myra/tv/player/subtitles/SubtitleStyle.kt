package com.mehedee.myra.tv.player.subtitles

import kotlin.math.abs

enum class SubtitleSizeStep(val label: String, val scale: Float) {
  EXTRA_SMALL("Extra small", 0.7f),
  SMALL("Small", 0.85f),
  MEDIUM("Medium", 1f),
  LARGE("Large", 1.3f),
  EXTRA_LARGE("Extra large", 1.6f),
}

enum class SubtitleColor(val label: String, val argb: Int) {
  WHITE("White", 0xFFFFFFFF.toInt()),
  YELLOW("Yellow", 0xFFFFE000.toInt()),
  LIGHT_GREY("Light grey", 0xFFCDD3DB.toInt()),
  CYAN("Cyan", 0xFF00E5FF.toInt()),
}

/** The values equal Media3's CaptionStyleCompat.EDGE_TYPE_*. */
enum class SubtitleEdge(val label: String, val edgeType: Int) {
  NONE("None", 0),
  OUTLINE("Outline", 1),
  DROP_SHADOW("Drop shadow", 2),
}

/** The share of the box behind the text that shows. 0 is no box. */
enum class SubtitleBackground(val percent: Int) {
  NONE(0), QUARTER(25), HALF(50), MOST(75), FULL(100);

  val argb: Int get() = (percent * 255 / 100 shl 24) // Black, with this alpha.
}

/**
 * How subtitles look. [bottomOffset] is a step from 0 (lowest) to [POSITIONS] - 1 (highest); each
 * step lifts the text by [POSITION_STEP] of the picture height.
 */
data class SubtitleStyle(
  val size: SubtitleSizeStep = SubtitleSizeStep.MEDIUM,
  val color: SubtitleColor = SubtitleColor.WHITE,
  val edge: SubtitleEdge = SubtitleEdge.OUTLINE,
  val background: SubtitleBackground = SubtitleBackground.NONE,
  val bottomOffset: Int = DEFAULT_POSITION,
) {
  /** The value for SubtitleView.setBottomPaddingFraction. */
  val bottomPaddingFraction: Float
    get() = BASE_PADDING + bottomOffset.coerceIn(0, POSITIONS - 1) * POSITION_STEP

  /** Multiplied by SubtitleView.DEFAULT_TEXT_SIZE_FRACTION. */
  val textScale: Float get() = size.scale

  /** One line that [decode] reads back. */
  fun encode(): String = "size=${size.name};color=${color.name};edge=${edge.name};bg=${background.name};pos=$bottomOffset"

  companion object {
    const val POSITIONS = 5
    const val DEFAULT_POSITION = 1
    private const val BASE_PADDING = 0.03f
    private const val POSITION_STEP = 0.05f
    val DEFAULT = SubtitleStyle()

    /** [text] from [encode]. Anything missing or unknown falls back to [fallback]'s value. */
    fun decode(text: String?, fallback: SubtitleStyle = DEFAULT): SubtitleStyle {
      if (text.isNullOrBlank()) return fallback
      val fields = text.split(';').mapNotNull { part ->
        part.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0].trim() to it[1].trim() }
      }.toMap()
      return SubtitleStyle(
        size = SubtitleSizeStep.entries.firstOrNull { it.name == fields["size"] } ?: fallback.size,
        color = SubtitleColor.entries.firstOrNull { it.name == fields["color"] } ?: fallback.color,
        edge = SubtitleEdge.entries.firstOrNull { it.name == fields["edge"] } ?: fallback.edge,
        background = SubtitleBackground.entries.firstOrNull { it.name == fields["bg"] } ?: fallback.background,
        bottomOffset = fields["pos"]?.toIntOrNull()?.coerceIn(0, POSITIONS - 1) ?: fallback.bottomOffset,
      )
    }

    /** The size that the 0.2.x setting (Small, Medium, Large, Extra large) meant. */
    fun legacySize(index: Int): SubtitleSizeStep = when (index) {
      0 -> SubtitleSizeStep.SMALL
      2 -> SubtitleSizeStep.LARGE
      3 -> SubtitleSizeStep.EXTRA_LARGE
      else -> SubtitleSizeStep.MEDIUM
    }

    /**
     * The nearest of Myra's choices to what Android's caption settings say, or [DEFAULT] when the
     * user has not turned captions on there.
     */
    fun fromSystem(system: SystemCaptions?): SubtitleStyle {
      if (system == null || !system.enabled) return DEFAULT
      val alpha = (system.backgroundColor ushr 24) / 255f
      return SubtitleStyle(
        size = SubtitleSizeStep.entries.minBy { abs(it.scale - system.fontScale) },
        color = SubtitleColor.entries.minBy { colorDistance(it.argb, system.foregroundColor) },
        edge = when (system.edgeType) {
          1 -> SubtitleEdge.OUTLINE
          2, 3, 4 -> SubtitleEdge.DROP_SHADOW
          else -> SubtitleEdge.NONE
        },
        background = when {
          alpha >= 0.625f -> SubtitleBackground.MOST
          alpha >= 0.25f -> SubtitleBackground.HALF
          else -> SubtitleBackground.NONE
        },
      )
    }

    private fun colorDistance(a: Int, b: Int): Int {
      fun channel(color: Int, shift: Int) = (color ushr shift) and 0xFF
      return listOf(16, 8, 0).sumOf { val d = channel(a, it) - channel(b, it); d * d }
    }
  }
}

/** The caption settings of Android (CaptioningManager), as plain values. */
data class SystemCaptions(
  val enabled: Boolean,
  val foregroundColor: Int,
  val backgroundColor: Int,
  /** CaptioningManager.CaptionStyle.EDGE_TYPE_*: 0 none, 1 outline, 2 drop shadow, 3 raised, 4 depressed. */
  val edgeType: Int,
  val fontScale: Float,
)
