package com.mehedee.myra.tv.player.tracks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NextTracksTest {
  private fun track(kind: TrackKind, language: String?, selected: Boolean = false) =
    PlayerTrack("$kind$language", kind, language, language.orEmpty(), null, null, null, null, false, false, selected)

  private fun audio(vararg languages: String) = languages.mapIndexed { i, l -> track(TrackKind.AUDIO, l, i == 0) }
  private fun subs(vararg languages: String) = languages.map { track(TrackKind.SUBTITLE, it) }
  private val english = PreferredLanguages()

  @Test fun theEnglishRuleNamesEnglishAudioAndSubtitlesWhenThisFileHasThem() {
    val tracks = TrackList(audio("hi", "en"), subs("en"))
    assertEquals("English audio · English subtitles", NextTracks.line(RememberedChoices(), english, tracks))
  }

  @Test fun aFileWithoutEnglishKeepsItsOwnAudioAndShowsNoSubtitles() {
    val tracks = TrackList(audio("ko"), subs("ko"))
    assertEquals("Korean audio · No subtitles", NextTracks.line(RememberedChoices(), english, tracks))
  }

  @Test fun aRememberedPickBeatsTheRule() {
    val remembered = RememberedChoices(
      audio = RememberedTrack(TrackKind.AUDIO, language = "hi"),
      subtitle = RememberedTrack.subtitlesOff(),
    )
    val tracks = TrackList(audio("en", "hi"), subs("en"))
    assertEquals("Hindi audio · No subtitles", NextTracks.line(remembered, english, tracks))
  }

  @Test fun aRememberedSubtitleLanguageIsNamed() {
    val remembered = RememberedChoices(subtitle = RememberedTrack(TrackKind.SUBTITLE, language = "es"))
    assertEquals("English audio · Spanish subtitles", NextTracks.line(remembered, english, TrackList(audio("en"), subs("en"))))
  }

  @Test fun nothingKnownSaysNothing() {
    assertNull(NextTracks.line(RememberedChoices(), english, TrackList.EMPTY))
  }
}
