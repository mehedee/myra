package com.mehedee.myra.tv.data

import com.mehedee.myra.tv.data.db.HistoryEntity
import org.junit.Assert.assertFalse
import com.mehedee.myra.tv.core.RecommendationFeedback
import com.mehedee.myra.tv.data.archive.ArchiveService
import com.mehedee.myra.tv.core.recommend.effectiveThumb
import com.mehedee.myra.tv.core.recommend.Thumb
import com.mehedee.myra.tv.core.EntertainmentPersonalData
import com.mehedee.myra.tv.core.AppleDate
import com.mehedee.myra.tv.core.EntertainmentCollection
import com.mehedee.myra.tv.core.SmartCollection
import com.mehedee.myra.tv.core.SmartField
import com.mehedee.myra.tv.core.SmartOperator
import com.mehedee.myra.tv.core.SmartRule
import com.mehedee.myra.tv.core.creatingCollection
import com.mehedee.myra.tv.core.deletingCollection
import com.mehedee.myra.tv.core.deletingSmartCollection
import com.mehedee.myra.tv.core.newCollectionId
import com.mehedee.myra.tv.core.savingSmartCollection
import com.mehedee.myra.tv.core.ArchiveException
import com.mehedee.myra.tv.core.ArchiveReader
import com.mehedee.myra.tv.core.HomeCategoryPreferences
import com.mehedee.myra.tv.core.home.settingHidden
import com.mehedee.myra.tv.core.home.settingPinned
import com.mehedee.myra.tv.data.archive.ImportMode
import com.mehedee.myra.tv.data.archive.ImportPreview
import com.mehedee.myra.tv.data.setup.SetupServer
import okhttp3.OkHttpClient
import okhttp3.Request
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ArchiveServiceTest {
  private val server = FixtureServer()
  private val library = Library()
  private val repository = library.repository

  @After
  fun close() {
    library.close()
    server.close()
  }

  private val sourceId = "0E7C2F52-9C2B-4B8E-9C2A-6A1F0B1C2D3E"

  private fun archive(
    identityVersion: Int? = 5,
    watchlist: String = "\"movie|dune|2021\"",
    watched: String = "",
    history: String = "",
    source: String = "http://library.test/media/",
  ) = ArchiveReader.read(
    """
    {"schemaVersion":1,
     "personal":{"schemaVersion":1,"watchlist":[$watchlist],"watched":[$watched],
       "collections":[{"id":"C1","name":"Favourites","titleIDs":["movie|heat|1995"]}],
       "followed":[],"knownEpisodeIDs":[],"matchCorrections":{},"preferences":{"notifications":false},
       "history":{$history},"ratings":{"movie|dune|2021":4},"notes":{"movie|dune|2021":"mac note"}
       ${if (identityVersion == null) "" else ",\"identityVersion\":$identityVersion"}},
     "sources":[{"id":"$sourceId","name":"Mac","url":"$source"}],
     "playerState":{"speed":1,"audioLanguage":"en","subtitleLanguage":"en","autoplay":true,
       "automaticSkipping":false,"markers":{}}}
    """.trimIndent().toByteArray()
  )

  private fun record(url: String, seconds: Int, updatedMillis: Long) =
    "\"$url\":{\"seconds\":$seconds,\"duration\":1000,\"updated\":" +
      "${AppleDate.ofEpochMillis(updatedMillis).secondsSinceReference}}"

  private suspend fun local() = PersonalStore(library.db).loadWithHistory()

  @Test
  fun previewCountsWithoutChanging() = runBlocking<Unit> {
    val preview = repository.previewImport(archive(history = record("http://library.test/a.mkv", 5, 1)))
    assertEquals(ImportPreview(1, 0, 1, 1, 1, 1, 1), preview)
    assertTrue(local().watchlist.isEmpty())
    assertTrue(repository.backupFiles().isEmpty())
  }

  @Test
  fun replaceBacksUpFirst() = runBlocking<Unit> {
    repository.toggleWatchlist("movie|old|2000")
    repository.saveProgress("http://library.test/old.mkv", 10.0, 100.0)
    repository.importArchive(archive(), ImportMode.REPLACE)

    assertEquals(setOf("movie|dune|2021"), local().watchlist)
    assertTrue(local().history.isEmpty())
    val backup = ArchiveReader.read(repository.backupFiles().single().readBytes()).personal
    assertEquals(setOf("movie|old|2000"), backup.watchlist)
    assertEquals(10.0, backup.history.getValue("http://library.test/old.mkv").seconds, 0.0)
    assertEquals(listOf(sourceId), library.db.sources().all().map { it.id })
    assertEquals(listOf(sourceId), library.scheduler.queued)
  }

  @Test
  fun mergeUnionsAndKeepsNewestHistoryAndLocalRatings() = runBlocking<Unit> {
    val now = System.currentTimeMillis()
    repository.toggleWatchlist("movie|old|2000")
    repository.setRating("movie|dune|2021", 2)
    repository.saveProgress("http://library.test/a.mkv", 10.0, 1000.0)
    repository.saveProgress("http://library.test/b.mkv", 10.0, 1000.0)
    val history = record("http://library.test/a.mkv", 500, now - 3_600_000) + "," +
      record("http://library.test/b.mkv", 500, now + 3_600_000)
    repository.importArchive(archive(history = history), ImportMode.MERGE)

    val data = local()
    assertEquals(setOf("movie|old|2000", "movie|dune|2021"), data.watchlist)
    assertEquals(10.0, data.history.getValue("http://library.test/a.mkv").seconds, 0.0)
    assertEquals(500.0, data.history.getValue("http://library.test/b.mkv").seconds, 0.0)
    assertEquals(2, data.ratings!!.getValue("movie|dune|2021"))
    assertEquals("mac note", data.notes!!.getValue("movie|dune|2021"))
    assertEquals("Favourites", data.collections.single().name)
    assertEquals(1, repository.backupFiles().size)
  }

  @Test
  fun exportRoundTrips() = runBlocking<Unit> {
    repository.importArchive(archive(history = record("http://library.test/a.mkv", 5, 1_000_000)), ImportMode.MERGE)
    val exported = ArchiveReader.read(repository.exportArchive())
    assertEquals(setOf("movie|dune|2021"), exported.personal.watchlist)
    assertEquals(5, exported.personal.identityVersion)
    assertEquals(1_000_000, exported.personal.history.values.single().updated.epochMillis)
    assertEquals(sourceId, exported.sources.single().id)
    assertEquals("en", exported.playerState!!.audioLanguage)
  }

  /** The Mac reads collection ids as UUIDs, so those made here must pass unchanged. */
  @Test
  fun collectionsMadeOnTheTvAreExportedAndReadBack() = runBlocking<Unit> {
    val own = newCollectionId()
    val rules = listOf(SmartRule(SmartField.LANGUAGE, SmartOperator.IS_NOT, "ko"), SmartRule(SmartField.RATING, SmartOperator.AT_LEAST, "7.5"))
    val smart = SmartCollection(newCollectionId(), "Good and not Korean", rules, pinnedToHome = true)
    repository.editPersonal { it.creatingCollection(own, "Rainy evenings", "movie|heat|1995").savingSmartCollection(smart) }
    val exported = repository.exportArchive()

    repository.editPersonal { it.deletingCollection(own).deletingSmartCollection(smart.id) }
    assertTrue(local().collections.isEmpty())
    repository.importArchive(ArchiveReader.read(exported), ImportMode.MERGE)

    val back = local()
    assertEquals(EntertainmentCollection(own, "Rainy evenings", setOf("movie|heat|1995")), back.collections.single())
    assertEquals(own, java.util.UUID.fromString(own).toString().uppercase())
    assertEquals(smart, back.smartCollections!!.first { it.id == smart.id })
  }

  @Test
  fun aCredentialBearingCollectionIdBecomesAUuidAndNothingLeaks() = runBlocking<Unit> {
    val secret = "http://user:hunter2@library.test/list?token=secret#part"
    val text = String(ArchiveReader.write(archive()))
      .replace(Regex("\\{\"id\":\"[^\"]*\",\"name\":\"Favourites\""), "{\"id\":\"$secret\",\"name\":\"Fav $secret\"")
      .replace("mac note", "trailer $secret")
    repository.importArchive(ArchiveReader.read(text.toByteArray()), ImportMode.MERGE)
    repository.setNote("movie|heat|1995", "mine $secret")
    repository.setWatched("movie|heat|1995", true)
    repository.setWatched("movie|heat|1995", true)
    val out = repository.exportArchive().decodeToString().replace("\\/", "/")
    // Credentials never leave the TV. A query in text the user wrote (names, notes) is kept, as on the Mac.
    for (leak in listOf("hunter2", "user:")) assertTrue(leak, leak !in out)
    val exported = ArchiveReader.read(out.toByteArray()).personal
    val id = exported.collections.single().id
    assertEquals(id, java.util.UUID.fromString(id).toString().uppercase())
    assertTrue(secret !in exported.collections.single().id)
    assertEquals("Fav http://library.test/list?token=secret#part", exported.collections.single().name)
    assertEquals(setOf("movie|heat|1995"), exported.watched)
  }

  @Test
  fun exportNeverWritesCredentialsQueriesOrFragments() = runBlocking<Unit> {
    val file = "http://user:hunter2@library.test/media/a.mkv?token=secret#part"
    val id = "file|$file"
    repository.toggleWatchlist(id)
    repository.setRating(id, 4)
    repository.setNote(id, "note")
    repository.setTitleQuality(id, "1080p")
    repository.react(id, Reaction.LIKE)
    repository.react(id, Reaction.NOT_TONIGHT)
    repository.saveProgress(file, 10.0, 100.0)
    val text = repository.exportArchive().decodeToString().replace("\\/", "/")
    for (secret in listOf("hunter2", "user:", "token=secret", "#part")) {
      assertTrue(secret, secret !in text)
    }
    val exported = ArchiveReader.read(text.toByteArray()).personal
    val clean = "file|http://library.test/media/a.mkv"
    assertEquals(setOf(clean), exported.recommendationFeedback!!.liked)
    assertEquals(setOf(clean), exported.recommendationFeedback!!.dismissed.keys)
    assertEquals("1080p", exported.titleQualities!!.getValue(clean))
    assertEquals(setOf("http://library.test/media/a.mkv"), exported.history.keys)
  }

  @Test
  fun theSetupPageDownloadsAReadableBackupWithoutCredentials() = runBlocking<Unit> {
    repository.toggleWatchlist("file|http://user:hunter2@library.test/media/a.mkv?token=secret")
    repository.setToken("tmdb-secret-token")
    val setup = SetupServer(repository.setupActions, { ByteArray(0) }, { "127.0.0.1" }, { 0L })
    try {
      val state = setup.start()
      val request = Request.Builder().url("${state.url}api/export").header("X-Myra-Code", state.code).build()
      val text = OkHttpClient().newCall(request).execute().use { it.body!!.string() }.replace("\\/", "/")
      for (secret in listOf("hunter2", "token=secret", "tmdb-secret-token")) assertTrue(secret, secret !in text)
      assertEquals(
        setOf("file|http://library.test/media/a.mkv"),
        ArchiveReader.read(text.toByteArray()).personal.watchlist,
      )
    } finally {
      setup.stop()
    }
  }

  @Test
  fun homeChoicesPersistExportAndMerge() = runBlocking<Unit> {
    repository.updateHomeCategories { it.settingPinned("anime", true).settingHidden("tv-series", true) }
    repository.updateHomeCategories { it.copy(sectionOrder = listOf("latest", "recent")) }
    val saved = local().homeCategories!!
    assertEquals(setOf("anime"), saved.pinned)
    assertEquals(setOf("tv-series"), saved.hidden)
    val bytes = repository.exportArchive()
    assertEquals(saved, ArchiveReader.read(bytes).personal.homeCategories)

    // Like the Mac, a merge keeps this device's choices and fills them only where it has none.
    repository.updateHomeCategories { HomeCategoryPreferences() }
    repository.importArchive(ArchiveReader.read(bytes), ImportMode.MERGE)
    assertEquals(HomeCategoryPreferences(), local().homeCategories)
    Library().use { other ->
      other.repository.importArchive(ArchiveReader.read(bytes), ImportMode.MERGE)
      assertEquals(saved, PersonalStore(other.db).load().homeCategories)
    }
  }

  @Test
  fun failedBackupLeavesDataUntouched() = runBlocking<Unit> {
    repository.toggleWatchlist("movie|old|2000")
    // A file where the backup folder belongs makes every backup write fail.
    library.backups.writeText("in the way")
    val result = runCatching { repository.importArchive(archive(), ImportMode.REPLACE) }
    assertTrue(result.isFailure)
    assertEquals(setOf("movie|old|2000"), local().watchlist)
    assertTrue(library.db.sources().all().isEmpty())
  }

  @Test
  fun pre5IdsMoveAfterTheScan() = runBlocking<Unit> {
    server.publish("/media/", (1..2).map { "The Bear/Season 1/Old.Name.S01E0$it.mkv" })
    val old = "series|old name|"
    repository.importArchive(
      archive(identityVersion = null, watchlist = "\"$old\"", watched = "\"$old\"", source = server.url("/media/")),
      ImportMode.REPLACE,
    )
    assertNull(local().identityVersion)
    repository.scanNow(sourceId)

    val data = local()
    assertEquals(5, data.identityVersion)
    assertEquals(setOf("series|the bear|"), data.watchlist)
    assertEquals(setOf("series|the bear|"), data.watched)
  }

  @Test(expected = ArchiveException::class)
  fun otherFilesAreRefused() {
    repository.readArchive("{\"hello\":1}".toByteArray())
  }

  private fun preFiveBackups() = repository.backupFiles().filter { it.name.startsWith("personal-pre-5.0-") }

  @Test
  fun pre5MigrationWaitsForCompleteScansOfEverySource() = runBlocking<Unit> {
    server.publish("/media/", listOf("The Bear/Season 1/Old.Name.S01E01.mkv"))
    server.publish("/more/", listOf("Other/Heat.1995.mkv"))
    server.statuses["/more/Other/"] = 404
    val old = "series|old name|"
    repository.importArchive(
      archive(identityVersion = null, watchlist = "\"$old\",\"series|gone|\"", source = server.url("/media/")),
      ImportMode.REPLACE,
    )
    val more = repository.addSource("More", server.url("/more/")).id
    repository.scanNow(sourceId)
    repository.scanNow(more)

    assertNull(local().identityVersion)
    assertEquals(setOf(old, "series|gone|"), local().watchlist)
    assertNull(library.db.sources().get(more)!!.lastCompleteScan)
    assertTrue(preFiveBackups().isEmpty())

    server.statuses.clear()
    repository.scanNow(more)
    assertEquals(5, local().identityVersion)
    // The id with no destination is kept.
    assertEquals(setOf("series|the bear|", "series|gone|"), local().watchlist)
    assertEquals(setOf(old, "series|gone|"), ArchiveReader.read(preFiveBackups().single().readBytes()).personal.watchlist)
  }

  @Test
  fun pre5MigrationBacksUpEvenWhenNothingMoves() = runBlocking<Unit> {
    server.publish("/media/", listOf("Dune.2021.mkv"))
    repository.importArchive(archive(identityVersion = null, source = server.url("/media/")), ImportMode.REPLACE)
    repository.scanNow(sourceId)
    assertEquals(5, local().identityVersion)
    assertEquals(1, preFiveBackups().size)
  }

  @Test
  fun aLaterMergeKeepsThePendingMigration() = runBlocking<Unit> {
    repository.importArchive(archive(identityVersion = null), ImportMode.REPLACE)
    repository.importArchive(archive(identityVersion = 5), ImportMode.MERGE)
    assertNull(local().identityVersion)
  }

  @Test
  fun keepsFiveBackupsOfEachKindAndOneAutomaticPerHour() = runBlocking<Unit> {
    var time = 1_000_000_000_000L
    Library { time }.use { timed ->
      val url = "http://library.test/a \"history\":{}.mkv"
      timed.repository.toggleWatchlist("movie|old|2000")
      timed.repository.setNote("movie|old|2000", "\"history\":{}")
      timed.repository.saveProgress(url, 10.0, 100.0)
      timed.repository.saveProgress("http://library.test/b.mkv", 20.0, 100.0)
      val source = timed.repository.addSource("Empty", server.url("/none/")).id
      fun automatic() = timed.repository.backupFiles().filter { it.name.startsWith("auto-") }

      timed.repository.scanNow(source)
      timed.repository.scanNow(source)
      assertEquals(1, automatic().size)
      val written = ArchiveReader.read(automatic().single().readBytes()).personal
      assertEquals(setOf("movie|old|2000"), written.watchlist)
      assertEquals(20.0, written.history.getValue("http://library.test/b.mkv").seconds, 0.0)
      assertEquals(10.0, written.history.getValue(url).seconds, 0.0)

      repeat(8) {
        time += 3_600_000
        timed.repository.scanNow(source)
        timed.repository.importArchive(archive(source = server.url("/none/")), ImportMode.MERGE)
      }
      assertEquals(5, automatic().size)
      assertEquals(5, timed.repository.backupFiles().count { it.name.startsWith("personal-before-merge-") })
    }
  }

  @Test
  fun thumbsMergePerIdWithThisDeviceWinningAndNothingElseIsRewritten() {
    val local = EntertainmentPersonalData(ratings = mapOf("a" to 5), thumbs = mapOf("a" to "down"))
    val imported = EntertainmentPersonalData(thumbs = mapOf("a" to "love", "b" to "up"), ratings = mapOf("b" to 1))
    val merged = ArchiveService.merge(local, imported)
    assertEquals(mapOf("a" to "down", "b" to "up"), merged.thumbs)
    assertEquals(mapOf("a" to 5, "b" to 1), merged.ratings)
    assertEquals(null, ArchiveService.merge(EntertainmentPersonalData(), EntertainmentPersonalData()).thumbs)
  }

  @Test
  fun aThumbIsStoredExportedAndReadBack() = runBlocking<Unit> {
    repository.setRating("movie|dune|2021", 1)
    repository.setThumb("movie|dune|2021", Thumb.LOVE)
    val data = ArchiveReader.read(repository.exportArchive()).personal
    assertEquals(mapOf("movie|dune|2021" to "love"), data.thumbs)
    assertEquals(setOf("movie|dune|2021"), data.recommendationFeedback!!.liked)
    assertEquals(mapOf("movie|dune|2021" to 1), data.ratings)
    repository.setThumb("movie|dune|2021", null)
    val cleared = ArchiveReader.read(repository.exportArchive()).personal
    assertEquals(null, cleared.thumbs)
    assertEquals(emptySet<String>(), cleared.recommendationFeedback!!.liked)
    assertEquals(Thumb.DOWN, cleared.effectiveThumb("movie|dune|2021"))
  }

  @Test
  fun aMergeNeverTurnsLikesOrStarsIntoThumbs() {
    val local = EntertainmentPersonalData(
      ratings = mapOf("stars" to 5, "low" to 1),
      recommendationFeedback = RecommendationFeedback(liked = setOf("liked")),
    )
    val imported = EntertainmentPersonalData(
      thumbs = mapOf("stars" to "down"),
      recommendationFeedback = RecommendationFeedback(liked = setOf("low"), disliked = setOf("liked")),
    )
    val merged = ArchiveService.merge(local, imported)
    // Only the explicit thumb is stored; it wins over this device's stars.
    assertEquals(mapOf("stars" to "down"), merged.thumbs)
    assertEquals(Thumb.DOWN, merged.effectiveThumb("stars"))
    // The older sets merge by their own rule, and stay fallbacks when read.
    assertEquals(setOf("liked", "low"), merged.recommendationFeedback!!.liked)
    assertEquals(emptySet<String>(), merged.recommendationFeedback!!.disliked)
    assertEquals(Thumb.UP, merged.effectiveThumb("low"))
    assertEquals(local.ratings, merged.ratings)
    assertEquals(null, ArchiveService.merge(local, local).thumbs)
  }

  /** A build without thumbs rewrites every plain personal row and deletes the ones it does not write. */
  @Test
  fun thumbsAreKeptApartFromTheRowsAnOlderBuildRewrites() = runBlocking<Unit> {
    repository.setThumb("movie|dune|2021", Thumb.LOVE)
    val keys = library.db.personal().all().map { it.key }
    assertTrue("extra:thumbs" in keys)
    assertFalse("thumbs" in keys)
    assertTrue("recommendationFeedback" in keys)
  }

  private fun preDiscoveryCopies() =
    repository.backupFiles().filter { it.name.startsWith("personal-pre-discovery-v2-") }

  /** Data as the older build left it, written by a store that takes no copy. */
  private suspend fun olderData() {
    PersonalStore(library.db).save(EntertainmentPersonalData(watchlist = setOf("movie|dune|2021")))
    library.db.history().put(listOf(HistoryEntity("http://library.test/a.mkv", 5.0, 100.0, 1_000)))
  }

  @Test
  fun theDataIsCopiedOnceBeforeTheFirstThumb() = runBlocking<Unit> {
    olderData()
    repository.setRating("movie|dune|2021", 2)
    repository.setThumb("movie|dune|2021", Thumb.LOVE)
    val before = ArchiveReader.read(preDiscoveryCopies().single().readBytes()).personal
    assertEquals(setOf("movie|dune|2021"), before.watchlist)
    assertEquals(mapOf("movie|dune|2021" to 2), before.ratings)
    assertEquals(null, before.thumbs)
  }

  @Test
  fun aPlaybackPositionNeitherWaitsForTheCopyNorTakesIt() = runBlocking<Unit> {
    olderData()
    repository.saveProgress("http://library.test/a.mkv", 90.0, 100.0)
    assertTrue(preDiscoveryCopies().isEmpty())
  }

  @Test
  fun aCopyThatCannotBeWrittenBlocksNoWrite() = runBlocking<Unit> {
    olderData()
    // A file where the backup folder belongs.
    library.backups.deleteRecursively()
    library.backups.writeText("")
    repository.setRating("movie|dune|2021", 2)
    repository.setThumb("movie|dune|2021", Thumb.LOVE)
    val data = repository.personalData.first()
    assertEquals(2, data.ratings!!["movie|dune|2021"])
    assertEquals(Thumb.LOVE, data.effectiveThumb("movie|dune|2021"))
    // Skipped for good: once the folder works again, neither an older write nor a thumb does backup work.
    library.backups.delete()
    repository.toggleWatchlist("movie|dune|2021")
    repository.setThumb("movie|dune|2021", Thumb.UP)
    assertFalse(library.backups.exists())
    assertTrue(library.db.personal().get("extra:discoveryBackup")!!.startsWith("skipped:"))
  }

  @Test
  fun aNewDeviceTakesNoCopyLaterEither() = runBlocking<Unit> {
    repository.toggleWatchlist("movie|dune|2021")
    repository.toggleWatchlist("movie|heat|1995")
    assertTrue(preDiscoveryCopies().isEmpty())
  }

  @Test
  fun aMergeKeepsClearedProgressAwayAndAReplaceBringsItBack() = runBlocking<Unit> {
    server.publish("/m/", listOf("Dune.2021.mkv", "Heat.1995.mkv", "Alien.1979.mkv"))
    repository.scanNow(repository.addSource("M", server.url("/m/")).id)
    val (dune, heat, alien) = listOf("Dune.2021", "Heat.1995", "Alien.1979").map { server.url("/m/$it.mkv") }
    val elsewhere = "http://library.test/Old.2001.mkv"
    val before = System.currentTimeMillis() - 1_000
    val export = archive(history = listOf(record(dune, 100, before), record(heat, 995, before), record(alien, 300, before), record(elsewhere, 100, before)).joinToString(","))
    repository.saveProgress(dune, 100.0, 1000.0)
    repository.clearContinueWatching("movie|dune|2021")

    repository.importArchive(export, ImportMode.MERGE)
    assertEquals("only the cleared title", setOf(heat, alien, elsewhere), local().history.keys)
    repository.clearContinueWatching()
    repository.importArchive(export, ImportMode.MERGE)
    assertEquals("the finished one stays", setOf(heat), local().history.keys)
    // Progress made on the Mac after the clear counts.
    repository.importArchive(archive(history = record(alien, 400, System.currentTimeMillis() + 1_000)), ImportMode.MERGE)
    assertEquals(setOf(heat, alien), local().history.keys)

    repository.importArchive(export, ImportMode.REPLACE)
    assertEquals(setOf(dune, heat, alien, elsewhere), local().history.keys)
    assertEquals(0, repository.continueClearedAt("movie|dune|2021"))
    repository.importArchive(export, ImportMode.MERGE)
    assertEquals(4, local().history.size)
  }

  @Test
  fun smartCollectionsMergeWithoutRegardToTheCaseOfTheirIds() = runBlocking<Unit> {
    val id = "5a1b0000-0000-4000-8000-00000000000a"
    val rules = listOf(SmartRule(SmartField.GENRE, SmartOperator.IS, "Drama"))
    val mine = EntertainmentPersonalData(smartCollections = listOf(SmartCollection(id.uppercase(), "Mine", rules, false)))
    val other = EntertainmentPersonalData(smartCollections = listOf(SmartCollection(id, "Other", rules, false)))
    assertEquals(mine.smartCollections, ArchiveService.merge(mine, other).smartCollections)
    // Two that an earlier build kept side by side get ids of their own, so that the export stays readable.
    PersonalStore(library.db).save(mine.copy(smartCollections = mine.smartCollections!! + other.smartCollections!!))
    val read = ArchiveReader.read(repository.exportArchive()).personal.smartCollections!!
    assertEquals(listOf("Mine", "Other"), read.map { it.name })
    assertEquals(2, read.map { it.id.lowercase() }.toSet().size)
  }
}
