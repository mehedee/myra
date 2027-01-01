package com.mehedee.myra.tv.library

import com.mehedee.myra.tv.core.EntertainmentPersonalData
import com.mehedee.myra.tv.core.PlayerPersonalState
import com.mehedee.myra.tv.core.SkipMarkers
import com.mehedee.myra.tv.core.Title
import com.mehedee.myra.tv.data.SavedTrackChoice
import kotlinx.coroutines.flow.Flow

/** The part of the library that playback needs, so that tests can stand in for it. */
interface PlaybackData {
  val personal: Flow<EntertainmentPersonalData>
  suspend fun title(titleId: String): Title?
  /** Saves the result of a playback that began at [session]. False when nothing was saved. */
  suspend fun recordPlayback(
    titleId: String, fileUrl: String, session: Long, ended: Boolean, next: (Pair<Double, Double>?) -> Pair<Double, Double>?,
  ): Boolean
  suspend fun continueClearedAt(titleId: String): Long = 0
  suspend fun skipMarkers(): Map<String, SkipMarkers>
  suspend fun updatePlayerState(edit: (PlayerPersonalState) -> PlayerPersonalState) {}
  /** The audio and subtitle picks remembered for a title; for a series they hold for all its episodes. */
  suspend fun trackChoices(titleId: String): List<SavedTrackChoice> = emptyList()
  suspend fun saveTrackChoice(titleId: String, choice: SavedTrackChoice) {}
}
