package com.mehedee.myra.tv.ui.components

import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalContext
import androidx.tv.material3.Text
import com.mehedee.myra.tv.ui.theme.MyraType
import com.mehedee.myra.tv.ui.theme.Quiet
import com.mehedee.myra.tv.ui.model.timeAfter
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.delay

val LocalFixedTime = staticCompositionLocalOf<LocalTime?> { null }

/** "10:22 PM", or "22:22" where the TV is set to 24 hours. */
fun clockText(time: LocalTime, hours24: Boolean): String =
  time.format(DateTimeFormatter.ofPattern(if (hours24) "HH:mm" else "h:mm a", Locale.ENGLISH))

/** The time now, renewed at every full minute. */
@Composable
fun rememberTime(): LocalTime {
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
  return time
}

@Composable
fun hours24(): Boolean {
  val context = LocalContext.current
  return remember(context) { DateFormat.is24HourFormat(context) }
}

/** The clock in the corner. It may sit on a bright picture, so it has a shadow. */
@Composable
fun TvClock(modifier: Modifier = Modifier) = Text(
  clockText(rememberTime(), hours24()), modifier,
  style = MyraType.clock.copy(shadow = Shadow(Color.Black.copy(alpha = .85f), Offset(0f, 1f), 10f)),
)

/** "2h 04m, ends 10:22 PM", or "32m left, ends 8:50 PM". */
@Composable
fun EndsAt(minutes: Int, left: Boolean, modifier: Modifier = Modifier) {
  val fixed = LocalFixedTime.current
  val now = rememberTime()
  val ends = remember(now, minutes) {
    fixed?.plusMinutes(minutes.toLong()) ?: timeAfter(System.currentTimeMillis(), minutes, ZoneId.systemDefault())
  }
  Text("${duration(minutes)}${if (left) " left" else ""}, ends ${clockText(ends, hours24())}", modifier, style = MyraType.detail, color = Quiet.text2, maxLines = 1)
}

/** "2h 04m", "2h", "44m". */
fun duration(minutes: Int): String = when {
  minutes < 60 -> "${minutes}m"
  minutes % 60 == 0 -> "${minutes / 60}h"
  else -> "%dh %02dm".format(Locale.ENGLISH, minutes / 60, minutes % 60)
}
