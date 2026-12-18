package com.mehedee.myra.tv.core.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioLanguagesTest {
  private fun names(vararg n: String) = AudioLanguageParser.fromNames(n.toList())
  private fun label(code: String) = TitleFacetDerivation.languageLabel(code)

  @Test fun aSingleLanguageNameHasNoBadge() {
    val result = names("Movies", "Film.2020.English.1080p.mkv")
    assertEquals(AudioLanguages.NONE, result)
    assertNull(AudioLanguageParser.badge(result, ::label))
  }

  @Test fun aTitleWithALanguageWordIsNotMultiAudio() {
    assertEquals(AudioLanguages.NONE, names("The English Patient 1996 1080p.mkv"))
  }

  @Test fun twoNamedLanguagesReadInOrderOfAppearance() {
    val result = names("Film (2025) [Dual Audio][Hindi 5.1+English 5.1] 1080p.mkv")
    assertEquals(listOf("hi", "en"), result.audio)
    assertEquals("Hindi · English", AudioLanguageParser.badge(result, ::label))
  }

  @Test fun theOriginalLanguageComesFirst() {
    val result = AudioLanguageParser.fromNames(listOf("Film [Hindi 5.1 & English 5.1].mkv"), original = "en")
    assertEquals(listOf("en", "hi"), result.audio)
    assertEquals("English · Hindi", AudioLanguageParser.badge(result, ::label))
  }

  @Test fun threeOrMoreReadAsFirstPlusCount() {
    val result = AudioLanguageParser.fromNames(listOf("Film [Multi Audio][Hindi+English+Tamil+Telugu].mkv"), original = "en")
    assertEquals(listOf("en", "hi", "ta", "te"), result.audio)
    assertEquals("English + 3", AudioLanguageParser.badge(result, ::label))
  }

  @Test fun dualAudioWithoutLanguagesSaysDualAudio() {
    val result = names("Film [Dual Audio] 1080p.mkv")
    assertTrue(result.multiUnnamed)
    assertTrue(result.hasMultipleAudio)
    assertEquals("Dual audio", AudioLanguageParser.badge(result, ::label))
  }

  @Test fun englishSubsAreSubtitlesNotAudio() {
    val result = names("Film [Dual Audio][Hindi+English] ESubs 1080p.mkv")
    assertEquals(listOf("hi", "en"), result.audio)
    assertEquals(listOf("en"), result.subtitles)
    val named = names("Film [Hindi+Tamil] English Subs.mkv")
    assertEquals(listOf("hi", "ta"), named.audio)
    assertEquals(listOf("en"), named.subtitles)
  }

  @Test fun storedTracksReplaceTheNames() {
    val release = version("Films/Film [Dual Audio].mkv")
    val tracks = ReleaseTracks(listOf("hi", "en", "en"), listOf("en", "bn"))
    val result = AudioLanguageParser.forRelease(release, "en") { tracks }
    assertEquals(listOf("en", "hi"), result.audio)
    assertEquals(listOf("en", "bn"), result.subtitles)
    assertFalse(result.multiUnnamed)
  }

  @Test fun theRecordCarriesTheBestReleasesLanguages() {
    val dual = version("Hindi Movies/Film.2025.[Hindi+English].720p.mkv")
    val single = version("Hindi Movies/Film.2025.1080p.mkv")
    val record = TitleRecordFactory().record(title("Film", versions = listOf(dual, single), metadata = metadata("Film", language = "en")))
    // The 1080p release ranks first, and its name names one language only.
    assertEquals(AudioLanguages.NONE, record.languages)
    val both = TitleRecordFactory().record(title("Film", versions = listOf(dual), metadata = metadata("Film", language = "en")))
    assertEquals(listOf("en", "hi"), both.languages.audio)
  }

  @Test fun theEnglishRuleSelectsEnglishAudioAndSubtitles() {
    val both = AudioLanguages(listOf("hi", "en"), listOf("bn", "en"))
    assertEquals(AudioLanguageParser.PlayPlan("en", "en"), AudioLanguageParser.plays(both))
    val noEnglish = AudioLanguages(listOf("ko", "hi"), listOf("bn"))
    assertEquals(AudioLanguageParser.PlayPlan("ko", null), AudioLanguageParser.plays(noEnglish))
    assertEquals(AudioLanguageParser.PlayPlan("hi", "en"), AudioLanguageParser.plays(both, preferEnglishAudio = false))
    assertEquals(AudioLanguageParser.PlayPlan(null, null), AudioLanguageParser.plays(AudioLanguages.NONE))
  }
}
