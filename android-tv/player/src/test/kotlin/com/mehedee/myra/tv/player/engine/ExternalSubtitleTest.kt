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
}
