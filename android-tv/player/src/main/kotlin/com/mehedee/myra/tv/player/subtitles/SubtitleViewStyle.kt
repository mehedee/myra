@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.mehedee.myra.tv.player.subtitles

import android.graphics.Color
import android.view.accessibility.CaptioningManager
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.SubtitleView

/** The caption style that Media3 draws for [style]. */
fun SubtitleStyle.toCaptionStyle(): CaptionStyleCompat = CaptionStyleCompat(
  color.argb,
  background.argb,
  Color.TRANSPARENT,
  edge.edgeType,
  Color.BLACK,
  null,
)

/** Shows [style]: colour, edge, box, size and height. The style of the file's own markup does not override it. */
fun SubtitleView.applyStyle(style: SubtitleStyle) {
  setApplyEmbeddedStyles(false)
  setApplyEmbeddedFontSizes(false)
  setStyle(style.toCaptionStyle())
  setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * style.textScale)
  setBottomPaddingFraction(style.bottomPaddingFraction)
}

/** Android's caption settings as plain values, for [SubtitleStyle.fromSystem]. */
fun CaptioningManager.toSystemCaptions(): SystemCaptions {
  val user = userStyle
  return SystemCaptions(
    enabled = isEnabled,
    foregroundColor = user.foregroundColor,
    backgroundColor = user.backgroundColor,
    edgeType = user.edgeType,
    fontScale = fontScale,
  )
}
