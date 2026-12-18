package com.mehedee.myra.tv.player.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExternalSubtitleTest {
  @Test fun readsNameAndFormat() {
    val url = "http://172.16.50.14/Movies/Dune%20(2021)+x.en.SRT?k=1"
    assertEquals("Dune (2021)+x.en.SRT", ExternalSubtitle.name(url))
    assertEquals("application/x-subrip", ExternalSubtitle.mimeType(url))
    assertEquals("text/x-ssa", ExternalSubtitle.mimeType("http://h/a.ass"))
    assertNull(ExternalSubtitle.mimeType("http://h/a.sub"))
  }

  @Test fun readsTheLanguageFromTheEndOfTheName() {
    assertEquals("en", ExternalSubtitle.language("http://h/Dune%20(2021).en.srt"))
    assertEquals("en", ExternalSubtitle.language("http://h/Subs/2_English.srt"))
    assertEquals("hi", ExternalSubtitle.language("http://h/Dune.2021.Hindi.srt"))
    assertEquals("en", ExternalSubtitle.language("http://h/Dune.2021.eng.forced.srt"))
    assertNull(ExternalSubtitle.language("http://h/Dune.2021.srt"))
    assertNull(ExternalSubtitle.language("http://h/Her.srt"))
  }

  @Test fun vlcIsGivenOnlyASidecarInThePreferredLanguage() {
    val urls = listOf("http://h/Dune.hi.srt", "http://h/Dune.en.srt", "http://h/Dune.srt")
    assertEquals("http://h/Dune.en.srt", ExternalSubtitle.inLanguage(urls, "en"))
    assertEquals("http://h/Dune.en.srt", ExternalSubtitle.inLanguage(urls, "eng"))
    assertEquals("http://h/Dune.hi.srt", ExternalSubtitle.inLanguage(urls, "hi"))
    // None in the language, or subtitles off: VLC gets none, not a guess.
    assertNull(ExternalSubtitle.inLanguage(urls, "fr"))
    assertNull(ExternalSubtitle.inLanguage(urls, null))
    assertNull(ExternalSubtitle.inLanguage(listOf("http://h/Dune.srt"), "en"))
  }
}
