@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.mehedee.myra.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import com.github.takahirom.roborazzi.captureRoboImage
import com.mehedee.myra.tv.ui.components.EntryTile
import com.mehedee.myra.tv.ui.components.FranchiseTile
import com.mehedee.myra.tv.ui.franchise.nextEntry
import com.mehedee.myra.tv.ui.franchise.playTarget
import com.mehedee.myra.tv.ui.home.withFranchises
import com.mehedee.myra.tv.ui.model.Art
import com.mehedee.myra.tv.ui.model.FranchiseStatus
import com.mehedee.myra.tv.ui.model.FranchiseCard
import com.mehedee.myra.tv.ui.model.FranchiseDetail
import com.mehedee.myra.tv.ui.model.FranchiseEntry
import com.mehedee.myra.tv.ui.model.FranchiseKind
import com.mehedee.myra.tv.ui.model.HomeChoice
import com.mehedee.myra.tv.ui.model.HomeChoices
import com.mehedee.myra.tv.ui.model.HomeCustomiser
import com.mehedee.myra.tv.ui.model.HomeFeed
import com.mehedee.myra.tv.ui.model.HomeRow
import com.mehedee.myra.tv.ui.model.LibraryUiSource
import com.mehedee.myra.tv.ui.model.RowStyle
import com.mehedee.myra.tv.ui.sample.SampleLibrary
import com.mehedee.myra.tv.ui.theme.MyraColors
import com.mehedee.myra.tv.ui.theme.MyraTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val LAST_ORBIT = "movie|the last orbit|2025"

/** Franchises on Home, in Movies, on their own page and on the title page, driven by the remote. */
class FranchiseTest : TvTest() {
  private fun franchiseSource() = SampleLibrary(withFranchises = true)

  private fun focusedTag(): String = rule.onNode(isFocused()).fetchSemanticsNode().config[SemanticsProperties.TestTag]

  private fun back() {
    rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
    settle()
  }

  /** Six rows down from the hero: Franchises follows New on your servers. */
  private fun toFranchiseRow() {
    launch(franchiseSource())
    press(Key.DirectionDown, 6)
    assertFocused("franchises:orbital")
  }

  private fun entry(position: Int, status: FranchiseStatus, titleId: String? = "movie|t$position|2000") = FranchiseEntry(
    position, null, 100 + position, titleId, "Film $position", 2000 + position, status, null, false, null,
  )

  // Frame A: the Home row

  @Test
  fun homeRowFollowsNewOnYourServers() {
    launch(franchiseSource())
    press(Key.DirectionDown, 5)
    assertEquals("recent:$LAST_ORBIT", focusedTag())
    press(Key.DirectionDown)
    assertFocused("franchises:orbital")
    shot("franchises_home_row")
  }

  @Test
  fun homeRowMovesAlongAndTheHeaderFollowsTheCard() {
    toFranchiseRow()
    rule.onNodeWithText("Universe · 8 on your servers").assertExists()
    press(Key.DirectionRight)
    assertFocused("franchises:harbour")
    rule.onNodeWithText("Universe · 7 on your servers").assertExists()
    press(Key.DirectionRight, 7)
    assertFocused("franchises:all")
    // The last card keeps the header of the last franchise.
    rule.onNode(hasText("Mad Road") and hasAnyAncestor(hasTestTag("franchise:header"))).assertExists()
    press(Key.DirectionLeft)
    assertFocused("franchises:madroad")
  }

  @Test
  fun homeRowCardOpensTheFranchisePageAndBackReturnsToTheCard() {
    toFranchiseRow()
    press(Key.DirectionCenter)
    assertFocused("btn:play")
    back()
    assertFocused("franchises:orbital")
  }

  @Test
  fun homeRowRemembersItsCardWhenYouLeaveAndComeBack() {
    toFranchiseRow()
    press(Key.DirectionRight, 2)
    press(Key.DirectionDown)
    press(Key.DirectionUp)
    assertFocused("franchises:night")
  }

  @Test
  fun playPauseOnAFranchiseCardPlaysTheNextUnwatchedFilm() {
    toFranchiseRow()
    press(Key.MediaPlayPause)
    assertEquals(listOf(LAST_ORBIT to null), played)
  }

