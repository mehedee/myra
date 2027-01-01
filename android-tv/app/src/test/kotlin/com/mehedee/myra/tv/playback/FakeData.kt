package com.mehedee.myra.tv.playback

import com.mehedee.myra.tv.core.DirectoryEntry
import com.mehedee.myra.tv.core.EntertainmentPersonalData
import com.mehedee.myra.tv.core.EntryKind
import com.mehedee.myra.tv.core.MediaFile
import com.mehedee.myra.tv.core.PlayerPersonalState
import com.mehedee.myra.tv.core.Title
import com.mehedee.myra.tv.core.Version
import com.mehedee.myra.tv.data.SavedTrackChoice
import com.mehedee.myra.tv.library.PlaybackData
import kotlinx.coroutines.flow.MutableStateFlow

private const val ROOT = "http://nas.invalid/media/"

internal fun version(path: String, season: Int? = null, episode: Int? = null, seconds: Double = 0.0, duration: Double = 0.0) =
  Version(
    MediaFile("s1", "Living room", ROOT, DirectoryEntry(path.substringAfterLast('/'), ROOT + path, EntryKind.FILE, 2_400_000_000, null), path),
    progressSeconds = seconds, duration = duration, season = season, episode = episode,
    lastPlayed = if (duration > 0) 1_000 else null,
  )

/** An in-memory stand-in for the library. */
internal class FakeData(titles: List<Title> = emptyList()) : PlaybackData {
  val library = MutableStateFlow(titles.associateBy { it.id })
  val data = MutableStateFlow(EntertainmentPersonalData())
  override val personal = data
  val saved = ArrayList<Triple<String, Double, Double>>()
  val ended = ArrayList<String>()
  var clearedAt = 0L
  /** Runs between the answer of [recordPlayback] and what the caller does with it. */
  var afterRecord: () -> Unit = {}
  /** Skip times and the other choices of the player. */
  var player = PlayerPersonalState()
  val trackChoices = HashMap<String, MutableMap<Boolean, SavedTrackChoice>>()

  override suspend fun title(titleId: String) = library.value[titleId]
  override suspend fun continueClearedAt(titleId: String) = clearedAt
  fun playbackPosition(fileUrl: String) = saved.lastOrNull { it.first == fileUrl }?.let { it.second to it.third }
  fun saveProgress(fileUrl: String, seconds: Double, duration: Double) { saved.add(Triple(fileUrl, seconds, duration)) }
  override suspend fun recordPlayback(
    titleId: String, fileUrl: String, session: Long, ended: Boolean, next: (Pair<Double, Double>?) -> Pair<Double, Double>?,
  ): Boolean {
    if (session in 1..clearedAt) return false
    val (seconds, duration) = next(playbackPosition(fileUrl)) ?: return false
    saveProgress(fileUrl, seconds, duration)
    if (ended) this.ended.add(fileUrl)
    afterRecord()
    return true
  }
  override suspend fun skipMarkers() = player.markers
  override suspend fun updatePlayerState(edit: (PlayerPersonalState) -> PlayerPersonalState) { player = edit(player) }
  override suspend fun trackChoices(titleId: String) = trackChoices[titleId]?.values?.toList().orEmpty()
  override suspend fun saveTrackChoice(titleId: String, choice: SavedTrackChoice) {
    trackChoices.getOrPut(titleId) { HashMap() }[choice.subtitle] = choice
  }
}
