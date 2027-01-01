package com.mehedee.myra.tv.data

import com.mehedee.myra.tv.core.DirectoryEntry
import com.mehedee.myra.tv.core.DirectoryListing
import com.mehedee.myra.tv.core.EntryKind
import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.data.library.LibraryException
import com.mehedee.myra.tv.data.library.LibraryStore
import com.mehedee.myra.tv.data.library.TitleOrder
import java.io.File
import java.io.RandomAccessFile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LibraryStoreTest {
  private val test = TestLibrary()
  private val store = test.store
  private val dune = Film("2021/Dune%20(2021)/", "Dune.2021.1080p.mkv", added = 3_000)
  private val odd = Film("2020/%E2%99%A5%20%5Bx%5D/", "A+B%25%20%E2%99%A5%20(2020)%20%5B720p%5D.mkv", added = 2_000)
  private val show = (1..3).map { Film("TV/Lost%20(TV%20Series%202004)/Season%201/", "Lost.S01E0$it.mkv", added = 1_000L + it) }

  private fun refusal(change: (File) -> Unit): String = runBlocking {
    val file = store.incoming("bad.db")
    change(file)
    try {
      store.install(file)
      fail("The file was accepted.")
      ""
    } catch (error: LibraryException) {
      error.reason
    }
  }

  @Test fun readsPagesSearchAndTitles() = runBlocking {
    test.install(listOf(dune, odd) + show)
    val channel = store.read { it.channels() }!!.single()
    assertEquals("English" to 3, channel.name to channel.titles)
    fun names(order: TitleOrder, kind: Kind? = null, offset: Int = 0) =
      runBlocking { store.read { it.channelPage(channel.id, order, kind, offset, 2) }!!.map { it.name } }
    assertEquals("Dune", names(TitleOrder.NEWEST).first())
    assertEquals(listOf("Lost"), names(TitleOrder.NEWEST, offset = 2))
    assertEquals(listOf("Lost"), names(TitleOrder.NAME, Kind.SERIES))
    assertEquals(listOf("Dune"), test.library.search("du").map { it.name })
    assertEquals(emptyList<String>(), test.library.search("\"* -").map { it.name })
    val title = test.library.title("series|lost|2004")!!
    assertEquals(listOf(1, 2, 3), title.versions.map { it.episode })
  }

  @Test fun anOddAddressStaysExactAndKeepsItsPosition() = runBlocking {
    test.install(listOf(odd))
    val key = test.library.newest(1).single().id
    val address = ROOT + odd.folder + odd.leaf
    assertEquals(address, test.library.title(key)!!.versions.single().id)
    assertTrue(test.library.recordPlayback(key, address, 0, false) { 600.0 to 6_000.0 })
    assertEquals(600.0, test.library.title(key)!!.versions.single().progressSeconds, 0.0)
    assertEquals(address, test.library.continueWatching(5).single().fileUrl)
    // The next library from the Mac does not touch it.
    test.install(listOf(odd, dune))
    assertEquals(600.0, test.library.continueWatching(5).single().seconds, 0.0)
  }

  @Test fun refusesWhatItCannotUseAndKeepsTheLibrary() = runBlocking {
    val build = test.install(listOf(dune))
    assertEquals("bad_library", refusal { it.writeText("not a database") })
    assertEquals("newer_format", refusal { makeLibrary(it, listOf(odd), format = 2) })
    assertEquals("bad_library", refusal { makeLibrary(it, emptyList(), roots = emptyList()) })
    assertEquals("bad_library", refusal { file ->
      makeLibrary(file, (1..800).map { Film("x/", "Film.$it.(2001).mkv") })
      RandomAccessFile(file, "rw").use { it.seek(file.length() / 2); it.write(ByteArray(20_000) { 0x5a }) }
    })
    assertEquals(build, store.read { it.info.build })
    assertEquals("Dune", test.library.newest(1).single().name)
  }

  @Test fun aNewLibraryCanBeTakenBackAndTheSameOneChangesNothing() = runBlocking {
    val first = test.install(listOf(dune))
    assertFalse(store.state.value.previous)
    test.now[0]++
    val second = test.install(listOf(dune, odd))
    assertTrue(store.state.value.previous)
    val again = store.incoming("again.db")
    makeLibrary(again, listOf(odd), build = second)
    store.install(again)
    assertEquals(2, test.library.newest(9).size)
    assertTrue(store.goBack())
    assertEquals(first, store.read { it.info.build })
    assertTrue(store.goBack())
    assertEquals(second, store.read { it.info.build })
    test.now[0]++
    test.install(listOf(dune))
    // The library in use and the one before it, and nothing else.
    assertEquals(2, File(test.folder, "library").listFiles()!!.count { it.name.startsWith("library-") })
  }

  @Test fun aDamagedLibraryFallsBackToThePreviousOne() = runBlocking {
    val first = test.install(listOf(dune))
    test.now[0]++
    test.install(listOf(odd))
    val folder = File(test.folder, "library")
    val (current, _) = File(folder, "current").readLines()
    val copy = File(test.folder, "copy").apply { mkdirs() }
    folder.listFiles()!!.forEach { it.copyTo(File(copy, it.name)) }
    File(copy, current).writeText("broken")
    File(copy, "incoming.gz").writeText("left over")
    val reopened = LibraryStore(copy)
    assertEquals(first, reopened.read { it.info.build })
    assertFalse(File(copy, "incoming.gz").exists())
  }

  @Test fun noLibraryIsNoError() = runBlocking {
    assertNull(store.read { 1 })
    assertEquals(emptyList<Any>(), test.library.channels())
    assertNull(store.state.value.info)
  }

  private fun listing(path: String, vararg entries: DirectoryEntry) = DirectoryListing(ROOT + path, entries.toList(), null)
  private fun file(path: String, leaf: String, date: Long?) = DirectoryEntry(leaf, ROOT + path + leaf, EntryKind.FILE, 5_000, date)
  private fun folder(path: String, leaf: String, date: Long?) = DirectoryEntry(leaf, ROOT + path + leaf + "/", EntryKind.FOLDER, null, date)

  @Test fun aSavedFolderAddsAndRemovesFilesAndFolders() = runBlocking {
    test.install(listOf(dune, odd) + show)
    val season = show.first().folder
    val saved = store.change({ it.changed }) {
      it.save(1, season, listing(season, file(season, "Lost.S01E02.mkv", 1_002), file(season, "Lost.S01E03.mkv", 1_003), file(season, "Lost.S01E04.mkv", 9_000)), 20_000)
    }!!
    assertEquals(1, saved.added)
    assertEquals(listOf(2, 3, 4), test.library.title("series|lost|2004")!!.versions.map { it.episode })
    assertEquals("Lost", test.library.newest(1).single().name)
    // The year's folder no longer lists the film's folder.
    store.change({ it.changed }) { it.save(1, "2021/", listing("2021/", folder("2021/", "New%20(2021)", 5)), 20_000) }
    assertNull(test.library.title("movie|dune|2021"))
    assertEquals(emptyList<String>(), test.library.search("dune").map { it.name })
    assertEquals(null, store.read { it.folder(1, "2021/New%20(2021)/") }!!.modified)
    assertEquals(2, store.read { it.channels() }!!.single().titles)
  }

  @Test fun aNewEpisodeJoinsTheTitleCorrectedOnTheMac() = runBlocking {
    test.install(show)
    // The Mac stored the series under another key.
    val file = store.incoming("corrected.db")
    makeLibrary(file, show)
    android.database.sqlite.SQLiteDatabase.openDatabase(file.path, null, 0).use { it.execSQL("UPDATE titles SET key = 'series|lost again|2004', name = 'Lost Again'") }
    store.install(file)
    val season = show.first().folder
    store.change({ true }) { it.save(1, season, listing(season, *(1..4).map { n -> file(season, "Lost.S01E0$n.mkv", 1_000L + n) }.toTypedArray()), 20_000) }
    assertEquals(4, test.library.title("series|lost again|2004")!!.versions.size)
    assertEquals(1, test.library.newest(9).size)
  }

  @Test fun whatTheTvReadLaterSurvivesAnOlderLibraryFromTheMac() = runBlocking {
    test.install(listOf(dune) + show)
    val season = show.first().folder
    store.change({ true }) { it.save(1, season, listing(season, *(2..4).map { n -> file(season, "Lost.S01E0$n.mkv", 1_000L + n) }.toTypedArray()), now = 2_000) }
    store.change({ true }) { it.save(1, "2021/", listing("2021/"), now = 2_000) }
    test.now[0]++
    test.install(listOf(dune, odd) + show, checked = 1_500)
    assertEquals(listOf(2, 3, 4), test.library.title("series|lost|2004")!!.versions.map { it.episode })
    assertNull("The film was gone from the server when the TV looked.", test.library.title("movie|dune|2021"))
    assertEquals(2, store.read { it.channels() }!!.single().titles)
    // A Mac that looked later is right.
    test.now[0]++
    test.install(listOf(dune) + show, checked = 3_000)
    assertEquals(listOf(1, 2, 3), test.library.title("series|lost|2004")!!.versions.map { it.episode })
    assertEquals("Dune", test.library.title("movie|dune|2021")!!.name)
  }

  @Test fun aShowThatTheMacSawDisappearLaterStaysAway() = runBlocking {
    test.install(listOf(dune, Film("Lost/S1/", "Lost.S01E01.mkv")))
    store.change({ true }) { it.save(1, "Lost/S1/", listing("Lost/S1/", file("Lost/S1/", "Lost.S01E01.mkv", 1_000)), now = 2_000) }
    test.now[0]++
    test.install(listOf(dune), checked = 3_000)
    assertEquals(listOf("movie|dune|2021"), test.library.newest(9).map { it.id })
    assertNull(store.read { it.folder(1, "Lost/S1/") })
  }

  @Test fun theLibraryIsOneFileWithoutAWriteAheadLog() = runBlocking {
    test.install(listOf(dune))
    store.change({ true }) { it.save(1, "2021/", listing("2021/"), now = 2_000) }
    assertEquals(emptyList<String>(), java.io.File(test.folder, "library").list()!!.filter { it.endsWith("-wal") || it.endsWith("-shm") })
  }

  @Test fun aLostPointerCostsNoLibrary() = runBlocking {
    test.install(listOf(dune))
    java.io.File(test.folder, "library/current").writeText("")
    val again = com.mehedee.myra.tv.data.library.LibraryStore(java.io.File(test.folder, "library"))
    assertEquals(listOf("Dune"), again.read { library -> library.newest(9).map { it.name } })
  }

  @Test fun anotherBuildThanAnnouncedIsRefusedBeforeItIsUsed() = runBlocking {
    val first = test.install(listOf(dune))
    val incoming = store.incoming("incoming.db")
    makeLibrary(incoming, listOf(odd))
    assertEquals("bad_library", runCatching { store.install(incoming, "other") }.exceptionOrNull().let { (it as com.mehedee.myra.tv.data.library.LibraryException).reason })
    assertEquals(first, store.state.value.info!!.build)
  }
}
