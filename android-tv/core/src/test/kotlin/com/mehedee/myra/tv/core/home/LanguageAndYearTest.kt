package com.mehedee.myra.tv.core.home

import com.mehedee.myra.tv.core.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LanguageAndYearTest {
  private val dual =
    "The Fantastic Four First Steps (2025) 1080p BluRay x265 HEVC MSubs [Dual Audio][Hindi 5.1+English 5.1] -mkvC.mkv"
  private val dualFolder = "English Movies (1080p)/(2025) 1080p/The Fantastic Four-First Steps (2025) 1080p [Dual Audio]"

  private fun language(title: com.mehedee.myra.tv.core.Title) = TitleFacetDerivation.traits(title).language

  @Test fun aDualAudioHindiTagIsNotTheLanguageWhenTmdbHasNone() {
    val t = title("The Fantastic Four", file = dual, folder = dualFolder, source = "Hindi")
    assertNull(language(t))
  }

  @Test fun tmdbLanguageWinsOverADualAudioHindiName() {
    val t = title("Avengers Endgame", file = dual, folder = dualFolder, source = "Hindi", metadata = metadata("Avengers Endgame", "en"))
    assertEquals("en", language(t))
  }

  @Test fun anEnglishFolderSurvivesADualAudioName() {
    val t = title("Animals", file = "Animals 2025 720p [Dual Audio] Hindi English.mkv", folder = "English Movies (1080p)/(2025) 1080p")
    assertEquals("en", language(t))
  }

  @Test fun aHindiTagInAPlainFileNameStillCounts() {
    assertEquals("hi", language(title("Dhurandhar", file = "Dhurandhar.2025.Hindi.1080p.mkv")))
    assertEquals("hi", language(title("Lagaan", source = "Hindi")))
  }

  @Test fun multiAudioNames() {
    for (name in listOf("x [Dual Audio]", "x.Dual-Audio.mkv", "x Multi Audio", "x Hindi+English", "x [Hindi 5.1+English 5.1]", "x Tamil Telugu Hindi")) {
      assertTrue(name, TitleFacetDerivation.isMultiAudio(name))
    }
    for (name in listOf("x Hindi 1080p", "English Movies (1080p)", "Dual.Survival.2020.mkv", "The Dual 2022")) {
      assertFalse(name, TitleFacetDerivation.isMultiAudio(name))
    }
  }

  @Test fun theWorldMaskKeepsUsingLibraryAndTmdbOnly() {
    // An English film in the Hindi library stays World; one in an English library with a Hindi dub does not.
    assertTrue(WorldLanguage.isWorld(listOf(SourceLibraries.HINDI), "en"))
    assertFalse(WorldLanguage.isWorld(listOf("English 1080p"), "en"))
  }

  @Test fun aDualAudioReleaseDoesNotTakeAwayAnotherReleasesFolderLanguage() {
    val hindi = version("Lagaan.2001.1080p.mkv", source = "Hindi")
    val dual = version("Movies/Lagaan [Dual Audio]/Lagaan 2001 [Dual Audio] Hindi English.mkv")
    assertEquals("hi", language(title("Lagaan", versions = listOf(hindi, dual))))
    assertEquals("hi", language(title("Lagaan", versions = listOf(dual, hindi))))
    // With only the dual-audio release the old answer stays.
    assertNull(language(title("Lagaan", versions = listOf(dual))))
  }

  @Test fun theFileNameFallbackSkipsOnlyTheDualAudioRelease() {
    val dual = version("Lagaan 2001 [Dual Audio] Tamil Hindi.mkv")
    val plain = version("Lagaan.2001.Hindi.1080p.mkv")
    assertEquals("hi", language(title("Lagaan", versions = listOf(dual, plain))))
  }

  private val factory = TitleRecordFactory()

  @Test fun worldFollowsTheResolvedLanguageNotOnlyTmdb() {
    // No TMDB and no World library, but the file name says Hindi: the Language filter shows Hindi, so World does too.
    val named = factory.record(title("Dhurandhar", file = "Dhurandhar.2025.Hindi.1080p.mkv", source = "Library"))
    assertEquals("hi", named.traits.language)
    assertTrue(named.isWorld)
    assertEquals(listOf(WorldLanguage.HINDI), WorldLanguage.fromMask(named.worldMask))
    // TMDB first: the same file name with an English TMDB language is not World.
    val english = factory.record(
      title("Dhurandhar", file = "Dhurandhar.2025.Hindi.1080p.mkv", metadata = metadata("Dhurandhar", "en")),
    )
    assertEquals("en", english.traits.language)
    assertFalse(english.isWorld)
  }

  @Test fun aDualAudioHindiTagInAPlainLibraryIsNotWorld() {
    val record = factory.record(title("The Fantastic Four", file = dual, folder = "Movies/The Fantastic Four [Dual Audio]"))
    assertFalse(record.isWorld)
    assertNull(record.traits.language)
  }

  @Test fun aWorldLibraryStaysWorldEvenWhenTmdbSaysEnglish() {
    val record = factory.record(title("Avengers", source = "Hindi", metadata = metadata("Avengers", "en")))
    assertEquals("en", record.traits.language)
    assertTrue(record.isWorld)
  }

  @Test fun tmdbHindiInAPlainLibraryIsWorldAndTheFilterAgrees() {
    val record = factory.record(title("Dangal", metadata = metadata("Dangal", "hi")))
    assertTrue(record.isWorld)
    assertEquals("Hindi", TitleFacetDerivation.languageLabel(record.traits.language!!))
  }

  private fun years(title: com.mehedee.myra.tv.core.Title) = TitleFacetDerivation.traits(title).years

  @Test fun bladeRunnerShowsItsReleaseYear() {
    assertEquals(listOf("2017"), years(title("Blade Runner", year = "2049", file = "Blade Runner 2049 (2017) 1080p.mkv")))
    assertEquals(listOf("2017"), years(title("Blade Runner", year = "2049", file = "Blade Runner 2049 2017 1080p.mkv")))
    assertEquals(listOf("2017"), years(title("Blade Runner", year = "2049", file = "Blade Runner 2049 1080p.mkv", metadata = metadata("Blade Runner 2049", release = "2017-10-04"))))
    assertEquals(emptyList<String>(), years(title("Blade Runner", year = "2049", file = "Blade Runner 2049.mkv")))
  }

  @Test fun aYearThatIsPartOfTheTitleLosesToTheBracketedOne() {
    assertEquals("2009", years(title("2012 (2009)", file = "2012 (2009) 1080p.mkv")).first())
    assertEquals("2019", years(title("1917 (2019)", file = "1917 (2019) 720p.mkv")).first())
    assertEquals("2017", years(title("Blade Runner 2010", year = "2010", file = "Blade Runner 2010 (2017).mkv")).first())
  }

  @Test fun theYearFolderIsUsedWhenTheFileNameHasNone() {
    assertEquals(listOf("2017"), years(title("Blade Runner", year = "2049", file = "Blade Runner 2049.mkv", folder = "English Movies (1080p)/(2017) 1080p")))
  }

  @Test fun seriesKeepTheirOwnYear() {
    assertEquals("2008", years(title("Breaking Bad", Kind.SERIES, year = "2008", file = "Breaking.Bad.S01E01.mkv")).first())
  }

  @Test fun lookupPutsTheNumberBackInTheName() {
    val bladeRunner = title("Blade Runner", year = "2049", file = "Blade Runner 2049 (2017) 1080p.mkv")
    assertEquals("Blade Runner 2049" to "2017", TitleYears.lookup(bladeRunner))
    assertEquals("Blade Runner 2049" to "2017", TitleYears.lookup(title("Blade Runner", year = "2049", file = "Blade Runner 2049 2017 1080p.mkv")))
    assertEquals("Blade Runner 2049" to null, TitleYears.lookup(title("Blade Runner", year = "2049", file = "Blade Runner 2049 1080p.mkv")))
    assertEquals("Dune" to "2021", TitleYears.lookup(title("Dune", year = "2021", file = "Dune.2021.1080p.mkv")))
    assertEquals("1917" to "2019", TitleYears.lookup(title("1917 (2019)", file = "1917 (2019) 720p.mkv")))
  }

  @Test fun displayNameKeepsATitleNumber() {
    assertEquals("Blade Runner 2049", title("Blade Runner", year = "2049").displayName)
    assertEquals("Dune", title("Dune", year = "2021").displayName)
  }

  @Test fun futureYearsAreRejected() {
    assertNull(TitleYears.valid("2049", now = 2026))
    assertEquals("2027", TitleYears.valid("2027", now = 2026))
    assertNull(TitleYears.valid("2028", now = 2026))
  }
}
