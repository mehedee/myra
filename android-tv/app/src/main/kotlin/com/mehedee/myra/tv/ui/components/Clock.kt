package com.mehedee.myra.tv.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.tv.material3.Text
import com.mehedee.myra.tv.ui.theme.MyraType
import com.mehedee.myra.tv.ui.theme.MyraColors
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay

val LocalFixedTime = staticCompositionLocalOf<LocalTime?> { null }
private val hhmm = DateTimeFormatter.ofPattern("HH:mm")

@Composable
fun TvClock(modifier: Modifier = Modifier, remaining: Int? = null) {
  val fixed = LocalFixedTime.current
  var time by remember(fixed) { mutableStateOf(fixed ?: LocalTime.now()) }
  LaunchedEffect(fixed) {
    if (fixed == null) {
      while (true) {
        delay(60_000L - System.currentTimeMillis() % 60_000L)
        time = LocalTime.now()
      }
    }
  }
  if (remaining == null) {
    Text(time.format(hhmm), modifier, style = MyraType.clock)
  } else {
    Text("$remaining min left  ·  Ends at ${time.plusMinutes(remaining.toLong()).format(hhmm)}", modifier, style = MyraType.caption, color = MyraColors.text3)
  }
}
