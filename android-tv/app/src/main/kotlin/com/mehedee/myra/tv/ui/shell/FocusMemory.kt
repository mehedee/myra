package com.mehedee.myra.tv.ui.shell

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged

/**
 * Remembers which element of a page had focus, across navigation. Each focusable element has a
 * key; [requester] is attached to the element whose key is the remembered one.
 */
@Stable
class FocusMemory(initialKey: String) {
  var key by mutableStateOf(initialKey)
  val requester = FocusRequester()

  private var attached = 0

  /** [requester] when its element is composed, so a focus move never targets nothing. */
  val entry: FocusRequester get() = if (attached > 0) requester else FocusRequester.Default

  internal fun attach() {
    attached++
  }

  internal fun detach() {
    attached--
  }

  /** Scrolls the element of a key into view. A page with lazy lists sets it, because they draw only what is in view. */
  internal var reveal: (suspend (key: String) -> Unit)? = null

  internal val isDrawn: Boolean get() = attached > 0

  /** Focuses the remembered element. Waits a few frames for lazy content to be placed, and scrolls to it if needed. */
  suspend fun restore() {
    repeat(10) { frame ->
      withFrameNanos { }
      if (frame > 0 && !isDrawn) {
        reveal?.invoke(key)
        withFrameNanos { }
      }
      if (runCatching { requester.requestFocus() }.isSuccess) return
    }
  }
}

private val saver = Saver<FocusMemory, String>(save = { it.key }, restore = { FocusMemory(it) })

@Composable
fun rememberFocusMemory(initialKey: String): FocusMemory =
  rememberSaveable(saver = saver) { FocusMemory(initialKey) }

/** Marks an element as focusable under [key]. */
fun Modifier.remembersFocus(memory: FocusMemory, key: String): Modifier = composed {
  val shell = LocalShell.current
  val target by remember(memory, key) { derivedStateOf { memory.key == key } }
  if (target) {
    DisposableEffect(memory) {
      memory.attach()
      onDispose { memory.detach() }
    }
  }
  (if (target) Modifier.focusRequester(memory.requester) else Modifier)
    // While a menu changes its rows, the focus can pass through the page behind it. That is not a choice.
    .onFocusChanged { if (it.isFocused && !(shell.menu != null && shell.page === memory)) memory.key = key }
}

/**
 * Keeps the focus in a row of cards when a rebuild takes one away: on the card in its place, or on [fallback] when
 * the row is empty. Focus keys of the row start with [prefix]. [known] is false while the row is still being read.
 */
@Composable
internal fun KeepsRowFocus(
  memory: FocusMemory, prefix: String, keys: List<String>, row: LazyListState, fallback: String,
  inRow: FocusMemory? = null, known: Boolean = true,
) {
  val shell = LocalShell.current
  val last = remember { arrayOf(emptyList<String>()) }
  LaunchedEffect(keys, known) {
    val before = last[0]
    last[0] = keys
    if (keys.isEmpty() && before.isEmpty() && !known) return@LaunchedEffect
    fun instead(key: String) = keys.getOrNull(before.indexOf(key).coerceIn(0, maxOf(0, keys.lastIndex)))
    if (inRow != null && inRow.key !in keys) instead(inRow.key)?.let { inRow.key = it }
    if (!memory.key.startsWith(prefix) || memory.key in keys) return@LaunchedEffect
    val next = instead(memory.key)
    memory.key = next ?: fallback
    if (next != null) row.scrollToItem(keys.indexOf(next))
    if (shell.menu == null && !shell.formOpen) memory.restore()
  }
}

/**
 * Gives the page focus when it appears, and lets the shell return focus to it. A page that comes late, while the
 * viewer is in the rail, leaves the focus there: a key press meant for the rail must not start a film.
 */
@Composable
fun PageFocus(memory: FocusMemory) {
  val shell = LocalShell.current
  LaunchedEffect(memory) {
    shell.page = memory
    val entered = shell.entering || !shell.railFocused
    shell.entering = false
    if (entered) memory.restore()
  }
}
