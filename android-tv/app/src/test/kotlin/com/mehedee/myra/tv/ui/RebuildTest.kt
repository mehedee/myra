@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.mehedee.myra.tv.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextInput
import androidx.paging.LoadState
import androidx.paging.LoadStates
import androidx.paging.PagingData
import com.mehedee.myra.tv.ui.model.BrowseFilter
import com.mehedee.myra.tv.ui.model.BrowseOptions
import com.mehedee.myra.tv.ui.model.BrowsePage
import com.mehedee.myra.tv.ui.model.GridTitles
import com.mehedee.myra.tv.ui.model.CollectionLibrary
import com.mehedee.myra.tv.ui.model.Facet
import com.mehedee.myra.tv.ui.model.FacetValue
import com.mehedee.myra.tv.ui.model.HomeFeed
import com.mehedee.myra.tv.ui.model.KindFeed
import com.mehedee.myra.tv.ui.model.LibraryPages
import com.mehedee.myra.tv.ui.model.LibraryUiSource
import com.mehedee.myra.tv.ui.model.TitleCard
import com.mehedee.myra.tv.ui.model.TitleKind
import com.mehedee.myra.tv.ui.sample.SampleLibrary
import com.mehedee.myra.tv.ui.components.decoding
import java.util.concurrent.Executors
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The library is rebuilt while a page is open or behind another one. The focus is never lost and nothing jumps. */
class RebuildTest : TvTest() {
  private val sample = SampleLibrary()

