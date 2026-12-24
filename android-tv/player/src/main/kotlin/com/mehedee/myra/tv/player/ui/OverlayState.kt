package com.mehedee.myra.tv.player.ui

import android.view.KeyEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester

/** The quick buttons under the seek bar, in order. */
internal enum class QuickButton(val label: String) {
  AUDIO("Audio"), SUBTITLES("Subtitles"), SPEED("Speed"), SLEEP("Sleep timer"), MORE("Picture and skip"), INFO("Info")
}

/** What a quick button opens. Audio and Subtitles share one sheet that opens on one of its columns. */
internal enum class Sheet { AUDIO, SUBTITLES, SPEED, SLEEP, MORE, INFO, SYNC }

/** Where the remote's arrow keys act: on the seek bar, or on the quick buttons. */
internal enum class Zone { SEEK, BUTTONS }

/**
 * What the player overlay shows and where focus is. It holds no media state, so the rules for the
 * remote (Down, Up, Back) run in tests with no player.
 */
internal class OverlayState {
  var visible by mutableStateOf(true)
  var zone by mutableStateOf(Zone.SEEK)
  var sheet by mutableStateOf<Sheet?>(null)
  var lastButton by mutableStateOf(QuickButton.AUDIO)

  /** The list of versions inside the Info sheet is open. Back closes it before the sheet. */
  var versionsOpen by mutableStateOf(false)

  /** Where the intro starts, from the menu, until its end is marked too. It outlives the menu: the viewer seeks in between. */
  var introDraft by mutableStateOf<Long?>(null)
  /** Skip times go to every episode of the series. */
  var wholeSeries by mutableStateOf(false)

  /** Counts presses, so the auto-hide timer starts again. */
  var interaction by mutableIntStateOf(0)

  val root = FocusRequester()
  val buttons: Map<QuickButton, FocusRequester> = QuickButton.entries.associateWith { FocusRequester() }

  /** Left edge of each button in the overlay, in pixels, so that a sheet opens above its button. */
  val buttonLeft = mutableMapOf<QuickButton, Float>()

  fun show() {
    visible = true
    interaction++
  }

  /** Down from the film or the seek bar: the controls show and Audio has focus. */
  fun down(): Boolean {
    if (sheet != null) return false
    if (zone == Zone.SEEK) {
      zone = Zone.BUTTONS
      lastButton = QuickButton.AUDIO
      show()
    }
    // In the buttons Down goes nowhere.
    return true
  }

  /** Up from the buttons returns to the seek bar. */
  fun up(): Boolean {
    if (sheet != null) return false
    if (zone == Zone.BUTTONS) {
      zone = Zone.SEEK
      show()
    }
    return true
  }

  fun open(next: Sheet) {
    lastButton = when (next) {
      Sheet.AUDIO -> QuickButton.AUDIO
      Sheet.SUBTITLES, Sheet.SYNC -> QuickButton.SUBTITLES
      Sheet.SPEED -> QuickButton.SPEED
      Sheet.SLEEP -> QuickButton.SLEEP
      Sheet.MORE -> QuickButton.MORE
      Sheet.INFO -> QuickButton.INFO
    }
    zone = Zone.BUTTONS
    sheet = next
    show()
  }

  fun closeSheet() {
    versionsOpen = false
    sheet = null
    zone = Zone.BUTTONS
    show()
  }

  /**
   * One Back press: closes the version list, or a sheet and returns to its button; else hides the controls. False when
   * nothing here was open, so the caller can leave the player.
   */
  fun back(): Boolean = when {
    versionsOpen -> { versionsOpen = false; true }
    sheet != null -> { closeSheet(); true }
    visible -> { visible = false; zone = Zone.SEEK; true }
    else -> false
  }

  /**
   * The arrow keys for the overlay. True when the key was used. Left, Right and OK in the buttons
   * and in a sheet belong to the focus system, so this returns false for them.
   */
  fun onKey(keyCode: Int, press: Boolean): Boolean = when (keyCode) {
    KeyEvent.KEYCODE_DPAD_DOWN -> if (press) down() else sheet == null
    KeyEvent.KEYCODE_DPAD_UP -> if (press) up() else sheet == null
    else -> false
  }

  /** The element that must hold focus now, or null when a sheet places its own focus. */
  fun focusTarget(): FocusRequester? = when {
    sheet != null -> null
    visible && zone == Zone.BUTTONS -> buttons.getValue(lastButton)
    else -> root
  }
}