  @Test
  fun longPressShowsTheFranchiseMenuAndHidingMovesFocusToANeighbour() {
    toFranchiseRow()
    longPressOk()
    rule.onNodeWithText("Mark all watched").assertExists()
    rule.onNodeWithText("Hide this franchise").assertExists()
    shot("franchises_card_menu")
    press(Key.DirectionDown)
    press(Key.DirectionCenter)
    rule.onNodeWithTag("franchises:orbital").assertDoesNotExist()
    assertFocused("franchises:harbour")
  }

  @Test
  fun markAllWatchedMarksTheTitlesOnTheServers() {
    toFranchiseRow()
    longPressOk()
    press(Key.DirectionCenter)
    // The franchise now reads as complete.
    rule.onNodeWithTag("franchises:orbital").assertExists()
    press(Key.DirectionCenter)
    rule.onNodeWithText("Watch again from #1").assertExists()
  }

  @Test
  fun seeAllOpensMoviesOnTheFranchisesTab() {
    toFranchiseRow()
    press(Key.DirectionRight, 8)
    assertFocused("franchises:all")
    press(Key.DirectionCenter)
    assertFocused("grid:orbital")
    rule.onNodeWithTag("tab:franchises").assertExists()
  }

  @Test
  fun homeKeepsNoFranchiseRowWithoutFranchises() {
    launch()
    press(Key.DirectionDown, 6)
    assertFalse(focusedTag().startsWith("franchises:"))
    rule.onNodeWithTag("franchises:orbital").assertDoesNotExist()
  }

  // The row follows Customise Home

  private class Customised(sample: LibraryUiSource, shown: Boolean) : LibraryUiSource by sample, HomeCustomiser {
    val choices = MutableStateFlow(
      HomeChoices(
        listOf(HomeChoice("tonight", "Tonight's pick", false, true)),
        listOf(
          HomeChoice("continueWatching", "Continue Watching", true, true),
          HomeChoice("browse", "Browse", true, true),
          HomeChoice("recommended", "Recommended for You", true, true),
          HomeChoice("recent", "New on your servers", true, true),
          HomeChoice("topRated", "Top rated", true, true),
          HomeChoice("franchises", "Franchises", true, shown),
        ),
      ),
    )
    override fun homeChoices() = choices
    override suspend fun setHomeShown(choice: HomeChoice, shown: Boolean) {}
    override suspend fun moveHomeChoice(choice: HomeChoice, offset: Int) {}
    override suspend fun setHomePinned(id: String, pinned: Boolean) {}
    override suspend fun resetHome() {}
  }

  @Test
  fun aHiddenFranchisesRowStaysOffHome() {
    launch(Customised(franchiseSource(), shown = false))
    press(Key.DirectionDown, 6)
    rule.onNodeWithTag("franchises:orbital").assertDoesNotExist()
  }

  @Test
  fun aMovedFranchisesRowFollowsTheCustomiseHomeOrder() {
    // Customise Home puts Franchises right after Continue Watching, so only the moods come between.
    launch(Customised(franchiseSource(), shown = true).also {
      it.choices.value = it.choices.value.copy(categories = it.choices.value.categories.let { rows ->
        listOf(rows.first()) + rows.first { row -> row.id == "franchises" } + rows.drop(1).filter { row -> row.id != "franchises" }
      })
    })
    press(Key.DirectionDown, 3)
    assertFocused("franchises:orbital")
    press(Key.DirectionDown)
    assertTrue(focusedTag(), focusedTag().startsWith("browse:"))
  }

  @Test
  fun placementIsPureAndFollowsTheChoices() {
    val rows = listOf("upnext", "recent", "topRated", "moods", "lib-english").map { HomeRow(it, it, RowStyle.Poster) }
    val feed = HomeFeed(null, rows)
    val cards = listOf(card("a"))
    fun ids(choices: HomeChoices?) = feed.withFranchises(cards, choices).rows.map { it.id }
    assertEquals(listOf("upnext", "recent", "franchises", "topRated", "moods", "lib-english"), ids(null))
    assertEquals(rows.map { it.id }, feed.withFranchises(emptyList(), null).rows.map { it.id })
    fun choices(vararg id: String, hide: Boolean = false) =
      HomeChoices(emptyList(), id.map { HomeChoice(it, it, true, !(hide && it == "franchises")) })
    assertEquals(
      listOf("franchises", "upnext", "recent", "topRated", "moods", "lib-english"),
      ids(choices("franchises", "continueWatching", "recent", "topRated", "lib-english")),
    )
    assertEquals(
      listOf("upnext", "recent", "topRated", "moods", "lib-english", "franchises"),
      ids(choices("continueWatching", "recent", "topRated", "lib-english", "franchises")),
    )
    assertEquals(rows.map { it.id }, ids(choices("continueWatching", "franchises", "recent", hide = true)))
  }

