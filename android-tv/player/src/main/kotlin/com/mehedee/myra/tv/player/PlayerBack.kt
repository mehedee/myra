package com.mehedee.myra.tv.player

/** What one press of Back does in the player. One press closes one thing. */
internal enum class BackStep { EXIT, CANCEL_UP_NEXT, CLOSE_VERSIONS, CLOSE_INFO, CLOSE_OPTIONS, CANCEL_SCRUB, HIDE_SKIP, HIDE_CONTROLS }

internal object PlayerBack {
  /**
   * The order: an error leaves; Up Next stops (it is the same as "Watch credits"); the version list, the Info
   * panel and the options each close; a scrub is dropped; a skip button hides; then the controls hide; then Back leaves.
   */
  fun step(
    error: Boolean,
    upNext: Boolean,
    versionsOpen: Boolean,
    infoOpen: Boolean,
    optionsOpen: Boolean,
    scrubbing: Boolean,
    skipShown: Boolean,
    controlsShown: Boolean,
  ): BackStep = when {
    error -> BackStep.EXIT
    upNext -> BackStep.CANCEL_UP_NEXT
    versionsOpen -> BackStep.CLOSE_VERSIONS
    infoOpen -> BackStep.CLOSE_INFO
    optionsOpen -> BackStep.CLOSE_OPTIONS
    scrubbing -> BackStep.CANCEL_SCRUB
    skipShown -> BackStep.HIDE_SKIP
    controlsShown -> BackStep.HIDE_CONTROLS
    else -> BackStep.EXIT
  }
}
