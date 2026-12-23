package com.mehedee.myra.tv.data

import com.mehedee.myra.tv.core.EntertainmentPersonalData
import com.mehedee.myra.tv.core.franchise.EntryStatus
import com.mehedee.myra.tv.core.franchise.FranchiseCatalogue
import com.mehedee.myra.tv.data.db.CollectionEntity
import com.mehedee.myra.tv.data.db.HistoryEntity
import com.mehedee.myra.tv.data.db.MetadataEntity
import com.mehedee.myra.tv.data.db.TitleEntity
import com.mehedee.myra.tv.data.franchise.FranchiseStore
import com.mehedee.myra.tv.data.tmdb.MetadataService
import com.mehedee.myra.tv.data.tmdb.TmdbClient
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The membership is built again only when titles or franchise facts change, not on history or personal writes. */
@RunWith(RobolectricTestRunner::class)
class FranchiseMembershipCacheTest {
  private val time = 1_000_000_000_000L
  private val library = Library(null) { time }
  private val db = library.db
  private val store = FranchiseStore(db, MetadataService(TmdbClient(), db.metadata(), library.discovery.discovery(), {}) { time }, { time })
  private val catalogue = FranchiseCatalogue(1, emptyList())

  @After
  fun close() = library.close()

  private suspend fun film(n: Int, collection: Int?) {
    db.titles().upsert(listOf(TitleEntity("movie|f$n|2000", "F$n", "2000", "movie", "f$n", n.toLong())))
    db.metadata().put(
      MetadataEntity(
        "movie|f$n|2000", providerId = n, title = "F$n", releaseDate = "200$n-01-01", language = "en", runtimeMinutes = 100,
        cacheKey = "k", fetchedAt = 0, collectionId = collection, collectionName = collection?.let { "C" }, franchiseAt = 1,
      ),
    )
  }

  @Test
  fun historyPersonalAndUnrelatedMetadataWritesKeepTheMembership() = runBlocking<Unit> {
    film(1, 10)
    film(2, 10)
    val first = store.derive(catalogue, EntertainmentPersonalData())
    assertEquals(1, store.builds)
    assertEquals(listOf("c10"), first.listed.map { it.id })
    assertEquals(2, first.get("c10")!!.onServer)
    assertEquals(0, first.get("c10")!!.watched)

    // A personal change: only the overlay moves.
    val watched = store.derive(catalogue, EntertainmentPersonalData(watched = setOf("movie|f1|2000"))).get("c10")!!
    assertEquals(1, watched.watched)
    assertEquals("movie|f2|2000", watched.nextTitleId)
    assertEquals(EntryStatus.WATCHED, watched.entries.first().status)
    assertEquals(1, store.builds)

    // History writes (every position save) do not advance the facts, and do not rebuild.
    db.history().put(listOf(HistoryEntity("http://x/f2.mkv", 10.0, 100.0, 5)))
    store.derive(catalogue, EntertainmentPersonalData())
    // Neither does a metadata column that membership does not read.
    db.openHelper.writableDatabase.execSQL("UPDATE metadata SET trailerUrl = 'https://youtu.be/x' WHERE titleId = 'movie|f1|2000'")
    store.derive(catalogue, EntertainmentPersonalData())
    assertEquals(1, store.builds)
    // The backfill's search for collections to fetch reads the same membership.
    assertEquals(listOf(10), store.dueCollections(catalogue))
    assertEquals(1, store.builds)
  }

  @Test
  fun aChangeToTheFactsTitlesOrCollectionsBuildsItAgain() = runBlocking<Unit> {
    film(1, 10)
    film(2, null)
    assertTrue(store.derive(catalogue, EntertainmentPersonalData()).listed.isEmpty())
    assertEquals(1, store.builds)
    // Franchise facts arrive for the second film.
    assertEquals(1, db.franchises().setFacts("movie|f2|2000", 2, 10, "C", null, null, null, null, time))
    assertEquals(2, store.derive(catalogue, EntertainmentPersonalData()).get("c10")!!.onServer)
    assertEquals(2, store.builds)
    // A fetched collection changes the entries.
    db.franchises().putCollection(CollectionEntity(10, "Ten", fetchedAt = time))
    store.derive(catalogue, EntertainmentPersonalData())
    assertEquals(3, store.builds)
    // A new title changes the catalogue generation.
    film(3, 10)
    assertEquals(3, store.derive(catalogue, EntertainmentPersonalData()).get("c10")!!.onServer)
    assertEquals(4, store.builds)
    // Another catalogue is another membership.
    store.derive(FranchiseCatalogue(1, emptyList()), EntertainmentPersonalData())
    assertEquals(5, store.builds)
  }
}