  private fun card(id: String, kind: FranchiseKind = FranchiseKind.UNIVERSE, onServer: Int = 5, watched: Int = 0) =
    FranchiseCard(id, id, kind, Art(startColor = 0xFF1E5F74, endColor = 0xFF0B1F2A), "English", onServer, watched, null, null)

  // Frame B: the Movies tab

  private fun toFranchisesTab() {
    launch(franchiseSource())
    press(Key.DirectionLeft)
    press(Key.DirectionDown)
    press(Key.DirectionCenter)
    assertFocused("facet:Genre")
  }

  @Test
  fun moviesGetsATabRowOnlyWhenFranchisesExist() {
    launch()
    press(Key.DirectionLeft)
    press(Key.DirectionDown)
    press(Key.DirectionCenter)
    rule.onNodeWithTag("tab:franchises").assertDoesNotExist()
  }

  @Test
  fun hidingEveryFranchiseKeepsTheTabAndTheWayToTheHiddenOnes() {
    val gone = card("gone")
    launch(object : LibraryUiSource by franchiseSource() {
      override fun franchises() = flowOf(emptyList<FranchiseCard>())
      override fun hiddenFranchises() = flowOf(listOf(gone))
    })
    press(Key.DirectionLeft)
    press(Key.DirectionDown)
    press(Key.DirectionCenter)
    assertFocused("facet:Genre")
    // Without the tabs there would be no Franchises page at all.
    rule.onNodeWithTag("tab:franchises").assertExists()
    press(Key.DirectionUp)
    press(Key.DirectionRight)
    press(Key.DirectionCenter)
    assertFocused("tab:franchises")
    rule.onNodeWithText("All franchises are hidden").assertExists()
    var steps = 0
    while (focusedTag() != "reset" && steps++ < 4) press(Key.DirectionDown)
    assertFocused("reset")
    press(Key.DirectionCenter)
    rule.onNodeWithText("OK shows a franchise again").assertExists()
    rule.onNodeWithText("gone").assertExists()
  }

  @Test
  fun moviesStaysPlainWhenNoFranchiseExistsHiddenOrNot() {
    launch(object : LibraryUiSource by franchiseSource() {
      override fun franchises() = flowOf(emptyList<FranchiseCard>())
      override fun hiddenFranchises() = flowOf(emptyList<FranchiseCard>())
    })
    press(Key.DirectionLeft)
    press(Key.DirectionDown)
    press(Key.DirectionCenter)
    rule.onNodeWithTag("tab:franchises").assertDoesNotExist()
  }

  @Test
  fun aTitleTurnedDownIsNotWhatPlayNextUnwatchedStarts() {
    val entries = listOf(
      entry(1, FranchiseStatus.WATCHED), entry(2, FranchiseStatus.UNWATCHED).copy(declined = true), entry(3, FranchiseStatus.UNWATCHED),
    )
    // The card's "next" skips it, so the page's button does too: they agree.
    assertEquals(3, nextEntry(entries)?.position)
    assertEquals(3, playTarget(entries)?.position)
    // Everything left was turned down: nothing is next, and the button starts the first one on the servers again.
    val all = listOf(entry(1, FranchiseStatus.WATCHED), entry(2, FranchiseStatus.UNWATCHED).copy(declined = true))
    assertNull(nextEntry(all))
    assertEquals(1, playTarget(all)?.position)
  }

