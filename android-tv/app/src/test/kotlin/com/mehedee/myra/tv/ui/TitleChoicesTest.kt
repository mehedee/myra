@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.mehedee.myra.tv.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import com.mehedee.myra.tv.player.subtitles.SubtitleStyle
import com.mehedee.myra.tv.player.tracks.PreferredLanguages
import com.mehedee.myra.tv.ui.model.*
import com.mehedee.myra.tv.ui.sample.SampleLibrary
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Follow, Watchlist, note and quality on the title pages, and the settings that go with them. */
class TitleChoicesTest : TvTest() {
  private val sample = SampleLibrary()
  private fun detail(id: String) = runBlocking { sample.title(id).first()!! }

  private fun openSeries() {
    launch(sample)
    press(Key.DirectionRight)
    press(Key.DirectionCenter)
    press(Key.DirectionUp, 5)
    press(Key.DirectionUp)
    assertFocused("btn:more")
  }

  @Test fun aSeriesIsFollowedAndSavedFromItsPage() {
    openSeries()
    // Three controls: Follow, Watchlist, More.
    press(Key.DirectionLeft, 2)
    assertFocused("btn:follow")
    shot("series_follow")
    press(Key.DirectionCenter)
    assertTrue(detail(SHOW).followed)
    rule.onNodeWithText("Following").assertExists()
    assertFocused("btn:follow")
    press(Key.DirectionRight)
    assertFocused("btn:watchlist")
    val before = detail(SHOW).card.watchlisted
    press(Key.DirectionCenter)
    assertEquals(!before, detail(SHOW).card.watchlisted)
    shot("series_following")
    press(Key.DirectionLeft)
    press(Key.DirectionCenter)
    assertFalse(detail(SHOW).followed)
  }

  @Test fun theQualityOfASeriesIsChosenUnderMore() {
    openSeries()
    press(Key.DirectionCenter)
    shot("series_more")
    choose("Always play in")
    shot("quality_menu")
    press(Key.DirectionDown, 2)
    press(Key.DirectionCenter)
    assertEquals("1080p", detail(SHOW).savedQuality)
    assertFocused("btn:more")
  }

  @Test fun aNoteIsWrittenSavedAndDeleted() {
    launch(sample)
    press(Key.DirectionDown, 6)
    press(Key.DirectionCenter)
    press(Key.DirectionDown)
    press(Key.DirectionRight, 2)
    assertFocused("btn:more")
    press(Key.DirectionCenter)
    shot("title_more")
    choose("Private note")
    assertFocused("note:text")
    press(Key.DirectionCenter)
    rule.onNodeWithTag("note:input").assertIsFocused()
    rule.onNodeWithTag("note:input").performTextInput(" Ask Rafiq first.")
    settle()
    rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
    settle()
    assertFocused("note:save")
    shot("note_panel")
    press(Key.DirectionCenter)
    assertFocused("btn:more")
    val id = runBlocking { sample.home().first().rows.first { it.id == "recent" }.items[0].id }
    assertTrue(detail(id).note!!.endsWith("Ask Rafiq first."))
    press(Key.DirectionCenter)
    choose("Private note")
    press(Key.DirectionDown)
    press(Key.DirectionRight)
    assertFocused("note:delete")
    press(Key.DirectionCenter)
    assertNull(detail(id).note)
    press(Key.DirectionCenter)
    rule.onNodeWithText("None").assertExists()
  }

  @Test fun theRatePanelHoldsThumbsAndStarsAndTheButtonShowsThem() {
    launch(sample)
    val id = runBlocking { sample.home().first().rows.first { it.id == "recent" }.items[0].id }
    runBlocking { sample.setRating(id, 0) }
    press(Key.DirectionDown, 6)
    press(Key.DirectionCenter)
    press(Key.DirectionDown)
    assertFocused("btn:rate")
    rule.onNodeWithText("Rate").assertExists()
    press(Key.DirectionCenter)
    assertFocused("thumb:up")
    press(Key.DirectionRight)
    press(Key.DirectionCenter)
    press(Key.DirectionDown)
    press(Key.DirectionLeft, 4)
    assertFocused("star:1")
    press(Key.DirectionRight, 3)
    press(Key.DirectionCenter)
    assertEquals(4, detail(id).userStars)
    shot("rate_panel")
    back()
    assertFocused("btn:rate")
    rule.onNodeWithText("Love · 4 of 5 stars").assertExists()
    // The chosen star clears the stars, and the thumb stays.
    press(Key.DirectionCenter)
    press(Key.DirectionDown)
    while (rule.onAllNodes(isFocused() and hasTestTag("star:4")).fetchSemanticsNodes().isEmpty()) press(Key.DirectionRight)
    press(Key.DirectionCenter)
    assertEquals(0, detail(id).userStars)
    back()
    rule.onNodeWithText("Love").assertExists()
  }

