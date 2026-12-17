package com.mehedee.myra.tv.core.home

import com.mehedee.myra.tv.core.DirectoryEntry
import com.mehedee.myra.tv.core.EntryKind
import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.core.MediaFile
import com.mehedee.myra.tv.core.Title
import com.mehedee.myra.tv.core.Version
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogueReplaceTest {
  private fun record(name: String, played: Long? = null): TitleRecord {
    val entry = DirectoryEntry("$name.mkv", "http://nas.invalid/$name.mkv", EntryKind.FILE, 1, null)
    val version = Version(MediaFile("s", "S", "http://nas.invalid/", entry, "$name.mkv"), lastPlayed = played)
    return TitleRecordFactory().record(Title("movie|$name|", name, null, Kind.MOVIE, listOf(version)))
  }

  @Test fun replacesOneRecordInPlace() {
    val index = HomeCatalogueIndex(listOf(record("a"), record("b")))
    val records = index.records
    val played = record("b", 9)
    assertTrue(index.replace(played))
    assertSame(records, index.records)
    assertSame(played, index.record("movie|b|"))
    assertEquals(2, index.count)
    assertFalse(index.replace(record("c")))
  }
}