  /** The tag of the focused element. Fails when nothing has the focus. */
  private fun focusedTag(): String = rule.onNode(isFocused()).fetchSemanticsNode().config.getOrNull(SemanticsProperties.TestTag).orEmpty()
  private fun focusedText(): String = rule.onNode(isFocused()).fetchSemanticsNode().config[SemanticsProperties.ContentDescription].first()
  private fun text(tag: String) = rule.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.Text].first().text

  private fun back() {
    rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
    settle()
  }

  private fun <T> MutableStateFlow<T>.set(change: (T) -> T) {
    rule.runOnUiThread { value = change(value) }
    settle()
  }

  private fun until(key: Key, limit: Int = 30, holds: () -> Boolean) {
    var steps = 0
    while (!holds() && steps++ < limit) press(key)
    assertTrue(focusedTag(), holds())
  }

  // Home, Movies and Series

  @Test fun homeWithoutAHeroMovesToItsFirstRowWhenTheRowOfTheOpenTitleIsGone() {
    val home = MutableStateFlow(runBlocking { sample.home().first() }.copy(hero = null))
    launch(object : LibraryUiSource by sample { override fun home() = home })
    // The first row stands scrolled to its end.
    press(Key.DirectionRight, 6)
    until(Key.DirectionDown) { focusedTag().startsWith("recent:") }
    press(Key.DirectionDown)
    val row = focusedTag().substringBefore(':')
    assertNotEquals("recent", row)
    press(Key.DirectionCenter)
    home.set { feed -> feed.copy(rows = feed.rows.filterNot { it.id == row || it.id == "recent" }) }
    back()
    assertTrue(focusedTag(), focusedTag().startsWith("upnext:"))
    press(Key.DirectionDown)
    assertTrue(focusedTag(), focusedTag().startsWith("tonight:"))
  }

  @Test fun moviesWithoutAPickMovesToItsFirstRowWhenTheRowOfTheOpenTitleIsGone() {
    val found = MutableStateFlow(runBlocking { sample.discover(TitleKind.Movie).first() }.copy(picks = emptyList()))
    launch(object : LibraryUiSource by sample { override fun discover(kind: TitleKind) = found })
    press(Key.DirectionLeft)
    press(Key.DirectionDown)
    press(Key.DirectionCenter)
    until(Key.DirectionDown) { focusedTag().startsWith("new:") }
    press(Key.DirectionCenter)
    found.set { feed -> feed.copy(rows = feed.rows.filterNot { it.id == "new" }) }
    back()
    assertTrue(focusedTag(), focusedTag().startsWith("topPicks:"))
  }

  /** The row stays, its titles are others: the neighbour may stand outside the part of the row that is drawn. */
  @Test fun aRowWithOtherTitlesKeepsTheFocusInIt() {
    val home = MutableStateFlow(runBlocking { sample.home().first() }.copy(hero = null))
    launch(object : LibraryUiSource by sample { override fun home() = home })
    until(Key.DirectionDown) { focusedTag().startsWith("recent:") }
    press(Key.DirectionRight, 6)
    val old = focusedTag()
    press(Key.DirectionCenter)
    home.set { feed ->
      feed.copy(rows = feed.rows.map { row ->
        if (row.id == "recent") row.copy(items = row.items.map { it.copy(id = "new|${it.id}") }) else row
      })
    }
    back()
    assertNotEquals(old, focusedTag())
    assertTrue(focusedTag(), focusedTag().startsWith("recent:"))
  }

  // Grid

  private fun film(i: Int) = runBlocking { sample.home().first().rows.first { it.id == "recent" }.items[0] }
    .copy(id = "movie|film $i|2020", title = "Film $i")

  /** A grid whose titles and counts the test changes. */
  private inner class GridSource(
    val cards: MutableStateFlow<List<TitleCard>>, private val years: MutableStateFlow<Int> = MutableStateFlow(20),
    private val gate: (BrowseFilter) -> CompletableDeferred<Unit>? = { null },
  ) : LibraryUiSource by sample {
    private val done = LoadState.NotLoading(true)
    override fun browsePage(kind: TitleKind, filter: BrowseFilter, shown: GridTitles?): Flow<BrowsePage> = combine(cards, years) { list, count ->
      val values = List(count) { FacetValue("${2024 - it}", 3) }
      BrowsePage(
        BrowseOptions(if (filter.activeCount > 0) 7 else list.size, list.size, mapOf(Facet.Year to values, Facet.Genre to listOf(FacetValue("Drama", 2), FacetValue("Crime", 1)))),
      ) {
        flow {
          gate(filter)?.await()
          emit(PagingData.from(list, LoadStates(done, done, done)))
        }
      }
    }
  }

  private fun openGrid(source: LibraryUiSource) {
    launch(source)
    press(Key.DirectionLeft)
    press(Key.DirectionDown)
    press(Key.DirectionCenter)
    until(Key.DirectionDown) { focusedTag() == "genres:all" }
    press(Key.DirectionCenter)
  }

  @Test fun aGridThatChangedBehindATitleKeepsAVisiblePosterFocused() {
    val source = GridSource(MutableStateFlow(List(90) { film(it) }))
    openGrid(source)
    press(Key.DirectionDown, 8)
    assertEquals("grid:movie|film 48|2020", focusedTag())
    press(Key.DirectionCenter)
    source.cards.set { List(60) { film(it + 200) } }
    back()
    assertTrue(focusedTag(), focusedTag().startsWith("grid:"))
    // The page did not jump to its top.
    assertNotEquals("grid:movie|film 200|2020", focusedTag())
  }

  @Test fun aPosterThatMovedFarAwayIsFoundAgain() {
    val source = GridSource(MutableStateFlow(List(90) { film(it) }))
    openGrid(source)
    press(Key.DirectionDown)
    val poster = focusedTag()
    press(Key.DirectionCenter)
    source.cards.set { List(500) { i -> film(i + 200) } + it }
    back()
    assertEquals(poster, focusedTag())
  }

  @Test fun aGridThatEmptiedBehindATitleFocusesAButton() {
    val source = GridSource(MutableStateFlow(List(90) { film(it) }))
    openGrid(source)
    press(Key.DirectionDown, 3)
    press(Key.DirectionCenter)
    source.cards.set { emptyList() }
    back()
    assertTrue(focusedTag(), focusedTag() == "filter" || focusedTag() == "clear")
  }

  @Test fun theCountsWaitForThePosters() {
    val gate = CompletableDeferred<Unit>()
    openGrid(GridSource(MutableStateFlow(List(30) { film(it) })) { filter -> gate.takeIf { filter.activeCount > 0 } })
    assertEquals("30 titles", text("count"))
    until(Key.DirectionUp) { focusedTag() == "filter" }
    press(Key.DirectionCenter)
    until(Key.DirectionDown) { focusedTag() == "panel:watched" }
    press(Key.DirectionCenter)
    assertEquals("30 titles", text("count"))
    rule.runOnUiThread { gate.complete(Unit) }
    settle()
    assertEquals("7 of 30 · not watched", text("count"))
  }

  // Filter panel

  private fun openYears(years: MutableStateFlow<Int>) {
    openGrid(GridSource(MutableStateFlow(List(30) { film(it) }), years))
    until(Key.DirectionUp) { focusedTag() == "filter" }
    press(Key.DirectionCenter)
    until(Key.DirectionDown) { focusedTag() == "panel:Year" }
    press(Key.DirectionCenter)
    assertFocused("value:2024")
  }

  @Test fun theFindFieldStaysWhileTheListShrinks() {
    val years = MutableStateFlow(20)
    openYears(years)
    press(Key.DirectionUp)
    assertFocused("find")
    press(Key.DirectionCenter)
    rule.onNodeWithTag("find:input").performTextInput("202")
    settle()
    years.set { 5 }
    assertFocused("find:input")
    back()
    assertFocused("value:2024")
    rule.onNodeWithTag("find").assertExists()
  }

  @Test fun aValueThatDisappearsHandsItsFocusOn() {
    val years = MutableStateFlow(20)
    openYears(years)
    press(Key.DirectionDown, 7)
    assertFocused("value:2017")
    years.set { 5 }
    assertFocused("value:2020")
    years.set { 0 }
    assertFocused("facet:none")
    years.set { 20 }
    assertTrue(focusedTag(), focusedTag().startsWith("value:"))
  }

  // Tonight

  @Test fun theFocusOfTheTonightLineFollowsItsTitle() = tonight(list = false)

  @Test fun theFocusOfTheTonightListFollowsItsTitle() = tonight(list = true)

  private fun tonight(list: Boolean) {
    runBlocking { sample.changeTonight { it.copy(list = list) } }
    val feed = MutableStateFlow(runBlocking { sample.tonight().first()!! })
    launch(object : LibraryUiSource by sample { override fun tonight() = feed })
    press(Key.DirectionDown, 2)
    press(if (list) Key.DirectionDown else Key.DirectionRight)
    val title = focusedTag()
    assertEquals("tonight:${feed.value.blocks[1].card.id}", title)
    // What was half watched is done: the others move up.
    feed.set { it.copy(blocks = it.blocks.drop(1)) }
    assertEquals(title, focusedTag())
    feed.set { it.copy(blocks = it.blocks.drop(1)) }
    assertEquals("tonight:${feed.value.blocks[0].card.id}", focusedTag())
  }

  /** Counts how often its items are read. */
  private class Counted<T>(private val all: List<T>, private val reads: IntArray) : AbstractList<T>() {
    override val size get() = all.size
    override fun get(index: Int): T = all[index].also { reads[0]++ }
  }

  @Test fun aTickOfTheTonightClockLeavesTheOtherRowsAlone() {
    val reads = IntArray(1)
    val home = MutableStateFlow(runBlocking { sample.home().first() }.let { feed -> HomeFeed(feed.hero, feed.rows.map { it.copy(items = Counted(it.items, reads)) }) })
    val feed = MutableStateFlow(runBlocking { sample.tonight().first()!! })
    launch(object : LibraryUiSource by sample {
      override fun home() = home
      override fun tonight() = feed
    })
    press(Key.DirectionDown, 2)
    val before = reads[0]
    assertTrue(before > 0)
    feed.set { it.copy(limit = it.limit - 1) }
    assertEquals(before, reads[0])
  }

  // Title page

  @Test fun aSimilarTitleThatDisappearsHandsItsFocusOn() {
    val gone = MutableStateFlow(emptySet<String>())
    val id = "movie|the last orbit|2025"
    val source = object : LibraryUiSource by sample {
      override fun title(titleId: String) = sample.title(titleId).combine(gone) { detail, gone ->
        detail?.copy(moreLikeThis = detail.moreLikeThis.filterNot { it.id in gone })
      }
    }
    val similar = runBlocking { sample.title(id).first()!!.moreLikeThis }
    launch(source)
    until(Key.DirectionDown) { focusedTag().startsWith("recent:") }
    press(Key.DirectionCenter)
    until(Key.DirectionDown) { focusedText().startsWith(similar[0].title) }
    press(Key.DirectionRight)
    assertTrue(focusedText(), focusedText().startsWith(similar[1].title))
    gone.set { setOf(similar[1].id) }
    assertTrue(focusedText(), focusedText().startsWith(similar[2].title))
    // Also while the page of that title is open.
    press(Key.DirectionCenter)
    gone.set { it + similar[2].id }
    back()
    assertTrue(focusedText(), similar.filter { it.id !in gone.value }.any { focusedText().startsWith(it.title) })
    gone.set { similar.map(TitleCard::id).toSet() }
    assertFocused("btn:play")
  }

  // Movies

  @Test fun aSuggestionThatReturnsDoesNotTakeTheHeroBack() {
    val picks = runBlocking { sample.discover(TitleKind.Movie).first() }
    val (a, b, c) = picks.picks
    val found = MutableStateFlow(KindFeed(listOf(a, b, c), picks.rows))
    launch(object : LibraryUiSource by sample { override fun discover(kind: TitleKind) = found })
    press(Key.DirectionLeft)
    press(Key.DirectionDown)
    press(Key.DirectionCenter)
    fun hero() = text("hero:title")
    assertEquals(a.title, hero())
    // A new order leaves the hero alone.
    found.set { it.copy(picks = listOf(b, a, c)) }
    assertEquals(a.title, hero())
    found.set { it.copy(picks = listOf(b, c)) }
    assertEquals(b.title, hero())
    found.set { it.copy(picks = listOf(a, b, c)) }
    assertEquals(b.title, hero())
    // Both were shown, so the third is next.
    press(Key.DirectionRight)
    press(Key.DirectionCenter)
    assertEquals(c.title, hero())
  }

  // Leaving a page

  @Test fun thePageThatIsLeftStopsItsWorkAtOnce() {
    var stopped = 0
    launch(object : LibraryUiSource by sample {
      override fun discover(kind: TitleKind) = sample.discover(kind).onCompletion { stopped++ }
    })
    press(Key.DirectionLeft)
    press(Key.DirectionDown)
    press(Key.DirectionCenter)
    assertEquals(0, stopped)
    until(Key.DirectionDown) { focusedTag().startsWith("topPicks:") }
    press(Key.DirectionCenter)
    assertEquals(1, stopped)
    back()
    assertTrue(focusedTag(), focusedTag().startsWith("topPicks:"))
  }

  // Collections

  @Test fun aSlowCollectionWriteDoesNotOpenAClosedPanelAgain() {
    val gate = CompletableDeferred<Unit>()
    val slow = object : CollectionLibrary by sample.collections {
      override suspend fun setMember(id: String, titleId: String, member: Boolean) {
        gate.await()
        sample.collections.setMember(id, titleId, member)
      }
    }
    launch(object : LibraryUiSource by sample, LibraryPages by sample { override val collections = slow })
    until(Key.DirectionDown) { focusedTag().startsWith("recent:") }
    press(Key.DirectionCenter)
    press(Key.DirectionDown)
    press(Key.DirectionRight, 2)
    assertFocused("btn:more")
    press(Key.DirectionCenter)
    choose("Add to collection")
    press(Key.DirectionCenter)
    back()
    rule.runOnUiThread { gate.complete(Unit) }
    settle()
    // The menu that Back returned to is still there.
    rule.onNodeWithText("Play in VLC").assertExists()
    back()
    assertTrue(rule.onAllNodesWithTag("panel").fetchSemanticsNodes().isEmpty())
    assertFocused("btn:more")
    assertFalse(gate.isActive)
  }

  // Pictures

  @Test fun bundledPicturesAreDecodedOffTheMainThread() {
    val worker = Executors.newSingleThreadExecutor()
    var decoded = 0
    decoding = object : CoroutineDispatcher() {
      override fun dispatch(context: CoroutineContext, block: Runnable) {
        decoded++
        // Waits, so that the picture is there when the test looks.
        worker.submit(block).get()
      }
    }
    launch(sample)
    assertTrue(decoded > 0)
    val before = decoded
    until(Key.DirectionDown) { focusedTag().startsWith("recent:") }
    press(Key.DirectionRight)
    assertTrue(decoded > before)
    worker.shutdown()
  }
}