  @Test fun aSeriesIsRatedUnderMore() {
    openSeries()
    press(Key.DirectionCenter)
    choose("Your rating")
    // Left moves in the panel, and Back returns to the menu.
    press(Key.DirectionLeft)
    assertFocused("thumb:down")
    press(Key.DirectionCenter)
    rule.onNodeWithText("Thumbs down · 4 of 5 stars").assertExists()
    back()
    // The menu shows the new rating, not the one it was opened with.
    rule.onNodeWithText("Always play in").assertExists()
    rule.onNodeWithText("Thumbs down · 4 of 5 stars").assertExists()
    back()
    assertFocused("btn:more")
  }

  private fun back() {
    rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
    settle()
  }

  private class Configured(sample: SampleLibrary) : LibraryUiSource by sample, LibrarySettings {
    var choices = PlayerChoices()
    var schedule = RefreshSchedule.DAILY
    var genres = emptySet<String>()
    override suspend fun favouriteGenres() = genres
    override suspend fun saveFavouriteGenres(genres: Set<String>) { this.genres = genres }
    override fun sources() = flowOf(listOf(SourceStatus("a", "Sam English Movies", "http://nas/", "Healthy", true)))
    override suspend fun setSourceLibrary(id: String, library: String?) {}
    override suspend fun homeHiding() = HomeHiding()
    override suspend fun saveHomeHiding(hiding: HomeHiding) {}
    override fun refreshSource(id: String) {}
    override suspend fun refreshAll() {}
    override suspend fun refreshSchedule() = schedule
    override suspend fun saveRefreshSchedule(schedule: RefreshSchedule) { this.schedule = schedule }
    override suspend fun removeSource(id: String) {}
    override suspend fun hasToken() = true
    override suspend fun clearToken() {}
    override val tokenRefused = MutableStateFlow(false)
    override suspend fun export() = ""
    override suspend fun playerChoices() = choices
    override suspend fun savePlayerChoices(choices: PlayerChoices) { this.choices = choices }
    override val subtitleStyle = MutableStateFlow(SubtitleStyle.DEFAULT)
    override val languagePreferences = MutableStateFlow(PreferredLanguages())
    override suspend fun loadPlayerSettings() {}
    override suspend fun saveSubtitleStyle(style: SubtitleStyle) {}
    override suspend fun saveLanguagePreferences(languages: PreferredLanguages) {}
    override suspend fun weekendChoice() = WeekendChoice.AUTOMATIC
    override suspend fun saveWeekendChoice(choice: WeekendChoice) {}
    override suspend fun storageUsedBytes() = 0L
  }

  private fun openSetting(source: Configured, name: String) {
    launch(source)
    press(Key.DirectionLeft)
    press(Key.DirectionDown, 6)
    press(Key.DirectionCenter)
    press(Key.DirectionRight)
    rule.onNodeWithTag("settings:$name").performSemanticsAction(SemanticsActions.OnClick)
    settle()
  }

  @Test fun playerSettingsAreSaved() {
    val source = Configured(sample)
    openSetting(source, "Player")
    press(Key.DirectionDown, 2)
    shot("settings_player")
    press(Key.DirectionCenter)
    assertFalse(source.choices.autoplayNext)
    rule.onNodeWithTag("settings:Player").performSemanticsAction(SemanticsActions.OnClick)
    settle()
    press(Key.DirectionDown, 4)
    press(Key.DirectionCenter)
    press(Key.DirectionDown)
    press(Key.DirectionCenter)
    assertEquals(1.25f, source.choices.speed)
    assertFalse("the other choices stay", source.choices.autoplayNext)
  }

  @Test fun aRefusedTokenIsShown() {
    val source = Configured(sample)
    source.tokenRefused.value = true
    openSetting(source, "Metadata")
    rule.onNodeWithText("TMDB refused the token · Save a new one").assertExists()
    shot("settings_token_refused")
  }

  @Test fun theRefreshScheduleIsSaved() {
    val source = Configured(sample)
    openSetting(source, "Sources")
    press(Key.DirectionDown, 3)
    press(Key.DirectionCenter)
    shot("settings_refresh")
    press(Key.DirectionDown)
    press(Key.DirectionCenter)
    assertEquals(RefreshSchedule.WEEKLY, source.schedule)
  }

  @Test fun favouriteGenresArePickedInOnePanel() {
    val source = Configured(sample)
    launch(source)
    press(Key.DirectionLeft)
    press(Key.DirectionDown, 6)
    press(Key.DirectionCenter)
    press(Key.DirectionDown, 4)
    assertFocused("settings:Favourite genres")
    press(Key.DirectionCenter)
    press(Key.DirectionCenter)
    assertEquals(setOf("Thriller"), source.genres)
    // The panel stays open, with the focus where it was.
    shot("settings_favourite_genres")
    press(Key.DirectionDown)
    press(Key.DirectionCenter)
    assertEquals(setOf("Thriller", "Action"), source.genres)
    press(Key.DirectionCenter)
    assertEquals(setOf("Thriller"), source.genres)
    back()
    rule.onNodeWithText("Thriller").assertExists()
    assertFocused("settings:Favourite genres")
  }

  private companion object {
    const val SHOW = "series|ember tide|"
  }
}
