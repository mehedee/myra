package com.mehedee.myra.tv.ui.start

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import com.mehedee.myra.tv.data.receive.Transfer
import com.mehedee.myra.tv.library.Receiving
import com.mehedee.myra.tv.library.TvLibrary
import com.mehedee.myra.tv.ui.components.MyraIcons
import com.mehedee.myra.tv.ui.components.PillButton
import com.mehedee.myra.tv.ui.components.ProgressBar
import com.mehedee.myra.tv.ui.shell.transferText
import com.mehedee.myra.tv.ui.theme.MyraColors
import com.mehedee.myra.tv.ui.theme.MyraShapes
import com.mehedee.myra.tv.ui.theme.MyraType
import java.util.Locale

/** What the TV shows until the Mac has sent a library. It offers to pair all the time. */
@Composable
internal fun FirstStart(library: TvLibrary, onDone: () -> Unit) {
  val receiver by library.receiving.state.collectAsStateWithLifecycle()
  val info = library.data.store.state.collectAsStateWithLifecycle().value.info
  val channels by library.channels().collectAsStateWithLifecycle(emptyList())
  val transfer = receiver.transfer
  val paired = receiver.macs.isNotEmpty()
  var help by rememberSaveable { mutableStateOf(false) }
  val button = remember { FocusRequester() }
  // A paired Mac may have forgotten this TV; Help shows a code again.
  LaunchedEffect(receiver.address, paired, help) { if ((!paired || help) && receiver.address != null) library.receiving.startPairing() }
  DisposableEffect(Unit) { onDispose { library.receiving.stopPairing() } }
  LaunchedEffect(Unit) {
    withFrameNanos { }
    runCatching { button.requestFocus() }
  }
  Box(Modifier.fillMaxSize().background(MyraColors.bg)) {
    Column(Modifier.padding(start = 64.dp, top = 84.dp).width(470.dp)) {
      Image(MyraIcons.mark, "Myra", Modifier.size(46.dp, 39.dp))
      Spacer(Modifier.height(18.dp))
      Text(if (info == null) "Send your library from the Mac" else "Your library is ready", style = MyraType.display)
      Spacer(Modifier.height(14.dp))
      if (info == null) {
        val steps = listOf(
          "Open Myra on your Mac.", "Go to Settings, then Library.",
          if (receiver.code == null) "Choose this TV and press Send." else "Choose this TV and type the code.",
        )
        steps.forEachIndexed { index, step ->
          Text("${index + 1}.  $step", Modifier.padding(vertical = 3.dp), style = MyraType.title, fontWeight = FontWeight.Normal, color = MyraColors.text2)
        }
        Spacer(Modifier.height(22.dp))
        ProgressBar((transfer as? Transfer.Receiving)?.done ?: if (transfer is Transfer.Installing) 1f else 0f, Modifier.width(330.dp))
      }
      Text(
        when {
          info != null -> "${number(info.titles)} titles in ${channels.size} channels"
          transfer != Transfer.Idle -> transferText(transfer).orEmpty()
          receiver.address == null -> "This TV is not on your home network. Connect it to the same Wi-Fi or router as the Mac."
          help -> "Keep this page open. If the Mac does not find the TV, connect both to the same router. This TV is at ${receiver.address}."
          else -> "Waiting for your Mac"
        },
        Modifier.padding(top = 12.dp, bottom = 20.dp).testTag("start:status"), style = MyraType.body, color = MyraColors.text2,
      )
      PillButton(
        if (info == null) "Help" else "Start watching",
        { if (info == null) help = !help else { library.receiving.seen(); onDone() } },
        Modifier.focusRequester(button).testTag("start:button"), prominent = info != null,
      )
    }
    receiver.code?.takeIf { info == null }?.let { PairingCode(it, Modifier.align(Alignment.CenterEnd).padding(end = 64.dp).width(300.dp)) }
  }
}

internal fun number(value: Int): String = String.format(Locale.ENGLISH, "%,d", value)

/** The six digits in two groups, large enough to read from the sofa. */
@Composable
internal fun PairingCode(code: String, modifier: Modifier = Modifier) {
  Column(
    modifier.clip(MyraShapes.panel).background(MyraColors.menu).padding(28.dp).semantics(mergeDescendants = true) {},
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Text("Code for this TV", style = MyraType.body, color = MyraColors.text2)
    Text("${code.take(3)} ${code.drop(3)}", Modifier.padding(top = 8.dp).testTag("code"), style = MyraType.display.copy(fontSize = 44.sp, lineHeight = 52.sp, fontFeatureSettings = "tnum"))
  }
}