  @Test
  fun franchisesTabOpensOnOkAndKeepsFocusOnItsChip() {
    toFranchisesTab()
    press(Key.DirectionUp)
    assertFocused("tab:films")
    press(Key.DirectionRight)
    assertFocused("tab:franchises")
    press(Key.DirectionCenter)
    assertFocused("tab:franchises")
    rule.onNodeWithText("Universes · 4").assertExists()
    rule.onNodeWithText("Film series · 4").assertExists()
    press(Key.DirectionDown, 2)
    assertFocused("grid:orbital")
    press(Key.DirectionRight)
    assertFocused("grid:harbour")
    shot("franchises_page")
  }

  @Test
  fun regionChipsFilterTheGridAndLeftOnTheFirstCardOpensTheRail() {
    toFranchisesTab()
    press(Key.DirectionUp)
    press(Key.DirectionRight)
    press(Key.DirectionCenter)
    press(Key.DirectionDown)
    assertTrue(focusedTag(), focusedTag().startsWith("region:"))
    var steps = 0
    while (focusedTag() != "region:Hindi" && steps++ < 8) press(if (focusedTag() < "region:Hindi") Key.DirectionRight else Key.DirectionLeft)
    assertFocused("region:Hindi")
    press(Key.DirectionCenter)
    rule.onNodeWithText("Universes · 2").assertExists()
    rule.onNodeWithText("Film series", substring = true).assertDoesNotExist()
    press(Key.DirectionDown)
    // The chip stands above the second card.
    if (focusedTag() != "grid:harbour") press(Key.DirectionLeft)
    assertFocused("grid:harbour")
    press(Key.DirectionLeft)
    assertFocused("rail:movies")
  }

  @Test
  fun backFromTheFranchisesTabReturnsToAllFilms() {
    launch(franchiseSource())
    press(Key.DirectionDown, 6)
    press(Key.DirectionRight, 8)
    press(Key.DirectionCenter)
    assertFocused("grid:orbital")
    back()
    assertFocused("tab:films")
    rule.onNodeWithTag("franchise:grid").assertDoesNotExist()
  }

  @Test
  fun aFranchiseCardOpensTheDetailPageAndBackReturnsToTheCard() {
    launch(franchiseSource())
    press(Key.DirectionDown, 6)
    press(Key.DirectionRight, 8)
    press(Key.DirectionCenter)
    press(Key.DirectionRight)
    press(Key.DirectionCenter)
    assertFocused("btn:play")
    back()
    assertFocused("grid:harbour")
  }

  @Test
  fun sortAndFilterPanelsWork() {
    launch(franchiseSource())
    press(Key.DirectionDown, 6)
    press(Key.DirectionRight, 8)
    press(Key.DirectionCenter)
    press(Key.DirectionUp, 3)
    assertFocused("sort")
    press(Key.DirectionCenter)
    rule.onNodeWithText("Most titles").assertExists()
    press(Key.DirectionDown)
    press(Key.DirectionCenter)
    rule.onNodeWithText("Sort: Most titles").assertExists()
    press(Key.DirectionRight)
    press(Key.DirectionCenter)
    rule.onNodeWithText("Unwatched only").assertExists()
    press(Key.DirectionCenter)
    // Ghost Train is complete only after its two films are watched; Orbital stays.
    rule.onNodeWithTag("grid:orbital").assertExists()
  }

  // Frame C: the franchise page

  private fun toOrbitalPage() {
    toFranchiseRow()
    press(Key.DirectionCenter)
    assertFocused("btn:play")
  }

  @Test
  fun theFranchisePageFocusesPlayNextUnwatchedAndStartsTheNextFilm() {
    toOrbitalPage()
    rule.onNodeWithText("Play next").assertExists()
    rule.onNodeWithText("3 of 8 watched, next is #5 The Last Orbit").assertExists()
    shot("franchise_detail")
    press(Key.DirectionCenter)
    assertEquals(listOf(LAST_ORBIT to null), played)
  }

