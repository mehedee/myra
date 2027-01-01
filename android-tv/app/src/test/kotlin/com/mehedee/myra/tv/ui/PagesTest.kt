package com.mehedee.myra.tv.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import com.mehedee.myra.tv.data.receive.PairedMac
import com.mehedee.myra.tv.data.receive.Transfer
import com.mehedee.myra.tv.ui.shell.PlaybackHost
import com.mehedee.myra.tv.ui.shell.TitleLink
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val DUNE = "movie|dune|2021"
private const val EMBER = "series|ember tide|"

/** Every page of the TV, driven by the remote on a library that is on disk. */
class PagesTest : TvTest() {
  private fun url(title: String, season: Int? = null, episode: Int? = null) = runBlocking {
    disk.library.title(title)!!.versions.first { it.season == season && it.episode == episode }.id
  }

  private fun half(title: String, season: Int? = null, episode: Int? = null) = runBlocking {
    disk.library.recordPlayback(title, url(title, season, episode), 5_000, false) { 1_200.0 to 3_000.0 }
  }

  private fun waitFor(tag: String) = rule.waitUntil(5_000) { settle(); rule.onAllNodes(androidx.compose.ui.test.hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty() }

  private fun back() {
    rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
    settle()
  }

  // First start

  @Test fun theFirstStartShowsTheCodeTheProgressAndThenTheLibrary() {
    launch(installed = false)
    rule.onNodeWithText("Send your library from the Mac").assertIsDisplayed()
    rule.onNodeWithTag("code", useUnmergedTree = true).assertTextEquals("482 716")
    rule.onNodeWithText("Waiting for your Mac").assertIsDisplayed()
    shot("start_waiting")
    receiver.value = receiver.value.copy(code = null, macs = listOf(PairedMac("m", "Studio")), transfer = Transfer.Receiving("Studio", .41f))
    settle()
    rule.onNodeWithText("Receiving from Studio, 41%").assertIsDisplayed()
    receiver.value = receiver.value.copy(transfer = Transfer.Received("Studio", 27))
    install()
    settle()
    rule.onNodeWithText("Your library is ready").assertIsDisplayed()
    rule.onNodeWithText("127 titles in 2 channels").assertIsDisplayed()
    shot("start_ready")
    press(Key.DirectionCenter)
    waitFor("hero:play")
    assertFocused("hero:play")
  }

  @Test fun withoutANetworkTheFirstStartSaysSo() {
    receiver.value = receiver.value.copy(address = null)
    launch(installed = false)
    rule.onNodeWithTag("start:status").assertTextContains("not on your home network", substring = true)
    rule.onNodeWithTag("code", useUnmergedTree = true).assertDoesNotExist()
  }

  // Home

  @Test fun homeResumesWhatWasLeftAndItsRowsKeepTheirPlace() {
    install()
    half(DUNE)
    half(EMBER, 1, 2)
    runBlocking { disk.library.toggleWatchlist("movie|orbit|2019") }
    launch(installed = false)
    assertFocused("hero:play")
    rule.onNodeWithText("Resume").assertIsDisplayed()
    shot("home")
    press(Key.DirectionCenter)
    assertEquals(1, played.size)
    assertTrue(played[0].second!!.startsWith("http://127.0.0.1:9/"))
    // The other title in progress, the channels, the watchlist, the newest.
    press(Key.DirectionDown)
    rule.onNodeWithText("Continue Watching").assertExists()
    press(Key.DirectionDown)
    assertFocused("channel:1")
    press(Key.DirectionRight)
    assertFocused("channel:2")
    shot("home_rows")
    press(Key.DirectionDown)
    assertFocused("watchlist:movie|orbit|2019")
    press(Key.DirectionDown)
    assertFocused("new:$DUNE")
    press(Key.DirectionUp, 2)
    assertFocused("channel:2")
    // Back goes to the top first, then asks.
    back()
    assertFocused("hero:play")
    back()
    rule.onNodeWithText("Exit Myra?").assertIsDisplayed()
    choose("Exit")
    assertEquals(1, exits)
  }

  @Test fun theTabsAreAboveTheHeroAndOpenTheirPages() {
    launch()
    press(Key.DirectionUp)
    assertFocused("tab:home")
    press(Key.DirectionRight)
    press(Key.DirectionCenter)
    waitFor("channel:1")
    assertFocused("channel:1")
    press(Key.DirectionUp)
    assertFocused("tab:channels")
    press(Key.DirectionRight, 2)
    press(Key.DirectionCenter)
    waitFor("set:library")
    assertFocused("set:library")
    back()
    assertFocused("hero:play")
    press(Key.DirectionUp)
    press(Key.DirectionDown)
    assertFocused("hero:play")
  }

  @Test fun aServerThatDoesNotAnswerIsNamedOnHome() {
    install()
    runBlocking { disk.library.checkServers() }
    launch(installed = false)
    rule.onNodeWithTag("offline").assertTextContains("Your servers are not answering", substring = true)
    shot("home_offline")
  }

  @Test fun theCardMenuMarksATitleAndClearsItFromContinueWatching() {
    install()
    half(DUNE)
    half(EMBER, 1, 2)
    launch(installed = false)
    press(Key.DirectionDown)
    longPressOk()
    choose("Remove from Continue Watching")
    assertEquals(1, runBlocking { disk.library.continueWatching(10).size })
    press(Key.DirectionDown)
    press(Key.DirectionDown)
    assertFocused("new:$DUNE")
    longPressOk()
    shot("menu_card")
    choose("Mark watched")
    assertTrue(DUNE in runBlocking { disk.library.personalData.first() }.watched)
    assertFocused("new:$DUNE")
  }

  // Channels

  @Test fun aChannelFollowsTheFocusAndItsPostersKeepTheirPlace() {
    launch()
    press(Key.DirectionUp)
    press(Key.DirectionRight)
    press(Key.DirectionCenter)
    waitFor("grid:$DUNE")
    shot("channels")
    press(Key.DirectionRight)
    assertFocused("btn:order")
    press(Key.DirectionDown)
    assertFocused("grid:$DUNE")
    press(Key.DirectionDown)
    press(Key.DirectionRight)
    assertFocused("grid:movie|film 119|2020")
    press(Key.DirectionCenter)
    waitFor("btn:play")
    back()
    settle()
    assertFocused("grid:movie|film 119|2020")
    back()
    assertFocused("channel:1")
    press(Key.DirectionDown)
    waitFor("grid:$EMBER")
    rule.onNodeWithTag("grid:$DUNE").assertDoesNotExist()
    press(Key.DirectionRight)
    press(Key.DirectionDown)
    press(Key.DirectionLeft)
    assertFocused("channel:2")
  }

  @Test fun theOrderChangesAndEveryTitleOfALongChannelIsReached() {
    launch()
    press(Key.DirectionUp)
    press(Key.DirectionRight)
    press(Key.DirectionCenter)
    waitFor("grid:$DUNE")
    press(Key.DirectionRight)
    press(Key.DirectionCenter)
    rule.onNodeWithText("A to Z").assertIsDisplayed()
    assertFocused("btn:order")
    press(Key.DirectionDown)
    assertFocused("grid:$DUNE")
    press(Key.DirectionDown, 25)
    rule.onNodeWithTag("grid:movie|film 124|2020").assertExists()
  }

  @Test fun checkForNewRunsOnTheChannelAndSaysHowItEnded() {
    launch()
    press(Key.DirectionUp)
    press(Key.DirectionRight)
    press(Key.DirectionCenter)
    waitFor("btn:check")
    press(Key.DirectionRight, 2)
    assertFocused("btn:check")
    press(Key.DirectionCenter)
    // Nothing listens there.
    rule.waitUntil(20_000) { settle(); rule.onAllNodes(hasText("could not be read", substring = true)).fetchSemanticsNodes().isNotEmpty() || disk.library.checkProgress.value == null }
    assertFocused("btn:check")
  }

  // Search

  @Test fun lettersFindTitlesAndTheResultsAreReached() {
    launch()
    press(Key.DirectionUp)
    press(Key.DirectionRight, 2)
    press(Key.DirectionCenter)
    waitFor("key:A")
    assertFocused("key:A")
    // D, then U below it on the keyboard's fourth row.
    press(Key.DirectionRight, 3)
    press(Key.DirectionCenter)
    press(Key.DirectionDown, 3)
    press(Key.DirectionLeft)
    press(Key.DirectionCenter)
    rule.onNodeWithTag("query").assertTextEquals("du")
    rule.waitUntil(5_000) { settle(); rule.onAllNodes(hasText("1 found")).fetchSemanticsNodes().isNotEmpty() }
    shot("search")
    press(Key.DirectionRight, 4)
    assertFocused("result:$DUNE")
    press(Key.DirectionLeft)
    assertFocused("key:A")
    press(Key.DirectionUp)
    assertFocused("tab:search")
  }

  // Film and series

  @Test fun aFilmPlaysSavesAndListsItsVersions() {
    launch()
    press(Key.DirectionRight)
    press(Key.DirectionCenter)
    waitFor("btn:play")
    assertFocused("btn:play")
    shot("film")
    press(Key.DirectionCenter)
    assertEquals(DUNE to url(DUNE).let { runBlocking { disk.library.title(DUNE)!!.versions.first { "2160p" in it.id }.id } }, played.last())
    press(Key.DirectionRight)
    press(Key.DirectionCenter)
    assertTrue(DUNE in runBlocking { disk.library.personalData.first() }.watchlist)
    rule.onNodeWithText("On Watchlist").assertIsDisplayed()
    assertFocused("btn:watchlist")
    press(Key.DirectionRight)
    press(Key.DirectionCenter)
    choose("Versions")
    shot("film_versions")
    press(Key.DirectionDown)
    press(Key.DirectionCenter)
    assertTrue("1080p" in played.last().second!!)
    press(Key.DirectionDown)
    rule.onNodeWithText("More from Movies").assertExists()
    assertFocused("more:movie|film 124|2020")
  }

  @Test fun aSeriesOpensOnTheNextEpisodeAndMarksOne() {
    install()
    half(EMBER, 1, 2)
    launch(installed = false)
    press(Key.DirectionRight)
    press(Key.DirectionCenter)
    waitFor("season:1")
    shot("series")
    press(Key.DirectionCenter)
    assertEquals(EMBER to url(EMBER, 1, 2), played.last())
    rule.onNodeWithText("E3 is missing from your library").assertExists()
    longPressOk()
    choose("Mark watched")
    settle()
    rule.onNodeWithText("1 of 4 watched · 1 missing").assertExists()
    press(Key.DirectionDown)
    press(Key.DirectionCenter)
    assertEquals(EMBER to url(EMBER, 1, 4), played.last())
    press(Key.DirectionUp, 3)
    assertFocused("season:1")
    press(Key.DirectionRight)
    assertFocused("season:2")
    press(Key.DirectionDown)
    press(Key.DirectionCenter)
    assertEquals(EMBER to url(EMBER, 2, 1), played.last())
  }

  // Settings

  @Test fun settingsStartInEnglishAndKeepWhatIsChosen() {
    receiver.value = receiver.value.copy(macs = listOf(PairedMac("m", "Studio")))
    launch()
    press(Key.DirectionUp)
    press(Key.DirectionRight, 3)
    press(Key.DirectionCenter)
    waitFor("set:audio")
    shot("settings")
    press(Key.DirectionDown, 2)
    assertFocused("set:audio")
    rule.onNodeWithTag("set:audio").assertTextContains("English")
    rule.onNodeWithTag("set:subtitles").assertTextContains("English")
    press(Key.DirectionCenter)
    press(Key.DirectionUp, 8)
    choose("Original language")
    rule.onNodeWithTag("set:audio").assertTextContains("Original language")
    assertEquals(null, runBlocking { library.playerPreferences() }.languages.audio)
    press(Key.DirectionDown, 3)
    press(Key.DirectionCenter)
    choose("Off")
    assertFalse(runBlocking { library.playerPreferences() }.autoplayNext)
    press(Key.DirectionUp, 4)
    press(Key.DirectionCenter)
    rule.onNodeWithTag("code", useUnmergedTree = true).assertTextEquals("482 716")
    shot("settings_pairing")
    press(Key.DirectionUp, 3)
    choose("Forget Studio")
    assertEquals(listOf("forget:m"), asked)
    assertEquals(null, receiver.value.code)
  }

  // Background work and the player

  @Test fun aNewLibraryIsAnnouncedWithoutMovingTheFocus() {
    launch()
    receiver.value = receiver.value.copy(transfer = Transfer.Receiving("Studio", .5f))
    settle()
    rule.onNodeWithTag("notice").assertTextEquals("Receiving from Studio, 50%")
    install()
    receiver.value = receiver.value.copy(transfer = Transfer.Received("Studio", 27))
    settle()
    assertFocused("hero:play")
    rule.mainClock.advanceTimeBy(6_000)
    settle()
    rule.onNodeWithTag("notice").assertDoesNotExist()
  }

  @Test fun thePlayerComesAndGoesAndTheFocusReturns() {
    val host = object : PlaybackHost {
      override var active by mutableStateOf(false)
      override var titleRequest by mutableStateOf<TitleLink?>(null)
      override fun titleShown() { titleRequest = null }
      @Composable override fun Screen() { androidx.tv.material3.Text("The film") }
    }
    launch(playback = host)
    press(Key.DirectionRight)
    host.active = true
    settle()
    rule.onNodeWithText("The film").assertIsDisplayed()
    host.active = false
    settle()
    assertFocused("hero:open")
    host.titleRequest = TitleLink(DUNE, com.mehedee.myra.tv.ui.model.TitleKind.Movie)
    waitFor("btn:play")
  }
}
