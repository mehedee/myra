@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.mehedee.myra.tv.ui.components

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import com.mehedee.myra.tv.ui.shell.FocusMemory
import com.mehedee.myra.tv.ui.shell.KeepsRowFocus
import com.mehedee.myra.tv.ui.shell.Pivot
import com.mehedee.myra.tv.ui.shell.rememberFocusMemory
import com.mehedee.myra.tv.ui.shell.remembersFocus
import com.mehedee.myra.tv.ui.theme.Layout
import com.mehedee.myra.tv.ui.theme.MyraType
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map

/**
 * A titled row that scrolls sideways and remembers its place: coming back with Up or Down lands on the item that had
 * the focus. Focus keys of the page are [prefix] and the item's [id].
 */
@Composable
fun <T> CardRow(
  title: String, items: List<T>, id: (T) -> String, memory: FocusMemory, prefix: String, fallback: String,
  modifier: Modifier = Modifier, start: Dp = Layout.safeX, item: @Composable (T, Modifier) -> Unit,
) {
  val keys = remember(items) { items.map { prefix + id(it) } }
  val row = rememberSaveable(saver = LazyListState.Saver) { LazyListState() }
  val own = rememberFocusMemory(keys.firstOrNull().orEmpty())
  KeepsRowFocus(memory, prefix, keys, row, fallback, own)
  if (items.isEmpty()) return
  Column(modifier) {
    Text(title, Modifier.padding(start = start), style = MyraType.title)
    Pivot(start) {
      LazyRow(
        Modifier.focusProperties {
          enter = { if (it == FocusDirection.Down || it == FocusDirection.Up) own.entry else FocusRequester.Default }
          exit = { if (it == FocusDirection.Left || it == FocusDirection.Right) FocusRequester.Cancel else FocusRequester.Default }
        }.focusGroup().testTag("row:$prefix"),
        state = row, contentPadding = PaddingValues(horizontal = start, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(16.dp),
      ) {
        items(items, key = { id(it) }) {
          val key = prefix + id(it)
          item(it, Modifier.remembersFocus(memory, key).remembersFocus(own, key).testTag(key))
        }
      }
    }
  }
}
