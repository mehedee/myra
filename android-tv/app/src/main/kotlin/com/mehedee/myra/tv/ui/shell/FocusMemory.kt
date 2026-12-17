package com.mehedee.myra.tv.ui.shell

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

  /** Focuses the remembered element. Waits a few frames for lazy content to be placed. */
  suspend fun restore() {
    repeat(10) {
      withFrameNanos { }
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
  val target by remember(memory, key) { derivedStateOf { memory.key == key } }
  if (target) {
    DisposableEffect(memory) {
      memory.attach()
      onDispose { memory.detach() }
    }
  }
  (if (target) Modifier.focusRequester(memory.requester) else Modifier)
    .onFocusChanged { if (it.isFocused) memory.key = key }
}

/** Gives the page focus when it appears, and lets the shell return focus to it. */
@Composable
fun PageFocus(memory: FocusMemory) {
  val shell = LocalShell.current
  LaunchedEffect(memory) {
    shell.page = memory
    memory.restore()
  }
}
