@file:OptIn(ExperimentalTextApi::class)

package com.mehedee.myra.tv.player.ui

import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import com.mehedee.myra.tv.player.R

/**
 * The app's two faces, both under the SIL Open Font License (assets/licenses). They hold Latin and
 * Latin Extended only; Android draws Bangla, Devanagari and Korean with its own fonts.
 * The player module holds them because the app and the player both use them.
 */
object MyraFonts {
  /** Mona Sans at width 125 and weight 750, renamed as its licence asks of a changed font: page titles, hero titles, generated covers and tiles. Nothing else. */
  val display = FontFamily(Font(R.font.display, FontWeight.Bold))

  /** Inter, one variable file. */
  val text = FontFamily(
    listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold).map {
      Font(R.font.inter, it, variationSettings = FontVariation.Settings(FontVariation.weight(it.weight)))
    },
  )
}