  @Test
  fun playNextUnwatchedSkipsAFilmThatIsNotOnTheServers() {
    val entries = listOf(
      entry(1, FranchiseStatus.WATCHED), entry(2, FranchiseStatus.NOT_ON_SERVERS, null), entry(3, FranchiseStatus.UNWATCHED),
    )
    assertEquals(3, nextEntry(entries)?.position)
    assertEquals(3, nextEntry(listOf(entry(1, FranchiseStatus.NOT_ON_SERVERS, null)) + entries.drop(2))?.position)
    // Everything on the servers is watched: the main button starts again from the first one on the servers.
    val done = listOf(entry(1, FranchiseStatus.NOT_ON_SERVERS, null), entry(2, FranchiseStatus.WATCHED), entry(3, FranchiseStatus.UPCOMING, null))
    assertNull(nextEntry(done))
    assertEquals(2, playTarget(done)?.position)
    assertEquals(2, nextEntry(listOf(entry(1, FranchiseStatus.WATCHED), entry(2, FranchiseStatus.IN_PROGRESS)))?.position)
  }

  @Test
  fun playNextUnwatchedPlaysTheFirstFilmThatIsOnTheServers() {
    val gaps = card("gaps").copy(onServer = 2, watched = 0)
    val detail = FranchiseDetail(
      gaps.id, gaps.name, gaps.kind, gaps.art, gaps.languageLabel, gaps.onServer, gaps.watched, null, null, null, null, false,
      listOf(entry(1, FranchiseStatus.NOT_ON_SERVERS, null), entry(2, FranchiseStatus.UNWATCHED), entry(3, FranchiseStatus.UNWATCHED)),
    )
    launch(object : LibraryUiSource by franchiseSource() {
      override fun franchises() = flowOf(listOf(detail.card))
      override fun homeFranchises() = flowOf(listOf(detail.card))
      override fun franchise(id: String) = flowOf(detail.takeIf { id == "gaps" })
    })
    press(Key.DirectionDown, 6)
    assertFocused("franchises:gaps")
    press(Key.DirectionCenter)
    press(Key.DirectionCenter)
    assertEquals(listOf("movie|t2|2000" to null), played)
  }

  @Test
  fun theOrderToggleSwitchesToStoryOrderAndBack() {
    toOrbitalPage()
    val release = "entry:${"orbital1".hashCode()}"
    val storyFirst = "entry:${"orbital2".hashCode()}"
    fun left(tag: String) = rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.left
    press(Key.DirectionRight)
    assertFocused("btn:order")
    rule.onNodeWithText("Release order").assertExists()
    assertTrue(left(release) < left(storyFirst))
    press(Key.DirectionCenter)
    assertFocused("btn:order")
    rule.onNodeWithText("story order", substring = true).assertExists()
    // In story order the entry with story place 1 leads the row.
    assertTrue(left(storyFirst) < left(release))
    shot("franchise_detail_story_order")
    press(Key.DirectionDown)
    assertFocused("entry:${"orbital5".hashCode()}")
    press(Key.DirectionUp)
    assertFocused("btn:play")
    press(Key.DirectionRight)
    press(Key.DirectionCenter)
    rule.onNodeWithText("release order", substring = true).assertExists()
  }

  @Test
  fun theOrderToggleIsHiddenWithoutAStoryOrder() {
    launch(franchiseSource())
    press(Key.DirectionDown, 6)
    press(Key.DirectionRight)
    press(Key.DirectionCenter)
    assertFocused("btn:play")
    rule.onNodeWithTag("btn:order").assertDoesNotExist()
    press(Key.DirectionRight)
    assertFocused("btn:watchlist")
  }

  @Test
  fun downEntersTheEntriesOnTheNextUnwatchedTileAndOkOpensItsTitle() {
    toOrbitalPage()
    press(Key.DirectionDown)
    assertFocused("entry:${"orbital5".hashCode()}")
    press(Key.DirectionCenter)
    assertFocused("btn:play")
    rule.onNodeWithText("The Last Orbit", substring = true).assertExists()
    back()
    assertFocused("entry:${"orbital5".hashCode()}")
    press(Key.DirectionUp)
    assertFocused("btn:play")
  }

  @Test
  fun aTileThatIsNotOnTheServersShowsAPanelAndBackClosesIt() {
    toOrbitalPage()
    press(Key.DirectionDown)
    press(Key.DirectionLeft, 2)
    assertFocused("entry:${"orbital3".hashCode()}")
    press(Key.DirectionCenter)
    rule.onNode(hasText("2008 · Not on your servers") and hasAnyAncestor(hasTestTag("panel"))).assertExists()
    shot("franchise_entry_unavailable")
    back()
    assertFocused("entry:${"orbital3".hashCode()}")
  }

