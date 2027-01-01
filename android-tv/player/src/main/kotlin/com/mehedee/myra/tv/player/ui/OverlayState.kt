package com.mehedee.myra.tv.player.ui

import android.view.KeyEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester

/** The buttons under the seek bar, in VLC's order. [sheet] is what one opens; the others act at once. */
internal enum class QuickButton(val label: String, val sheet: Sheet? = null) {
  TRACKS("Audio and subtitles", Sheet.TRACKS), PREVIOUS("Previous"), BACK("Back 10 seconds"), PLAY("Play or pause"),
  FORWARD("Forward 10 seconds"), NEXT("Next"), PICTURE("Picture", Sheet.PICTURE), MORE("More", Sheet.MORE)
}

/** The menus. Those without a button of their own are in More. */
internal enum class Sheet { TRACKS, PICTURE, MORE, SPEED, JUMP, CHAPTERS, SLEEP, SYNC, SKIP, INFO }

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
  var lastButton by mutableStateOf(QuickButton.PLAY)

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

  /** Down from the film or the seek bar: the controls show and Play has focus, or More while an intro is being marked. */
  fun down(): Boolean {
    if (sheet != null) return false
    if (zone == Zone.SEEK) {
      zone = Zone.BUTTONS
      lastButton = if (introDraft == null) QuickButton.PLAY else QuickButton.MORE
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
    lastButton = QuickButton.entries.firstOrNull { it.sheet == next } ?: QuickButton.MORE.takeIf { next != Sheet.SYNC } ?: lastButton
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
