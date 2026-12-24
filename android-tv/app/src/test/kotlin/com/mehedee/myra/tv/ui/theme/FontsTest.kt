package com.mehedee.myra.tv.ui.theme

import android.graphics.Paint
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.core.content.res.ResourcesCompat
import com.mehedee.myra.tv.player.R
import com.mehedee.myra.tv.ui.TvTest
import com.mehedee.myra.tv.ui.components.CardArt
import com.mehedee.myra.tv.ui.components.PlaneTitle
import com.mehedee.myra.tv.ui.components.PosterSize
import com.mehedee.myra.tv.ui.model.artOf
import org.junit.Assert.assertTrue
import org.junit.Test

/** The two faces hold Latin only. Every other script must come from the system, not as empty boxes. */
class FontsTest : TvTest() {
  private val titles = listOf("The Last Orbit", "Amélie à Łódź", "तारे ज़मीन पर", "পথের পাঁচালী", "기생충")

  @Test fun everyScriptHasGlyphsInBothFaces() {
    for (font in listOf(R.font.display, R.font.inter)) {
      val paint = Paint().apply { typeface = ResourcesCompat.getFont(rule.activity, font) }
      for (title in titles) for (word in title.split(' ')) {
        assertTrue("$word has width", paint.measureText(word) > 0)
        word.filter { it.isLetter() }.forEach { assertTrue("$it in $title", paint.hasGlyph(it.toString())) }
      }
    }
  }

  @Test fun titlesInEveryScript() {
    rule.setContent {
      MyraTheme {
        Column(Modifier.fillMaxSize().background(Color(PlaneColour.fallback("fonts"))).padding(56.dp)) {
          titles.forEach { PlaneTitle(it) }
          Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            titles.forEach { CardArt(artOf(it), PosterSize, Modifier.size(PosterSize), name = it) }
          }
        }
      }
    }
    shot("fonts_scripts")
  }
}
