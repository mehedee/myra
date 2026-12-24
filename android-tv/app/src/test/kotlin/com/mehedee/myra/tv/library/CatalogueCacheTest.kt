package com.mehedee.myra.tv.library

import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.core.Title
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogueCacheTest {
  private val folder: File = Files.createTempDirectory("cache").toFile()
  private val file = File(folder, "catalogue.cache")
  private val libraries = mapOf("s1" to "Hindi")

  private fun catalogue(): Catalogue {
    val builder = Catalogue.Builder(null, libraries)
    builder.add(movie("Winter Harbour"))
    builder.add(movie("Summer Road", "2019"))
    builder.add(
      Title(
        "series|night desk|", "Night Desk", null, Kind.SERIES,
        (1..3).map { version("TV/Night Desk/Season 1/Night.Desk.S01E0$it.mkv", 1, it) },
      )
    )
    return builder.build()
  }

  private val stamp = CatalogueCache.Stamp(41, libraries, mapOf("s1" to "Living room\u0000http://nas.invalid/media/"))

  @Test fun aSavedCatalogueComesBackWithRecordsSearchSeasonsAndStamp() {
    val saved = catalogue()
    assertTrue(CatalogueCache(file, 7).write(saved, stamp))
    val loaded = CatalogueCache(file, 7).read()!!
    assertEquals(saved.index.records, loaded.catalogue.index.records)
    assertEquals(saved.seasons, loaded.catalogue.seasons)
    assertEquals(libraries, loaded.catalogue.libraries)
    assertEquals(stamp, loaded.stamp)
    assertEquals(listOf("movie|winter harbour|2020"), loaded.catalogue.search!!.search("winter harbor").ids)
    assertEquals(listOf("series|night desk|"), loaded.catalogue.search!!.search("night desk").ids)
  }

  @Test fun noFileMeansNothingSaved() {
    assertNull(CatalogueCache(file, 7).read())
  }

  @Test fun anotherAppVersionIgnoresTheFile() {
    CatalogueCache(file, 7).write(catalogue(), stamp)
    assertNull(CatalogueCache(file, 8).read())
    assertNotNull(CatalogueCache(file, 7).read())
  }

  @Test fun aRebuiltApkOfTheSameVersionIgnoresTheFile() {
    CatalogueCache(file, 7, "abc1234").write(catalogue(), stamp)
    assertNull("another commit may derive records differently", CatalogueCache(file, 7, "abc1235").read())
    assertNull(CatalogueCache(file, 7).read())
    assertNotNull(CatalogueCache(file, 7, "abc1234").read())
  }

  @Test fun aFileInTheLayoutOfTheBuildsBeforeWorldTitlesIsIgnored() {
    CatalogueCache(file, 7).write(catalogue(), stamp)
    val bytes = file.readBytes()
    // The layout number follows the magic number. Fast-start-only builds wrote 1,
    // and the builds before smart collections wrote 2.
    assertEquals(3, bytes[7].toInt())
    bytes[7] = 2
    file.writeBytes(bytes)
    assertNull(CatalogueCache(file, 7).read())
  }

  @Test fun aFileFromBeforeTheLanguageAndYearRulesChangedIsIgnored() {
    CatalogueCache(file, 7).write(catalogue(), stamp)
    val bytes = file.readBytes()
    // The derivation number follows the magic, layout and app version numbers. 1 was the build before
    // World followed the resolved language, dual audio was judged per release and years were corrected.
    // 2 was the build before records carried audio languages, from file names or from the played tracks.
    // 3 was the build before records carried what Discovery v2 compares.
    // 4 was the build before a film without a language took it from its source.
    assertEquals(5, bytes[15].toInt())
    bytes[15] = 4
    file.writeBytes(bytes)
    assertNull(CatalogueCache(file, 7).read())
  }

  @Test fun aFileCutShortIsIgnored() {
    CatalogueCache(file, 7).write(catalogue(), stamp)
    val bytes = file.readBytes()
    for (length in listOf(0, 3, 11, bytes.size / 2, bytes.size - 9, bytes.size - 1)) {
      file.writeBytes(bytes.copyOf(length))
      assertNull("cut at $length", CatalogueCache(file, 7).read())
    }
  }

  @Test fun aFlippedByteIsIgnored() {
    CatalogueCache(file, 7).write(catalogue(), stamp)
    val bytes = file.readBytes()
    // Anywhere past the header: the checksum, or a length that no longer fits, rejects it.
    for (at in listOf(40, bytes.size / 3, bytes.size / 2, bytes.size - 12, bytes.size - 3)) {
      val copy = bytes.copyOf()
      copy[at] = (copy[at].toInt() xor 0x55).toByte()
      file.writeBytes(copy)
      assertNull("flipped at $at", CatalogueCache(file, 7).read())
    }
  }

  @Test fun extraBytesAfterTheEndAreIgnored() {
    CatalogueCache(file, 7).write(catalogue(), stamp)
    file.appendBytes(byteArrayOf(1, 2, 3))
    assertNull(CatalogueCache(file, 7).read())
  }

  @Test fun garbageAndEmptyFilesAreIgnored() {
    file.writeBytes(ByteArray(0))
    assertNull(CatalogueCache(file, 7).read())
    file.writeBytes(ByteArray(5_000) { (it * 31).toByte() })
    assertNull(CatalogueCache(file, 7).read())
    file.writeText("{\"not\":\"a catalogue\"}")
    assertNull(CatalogueCache(file, 7).read())
  }

  @Test fun aCatalogueWithoutSearchKeysIsNotSaved() {
    val saved = catalogue()
    saved.releaseSearch()
    assertFalse(CatalogueCache(file, 7).write(saved, stamp))
    assertFalse(file.exists())
  }

  @Test fun aNewSaveReplacesTheOldAndLeavesNoTemporaryFile() {
    val cache = CatalogueCache(file, 7)
    cache.write(catalogue(), stamp)
    cache.write(catalogue(), stamp.copy(generation = 42))
    assertEquals(42, cache.read()!!.stamp.generation)
    assertEquals(listOf("catalogue.cache"), folder.list()!!.toList())
  }

  @Test fun anUnwritableFolderFailsQuietly() {
    val blocked = File(folder, "missing/catalogue.cache")
    assertFalse(CatalogueCache(blocked, 7).write(catalogue(), stamp))
  }
}
