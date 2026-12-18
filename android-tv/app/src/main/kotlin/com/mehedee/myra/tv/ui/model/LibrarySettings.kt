package com.mehedee.myra.tv.ui.model

import com.mehedee.myra.tv.player.subtitles.SubtitleSizeStep
import com.mehedee.myra.tv.player.subtitles.SubtitleStyle
import com.mehedee.myra.tv.player.tracks.PreferredLanguages
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

data class SourceStatus(
  val id: String, val name: String, val url: String, val health: String, val healthy: Boolean,
  /** The Home row its titles appear in. */
  val library: String = name,
)

/** What Home leaves out. Movies, Series and Search still list it. */
data class HomeHiding(val below720p: Boolean = true, val before2000: Boolean = false)

/** [subtitleSize] is the index of a [SubtitleSizeStep]: Extra small, Small, Medium, Large, Extra large. */
data class PlayerChoices(
  val vlc: Boolean = false,
  val autoSwitch: Boolean = true,
  val subtitleSize: Int = SubtitleSizeStep.MEDIUM.ordinal,
)

/** Which days count as the weekend for recommendations. */
enum class WeekendChoice(val label: String) {
  AUTOMATIC("Automatic (region)"), FRIDAY_SATURDAY("Friday–Saturday"), SATURDAY_SUNDAY("Saturday–Sunday")
}

/** Optional capability for sources that have real sources, a token and saved settings. */
interface LibrarySettings {
  fun sources(): Flow<List<SourceStatus>>
  /** Null goes back to the library the source's name says. */
  suspend fun setSourceLibrary(id: String, library: String?)
  suspend fun homeHiding(): HomeHiding
  suspend fun saveHomeHiding(hiding: HomeHiding)
  fun refreshSource(id: String)
  suspend fun refreshAll()
  suspend fun removeSource(id: String)
  suspend fun hasToken(): Boolean
  suspend fun clearToken()
  /** Writes an export to app storage and returns where. */
  suspend fun export(): String
  suspend fun playerChoices(): PlayerChoices
  suspend fun savePlayerChoices(choices: PlayerChoices)
  /**
   * How subtitles look. Starts as the default and takes the saved style once [loadPlayerSettings] ran
   * ([playerChoices] runs it too). With no saved style it follows Android's caption settings.
   */
  val subtitleStyle: StateFlow<SubtitleStyle>
  /** The audio and subtitle languages to play with; English both unless changed. Same loading as [subtitleStyle]. */
  val languagePreferences: StateFlow<PreferredLanguages>
  suspend fun loadPlayerSettings()
  suspend fun saveSubtitleStyle(style: SubtitleStyle)
  suspend fun saveLanguagePreferences(languages: PreferredLanguages)
  suspend fun weekendChoice(): WeekendChoice
  suspend fun saveWeekendChoice(choice: WeekendChoice)
  suspend fun storageUsedBytes(): Long
}
