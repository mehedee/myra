package com.mehedee.myra.tv.player.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text

/** The words of the body line: "Three episodes have played since you last pressed a button." */
internal fun stillWatchingBody(episodes: Int): String {
  val count = when (episodes) {
    1 -> "One episode has"
    2 -> "Two episodes have"
    3 -> "Three episodes have"
    else -> "$episodes episodes have"
  }
  return "$count played since you last pressed a button. Your place is saved."
}

/**
 * Asks if the person still watches, in place of the Up Next card. [nextLine] names what plays on
 * "Keep watching". Focus starts on "Keep watching".
 */
@Composable
internal fun StillWatchingPrompt(
  title: String,
  nextLine: String?,
  episodes: Int,
  focusRequester: FocusRequester,
  onKeep: () -> Unit,
  onStop: () -> Unit,
  nowMs: Long = System.currentTimeMillis(),
  modifier: Modifier = Modifier,
) {
  Box(modifier.fillMaxSize().background(Color(0xC705080E))) {
    Text(
      com.mehedee.myra.tv.player.PlayerTime.clock(nowMs), Modifier.align(Alignment.TopEnd).padding(top = 31.dp, end = 51.dp),
      color = Tokens.text, fontSize = 15.sp,
    )
    Column(
      Modifier.align(Alignment.Center).width(460.dp)
        .background(Tokens.sheet, RoundedCornerShape(16.dp))
        .border(1.dp, Tokens.line, RoundedCornerShape(16.dp))
        .padding(18.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
          Modifier.size(112.dp, 63.dp).background(
            Brush.linearGradient(listOf(Color(0xFF235365), Color(0xFF101D2E))), RoundedCornerShape(6.5.dp),
          ),
        )
        Column {
          Text("Still watching?", color = Tokens.text, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
          Text(
            listOfNotNull(title, nextLine?.let { "$it is next" }).joinToString("   ·   "),
            Modifier.padding(top = 4.dp), color = Tokens.text2, fontSize = 14.sp, maxLines = 2,
          )
        }
      }
      Text(stillWatchingBody(episodes), color = Tokens.text2, fontSize = 14.sp, lineHeight = 20.sp)
      Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        PillButton("Keep watching", onKeep, Modifier.focusRequester(focusRequester))
        PillButton("Stop here", onStop)
      }
    }
  }
}
