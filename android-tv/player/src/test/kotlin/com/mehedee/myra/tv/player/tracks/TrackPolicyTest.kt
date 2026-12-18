package com.mehedee.myra.tv.player.tracks

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackPolicyTest {
  private fun audio(
    id: String, language: String?, label: String? = null, mime: String = "audio/ac3", channels: Int = 6,
    default: Boolean = false, commentary: Boolean = false,
  ) = TrackFacts(id, TrackKind.AUDIO, language, label, mime, channels, default = default, commentary = commentary)

  private fun text(
    id: String, language: String?, label: String? = null, mime: String = "application/x-subrip",
    forced: Boolean = false, default: Boolean = false,
  ) = TrackFacts(id, TrackKind.SUBTITLE, language, label, mime, forced = forced, default = default)

  private val english = PreferredLanguages()

  @Test fun dualAudioHindiAndEnglishWithEnglishSubtitlesPlaysEnglishWithSubtitles() {
    val tracks = listOf(
      audio("a0", "hin", default = true), audio("a1", "eng"), text("s0", "eng", "English"), text("s1", "hin"),
    )
    val decision = TrackPolicy.decide(tracks, english)
    assertEquals("a1", decision.audioId)
    assertEquals("s0", decision.subtitleId)
    assertFalse(decision.subtitlesOff)
  }

  @Test fun hindiOnlyAudioKeepsHindiAndStillShowsEnglishSubtitles() {
    val decision = TrackPolicy.decide(listOf(audio("a0", "hin", default = true), text("s0", "en")), english)
    assertNull(decision.audioId) // Nothing to switch to: the file's own track plays.
    assertEquals("s0", decision.subtitleId)
  }

  @Test fun englishAudioWithoutSubtitlesLeavesThemOff() {
    val decision = TrackPolicy.decide(listOf(audio("a0", "eng")), english)
    assertEquals("a0", decision.audioId)
    assertNull(decision.subtitleId)
    assertTrue(decision.subtitlesOff)
  }

  @Test fun subtitlesInOtherLanguagesOnlyAreNotSwitchedOn() {
    val decision = TrackPolicy.decide(listOf(audio("a0", "eng"), text("s0", "hin"), text("s1", "spa")), english)
    assertTrue(decision.subtitlesOff)
  }

  @Test fun anUndeterminedTrackTitledEnglishCountsAsEnglish() {
    val tracks = listOf(
      audio("a0", "und", "Hindi", default = true), audio("a1", "und", "English 5.1"),
      text("s0", "und", "English [SDH]"), text("s1", null, "Movie.2021.hi.srt"),
    )
    val decision = TrackPolicy.decide(tracks, english)
    assertEquals("a1", decision.audioId)
    assertEquals("s0", decision.subtitleId)
  }

  @Test fun anEnTagInAMovieNameIsNotEnglish() {
    assertFalse(Languages.labelNames("A Man en Route", "en"))
    assertTrue(Languages.labelNames("Movie.2021.eng.srt", "en"))
    assertTrue(Languages.labelNames("English (Forced)", "en"))
    assertTrue(Languages.labelNames("eng", "en"))
  }

  @Test fun threeLetterAndRegionTagsMatch() {
    assertEquals("en", Languages.normalise("eng"))
    assertEquals("en", Languages.normalise("en-US"))
    assertEquals("en", Languages.normalise("en_GB"))
    assertEquals("fr", Languages.normalise("fre"))
    assertEquals("hi", Languages.normalise("hin"))
    assertNull(Languages.normalise("und"))
    assertNull(Languages.normalise(""))
    assertNull(Languages.normalise(null))
  }

  @Test fun aForcedEnglishTrackIsPassedOverForAFullOne() {
    val tracks = listOf(text("s0", "eng", "Forced", forced = true), text("s1", "eng", "Full"))
    assertEquals("s1", TrackPolicy.decide(tracks, english).subtitleId)
  }

  @Test fun aForcedEnglishTrackIsUsedWhenItIsTheOnlyEnglishOne() {
    val tracks = listOf(text("s0", "eng", "Forced", forced = true), text("s1", "hin"))
    assertEquals("s0", TrackPolicy.decide(tracks, english).subtitleId)
  }

  @Test fun aCommentaryIsNotTheEnglishAudioWhenAFeatureTrackExists() {
    val tracks = listOf(
      audio("a0", "eng", "Director's commentary", commentary = true, channels = 2),
      audio("a1", "eng", channels = 6),
    )
    assertEquals("a1", TrackPolicy.decide(tracks, english).audioId)
  }

  @Test fun theEnglishTrackWithMostChannelsWinsWithoutADefault() {
    val tracks = listOf(audio("a0", "eng", channels = 2), audio("a1", "eng", channels = 6))
    assertEquals("a1", TrackPolicy.decide(tracks, english).audioId)
  }

  @Test fun originalAudioUsesTheTitleLanguageThenTheFile() {
    val original = PreferredLanguages(audio = null)
    val tracks = listOf(audio("a0", "eng"), audio("a1", "hin"))
    assertEquals("a1", TrackPolicy.decide(tracks, original, originalLanguage = "hi").audioId)
    assertNull(TrackPolicy.decide(tracks, original).audioId)
  }

  @Test fun subtitlesPreferenceOffTurnsThemOffEvenWhenEnglishExists() {
    val decision = TrackPolicy.decide(listOf(text("s0", "eng")), PreferredLanguages(subtitles = null))
    assertTrue(decision.subtitlesOff)
  }

  @Test fun anotherPreferredLanguageIsUsed() {
    val hindi = PreferredLanguages(audio = "hi", subtitles = "hi")
    val tracks = listOf(audio("a0", "eng"), audio("a1", "hin"), text("s0", "eng"), text("s1", "hin"))
    val decision = TrackPolicy.decide(tracks, hindi)
    assertEquals("a1", decision.audioId)
    assertEquals("s1", decision.subtitleId)
  }

  // Remembered choices

  @Test fun aRememberedAudioChoiceBeatsTheDefaultInAnotherFileWithOtherTrackNumbers() {
    val remembered = RememberedChoices(audio = RememberedTrack(TrackKind.AUDIO, language = "hi", codec = "Dolby Digital", channels = 6))
    val nextEpisode = listOf(audio("a0", "eng"), audio("a1", "hin", mime = "audio/ac3"), audio("a2", "hin", mime = "audio/mp4a-latm", channels = 2))
    assertEquals("a1", TrackPolicy.decide(nextEpisode, english, remembered).audioId)
  }

  @Test fun matchingUsesTheTitleThenCodecAsTieBreakers() {
    val remembered = RememberedTrack(TrackKind.AUDIO, language = "en", label = "Director's commentary", codec = "AAC", channels = 2)
    val candidates = listOf(
      audio("a0", "eng", "Main", mime = "audio/ac3"),
      audio("a1", "eng", "Director's Commentary", mime = "audio/mp4a-latm", channels = 2),
      audio("a2", "eng", null, mime = "audio/mp4a-latm", channels = 2),
    )
    assertEquals("a1", TrackMatcher.match(remembered, candidates)?.id)
    // Without a title to compare, the codec decides, then the channel count.
    assertEquals("a1", TrackMatcher.match(remembered.copy(label = null), candidates)?.id)
    assertEquals("a2", TrackMatcher.match(remembered.copy(label = null), candidates.filter { it.id != "a1" })?.id)
  }

  @Test fun aRememberedLanguageThatTheNextFileLacksFallsBackToTheDefaults() {
    val remembered = RememberedChoices(audio = RememberedTrack(TrackKind.AUDIO, language = "ko"))
    val tracks = listOf(audio("a0", "hin"), audio("a1", "eng"))
    assertEquals("a1", TrackPolicy.decide(tracks, english, remembered).audioId)
  }

  @Test fun subtitlesOffIsRememberedAndBeatsEnglishSubtitles() {
    val remembered = RememberedChoices(subtitle = RememberedTrack.subtitlesOff())
    val decision = TrackPolicy.decide(listOf(audio("a0", "eng"), text("s0", "eng")), english, remembered)
    assertTrue(decision.subtitlesOff)
    assertNull(decision.subtitleId)
  }

  @Test fun aRememberedSubtitleTrackIsMatchedByLanguageAndForcedFlagAcrossFiles() {
    val remembered = RememberedChoices(subtitle = RememberedTrack(TrackKind.SUBTITLE, language = "es", forced = false))
    val tracks = listOf(text("s0", "eng"), text("s1", "spa", forced = true), text("s2", "spa"))
    assertEquals("s2", TrackPolicy.decide(tracks, english, remembered).subtitleId)
  }

  @Test fun rememberedChoicesApplyToLaterEpisodesOfTheSession() {
    val saved = mutableListOf<RememberedTrack>()
    val choices = TrackChoices(save = { saved += it })
    choices.remember(RememberedTrack(TrackKind.AUDIO, language = "hi"))
    choices.remember(RememberedTrack.subtitlesOff())
    val episodeTwo = listOf(audio("a0", "eng"), audio("a1", "hin"), text("s0", "eng"))
    val decision = TrackPolicy.decide(episodeTwo, english, choices.current)
    assertEquals("a1", decision.audioId)
    assertTrue(decision.subtitlesOff)
    assertEquals(2, saved.size)
  }

  @Test fun anUndeterminedRememberedTrackMatchesOnlyUndeterminedTracks() {
    val remembered = RememberedTrack(TrackKind.AUDIO, language = null, label = "Descriptive")
    val candidates = listOf(audio("a0", "eng"), audio("a1", "und", "Descriptive"), audio("a2", null, "Other"))
    assertEquals("a1", TrackMatcher.match(remembered, candidates)?.id)
  }

  // File names

  @Test fun sidecarLanguageComesFromTheEndOfTheName() {
    assertEquals("en", Languages.fromFileName("Movie.2021.en"))
    assertEquals("en", Languages.fromFileName("2_English"))
    assertEquals("en", Languages.fromFileName("Movie.eng.forced"))
    assertEquals("hi", Languages.fromFileName("Movie.Hindi"))
    assertEquals("bn", Languages.fromFileName("Movie.Bangla"))
    assertEquals("en", Languages.fromFileName("Movie.English.HI"))
    assertEquals("hi", Languages.fromFileName("Movie.hi"))
    assertNull(Languages.fromFileName("Her"))
    assertNull(Languages.fromFileName("Dune.2021.1080p.BluRay.x264"))
  }

  // The list for the quick menu

  @Test fun theTrackListNamesLanguageCodecChannelsAndFlags() {
    val list = TrackModel.build(
      listOf(
        TrackFacts("a0", TrackKind.AUDIO, "eng", null, "audio/eac3", 6, default = true, selected = true),
        TrackFacts("a1", TrackKind.AUDIO, "hin", "Hindi 2.0", "audio/mp4a-latm", 2),
        TrackFacts("s0", TrackKind.SUBTITLE, "eng", "English", "application/x-subrip", forced = true, selected = true),
        TrackFacts("s1", TrackKind.SUBTITLE, "und", null, "application/pgs"),
      ),
      subtitlesEnabled = true,
      locale = Locale.ENGLISH,
    )
    val english = list.audio[0]
    assertEquals("English", english.languageName)
    assertEquals("Dolby Digital Plus", english.codec)
    assertEquals("5.1", english.channelLayout)
    assertEquals(6, english.channels)
    assertTrue(english.default && english.selected)
    assertEquals("English · Dolby Digital Plus · 5.1", english.summary)
    assertEquals("Hindi 2.0 · Hindi · AAC · Stereo", list.audio[1].summary)
    val forced = list.subtitles[0]
    assertTrue(forced.forced && forced.selected)
    assertEquals("English · SRT · Forced", forced.summary)
    assertEquals("Unknown", list.subtitles[1].languageName)
    assertEquals("PGS", list.subtitles[1].codec)
    assertFalse(list.subtitlesOff)
  }

  @Test fun disabledSubtitlesShowNoSelectedRow() {
    val list = TrackModel.build(
      listOf(TrackFacts("s0", TrackKind.SUBTITLE, "eng", null, "application/x-subrip", selected = true)),
      subtitlesEnabled = false,
    )
    assertTrue(list.subtitlesOff)
    assertFalse(list.subtitles.single().selected)
  }

  @Test fun anUntaggedTrackTitledEnglishStoresEnglishAsItsLanguage() {
    val list = TrackModel.build(listOf(audio("a0", "und", "English 5.1"), audio("a1", null, "Hindi"), audio("a2", "und", "Commentary")), true)
    assertEquals(listOf("en", "hi", null), list.audio.map { it.language })
    assertEquals("English", list.audio[0].languageName)
    // Two languages in one title are ambiguous, so none is claimed.
    assertNull(TrackModel.build(listOf(audio("a3", null, "English and Hindi")), true).audio[0].language)
  }

  @Test fun theNextEpisodeKeepsTheEnglishChoiceWhateverTheTagging() {
    val picked = TrackModel.build(listOf(audio("a0", "und", "English 5.1")), true).audio[0]
    val remembered = RememberedTrack.of(picked)
    assertEquals("en", remembered.language)
    // The next episode tags its English track properly, and the Hindi one first.
    val next = listOf(audio("b0", "hin", default = true), audio("b1", "eng"))
    assertEquals("b1", TrackMatcher.match(remembered, next)!!.id)
    // And an untagged "English" track in a later file still matches the stored language.
    val untagged = listOf(audio("c0", "hin"), audio("c1", null, "English [Dolby]"))
    assertEquals("c1", TrackMatcher.match(remembered, untagged)!!.id)
    // The badge languages of the player see English for the untagged row.
    assertEquals(listOf("en"), TrackModel.build(untagged.drop(1), true).audio.mapNotNull { it.language })
  }
}
