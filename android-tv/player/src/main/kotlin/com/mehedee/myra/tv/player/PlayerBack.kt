package com.mehedee.myra.tv.player

/** What one press of Back does in the player. One press closes one thing. */
internal enum class BackStep { EXIT, CANCEL_UP_NEXT, CLOSE_VERSIONS, CLOSE_SHEET, CANCEL_SCRUB, HIDE_SKIP, HIDE_CONTROLS }

internal object PlayerBack {
  /**
   * The order: an error leaves; "Still watching?" answers "Stop here" and leaves; Up Next stops (it is the
   * same as "Watch credits"); the version list and then a menu close; a scrub is dropped; a skip button
   * hides; then the controls hide; then Back leaves.
   */
  fun step(
    error: Boolean,
    stillWatching: Boolean,
    upNext: Boolean,
    versionsOpen: Boolean,
    sheetOpen: Boolean,
    scrubbing: Boolean,
    skipShown: Boolean,
    controlsShown: Boolean,
  ): BackStep = when {
    error -> BackStep.EXIT
    stillWatching -> BackStep.EXIT
    upNext -> BackStep.CANCEL_UP_NEXT
    versionsOpen -> BackStep.CLOSE_VERSIONS
    sheetOpen -> BackStep.CLOSE_SHEET
    scrubbing -> BackStep.CANCEL_SCRUB
    skipShown -> BackStep.HIDE_SKIP
    controlsShown -> BackStep.HIDE_CONTROLS
    else -> BackStep.EXIT
  }
}