  @Test
  fun longPressOnATileOffersTheTitleMenu() {
    toOrbitalPage()
    press(Key.DirectionDown)
    longPressOk()
    rule.onNodeWithText("Mark watched").assertExists()
    rule.onNodeWithText("Play in VLC").assertExists()
  }

  // Frame D: the title page

  @Test
  fun theTitlePageNamesTheFranchiseAndLinksToItsPage() {
    toOrbitalPage()
    press(Key.DirectionDown)
    press(Key.DirectionCenter)
    assertFocused("btn:play")
    rule.onNodeWithText("Part of Orbital Universe · #5").assertExists()
    shot("title_page_franchise")
    // Focus starts on Play, right under the link.
    press(Key.DirectionUp)
    assertFocused("franchise:link")
    press(Key.DirectionCenter)
    // The page opens on this film's tile.
    assertFocused("entry:${"orbital5".hashCode()}")
    back()
    assertFocused("franchise:link")
    press(Key.DirectionDown)
    assertFocused("btn:play")
  }

  @Test
  fun theTitlePageHasANextInRowThatOpensTheFollowingTitle() {
    toOrbitalPage()
    press(Key.DirectionDown)
    press(Key.DirectionCenter)
    rule.onNodeWithText("Next in Orbital Universe").assertExists()
    press(Key.DirectionDown)
    assertFocused("thumb:down")
    press(Key.DirectionDown)
    // Entry 6 is the series.
    assertFocused("next:${"orbital6".hashCode()}")
    press(Key.DirectionRight, 2)
    assertFocused("next:${"orbital8".hashCode()}")
    press(Key.DirectionCenter)
    rule.onNode(hasText("2014 · Not on your servers") and hasAnyAncestor(hasTestTag("panel"))).assertExists()
    back()
    assertFocused("next:${"orbital8".hashCode()}")
    press(Key.DirectionDown)
    // More like this follows, and focus has left the franchise row.
    val tag = rule.onNode(isFocused()).fetchSemanticsNode().config.getOrNull(SemanticsProperties.TestTag)
    assertFalse(tag.orEmpty(), tag.orEmpty().startsWith("next:"))
  }

  @Test
  fun aSeriesPageNamesTheFranchiseToo() {
    toOrbitalPage()
    // Entry 5 is a film; entry 6 is the series.
    press(Key.DirectionDown)
    press(Key.DirectionRight)
    assertFocused("entry:${"orbital6".hashCode()}")
    press(Key.DirectionCenter)
    rule.onNodeWithTag("franchise:link").assertExists()
    rule.onNodeWithText("Part of Orbital Universe · #6").assertExists()
    var ups = 0
    while (focusedTag() != "franchise:link" && ups++ < 14) press(Key.DirectionUp)
    assertFocused("franchise:link")
    shot("series_page_franchise")
    press(Key.DirectionCenter)
    // The franchise page opens on this series' tile.
    assertFocused("entry:${"orbital6".hashCode()}")
  }

  @Test
  fun aTitleInNoFranchiseHasNoLinkAndNoRow() {
    launch()
    press(Key.DirectionDown, 5)
    press(Key.DirectionCenter)
    assertFocused("btn:play")
    rule.onNodeWithTag("franchise:link").assertDoesNotExist()
    rule.onNodeWithTag("franchise:next").assertDoesNotExist()
  }

  // Frame E: the four card states

