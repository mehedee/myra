package com.mehedee.myra.tv.ui.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import com.mehedee.myra.tv.data.check.CheckProgress
import com.mehedee.myra.tv.data.receive.Transfer
import com.mehedee.myra.tv.library.Receiving
import com.mehedee.myra.tv.library.TvLibrary
import com.mehedee.myra.tv.ui.theme.MyraColors
import com.mehedee.myra.tv.ui.theme.MyraShapes
import com.mehedee.myra.tv.ui.theme.MyraType
import kotlinx.coroutines.delay

private const val SHOWN = 5_000L

/** One line at the bottom about what runs in the background: a transfer from the Mac, or a check for new titles. */
@Composable
internal fun Notice(library: TvLibrary, modifier: Modifier = Modifier) {
  val receiver by library.receiving.state.collectAsStateWithLifecycle()
  val check by library.data.checkProgress.collectAsStateWithLifecycle()
  val transfer = receiver.transfer
  val text = transferText(transfer) ?: check?.let(::checkText) ?: return
  val passing = if (transfer != Transfer.Idle) transfer is Transfer.Received || transfer is Transfer.Failed else check?.running == false
  LaunchedEffect(text, passing) {
    if (!passing) return@LaunchedEffect
    delay(SHOWN)
    if (transfer != Transfer.Idle) library.receiving.seen() else library.data.checkSeen()
  }
  Text(
    text,
    modifier.clip(MyraShapes.pill).background(MyraColors.menu).border(1.dp, MyraColors.line, MyraShapes.pill)
      .padding(horizontal = 18.dp, vertical = 9.dp).semantics { liveRegion = LiveRegionMode.Polite }.testTag("notice"),
    style = MyraType.action, maxLines = 1, overflow = TextOverflow.Ellipsis,
  )
}

internal fun transferText(transfer: Transfer): String? = when (transfer) {
  Transfer.Idle -> null
  is Transfer.Receiving -> "Receiving from ${transfer.from}, ${(transfer.done * 100).toInt()}%"
  is Transfer.Installing -> "Checking the library"
  is Transfer.Received -> "Library updated from ${transfer.from}"
  is Transfer.Failed -> transfer.message
}

private fun count(number: Int, one: String, more: String = one + "s") = "$number ${if (number == 1) one else more}"

internal fun checkText(check: CheckProgress): String = when {
  check.running -> if (check.folder.isEmpty()) "Looking for new files" else "Reading ${check.folder}"
  check.interrupted -> "Stopped for the film. What was read is saved."
  else -> listOfNotNull(
    if (check.added == 0) "No new files." else "${count(check.added, "new file")}.",
    "${count(check.read, "folder")} read.",
    "${count(check.failed, "folder")} could not be read.".takeIf { check.failed > 0 },
  ).joinToString(" ")
}