  @Test
  fun cardStates() {
    fun named(name: String, kind: FranchiseKind, onServer: Int, watched: Int) = card(name, kind, onServer, watched).copy(name = name)
    rule.setContent {
      MyraTheme {
        Box(Modifier.fillMaxSize().background(MyraColors.bg).padding(start = 56.dp, top = 40.dp)) {
          Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("Card states", style = com.mehedee.myra.tv.ui.theme.MyraType.headline)
            Row(horizontalArrangement = Arrangement.spacedBy(36.dp)) {
              FranchiseTile(named("Orbital Universe", FranchiseKind.UNIVERSE, 8, 3), {})
              FranchiseTile(named("Spy Wing Universe", FranchiseKind.UNIVERSE, 5, 0), {})
              FranchiseTile(named("Ghost Train", FranchiseKind.SERIES, 2, 2), {})
            }
            Text("Entry states", style = com.mehedee.myra.tv.ui.theme.MyraType.headline)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
              EntryTile(entry(1, FranchiseStatus.WATCHED).copy(title = "Watched"), 1, next = false, onClick = {}, size = DpSize(130.dp, 73.dp))
              EntryTile(entry(2, FranchiseStatus.UNWATCHED).copy(title = "Next to watch"), 2, next = true, onClick = {}, size = DpSize(130.dp, 73.dp))
              EntryTile(entry(3, FranchiseStatus.IN_PROGRESS).copy(title = "Part-way", progress = .4f), 3, next = false, onClick = {}, size = DpSize(130.dp, 73.dp))
              EntryTile(entry(4, FranchiseStatus.NOT_ON_SERVERS, null).copy(title = "Not on your servers"), 4, next = false, onClick = {}, size = DpSize(130.dp, 73.dp))
              EntryTile(entry(5, FranchiseStatus.UPCOMING, null).copy(title = "Upcoming"), 5, next = false, onClick = {}, size = DpSize(130.dp, 73.dp))
              EntryTile(entry(6, FranchiseStatus.UNWATCHED).copy(title = "A series", isSeries = true, progress = .3f), 6, next = false, onClick = {}, size = DpSize(130.dp, 73.dp))
            }
          }
        }
      }
    }
    rule.waitForIdle()
    rule.onRoot().captureRoboImage("screenshots/franchise_card_states.png")
    rule.onNodeWithText("3 of 8 watched").assertExists()
    rule.onNodeWithText("Not started · 5 films").assertExists()
    rule.onNodeWithText("Complete · Watch again").assertExists()
    rule.onNodeWithText("2004 · Not on your servers").assertExists()
    rule.onNodeWithText("2005 · Upcoming").assertExists()
  }

  @Test
  fun backFromTheFranchiseRowReturnsToTheTopOfHome() {
    toFranchiseRow()
    press(Key.DirectionRight)
    back()
    assertFocused("hero:play")
  }

  @Test
  fun playPauseOnACompleteFranchisePlaysFromTheFirstFilm() {
    toFranchiseRow()
    // Orbital, Harbour Cop, Night Market, Spy Wing, Detective Rudra, Ghost Train.
    press(Key.DirectionRight, 5)
    assertFocused("franchises:ghost")
    rule.onNode(hasText("Complete") and hasAnyAncestor(hasTestTag("franchise:header"))).assertExists()
    press(Key.MediaPlayPause)
    assertEquals(1, played.size)
    assertTrue(played.single().first, played.single().first.startsWith("movie|"))
  }

  @Test
  fun customiseHomeListsTheFranchisesRow() {
    val source = object : LibraryUiSource by franchiseSource(), HomeCustomiser {
      override fun homeChoices() = flowOf(
        HomeChoices(
          listOf(HomeChoice("tonight", "Tonight's pick", false, true)),
          listOf(
            HomeChoice("continueWatching", "Continue Watching", true, true, canMoveDown = true),
            HomeChoice("recent", "New on your servers", true, true, canMoveUp = true, canMoveDown = true),
            HomeChoice("franchises", "Franchises", true, true, canMoveUp = true, canMoveDown = true),
            HomeChoice("topRated", "Top rated", true, false, canMoveUp = true),
          ),
        ),
      )
      override suspend fun setHomeShown(choice: HomeChoice, shown: Boolean) {}
      override suspend fun moveHomeChoice(choice: HomeChoice, offset: Int) {}
      override suspend fun setHomePinned(id: String, pinned: Boolean) {}
      override suspend fun resetHome() {}
    }
    launch(source)
    press(Key.DirectionLeft)
    press(Key.DirectionDown, 6)
    press(Key.DirectionCenter)
    press(Key.DirectionRight)
    rule.onNodeWithTag("settings:Home").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
    settle()
    press(Key.DirectionCenter)
    assertFocused("home:section:tonight")
    rule.onNodeWithTag("home:category:franchises").assertExists()
    press(Key.DirectionDown, 3)
    assertFocused("home:category:franchises")
    press(Key.DirectionCenter)
    rule.onNodeWithText("Hide").assertExists()
    press(Key.Back)
    shot("customise_home_franchises")
  }
}
