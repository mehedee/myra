package com.mehedee.myra.tv.playback

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TrailerLaunchTest {
  private val tried = ArrayList<String>()

  /** A device where only addresses starting with one of [schemes] find an app. */
  private fun device(vararg schemes: String): Context =
    object : ContextWrapper(ApplicationProvider.getApplicationContext()) {
      override fun startActivity(intent: Intent) {
        assertEquals(Intent.ACTION_VIEW, intent.action)
        tried.add(intent.dataString!!)
        if (schemes.none { intent.dataString!!.startsWith("$it:") }) throw ActivityNotFoundException()
      }
    }

  @Test fun theYouTubeAppComesFirst() {
    assertTrue(TrailerLaunch.start(device("vnd.youtube", "https"), "abcdefghijk"))
    assertEquals(listOf("vnd.youtube:abcdefghijk"), tried)
  }

  @Test fun aBrowserStandsIn() {
    assertTrue(TrailerLaunch.start(device("https"), "abcdefghijk"))
    assertEquals(listOf("vnd.youtube:abcdefghijk", "https://www.youtube.com/watch?v=abcdefghijk"), tried)
  }

  @Test fun noAppIsReported() {
    assertFalse(TrailerLaunch.start(device(), "abcdefghijk"))
  }

  @Test fun aBadKeyNeverLeavesTheApp() {
    assertFalse(TrailerLaunch.start(device("vnd.youtube", "https"), "abc&autoplay=1"))
    assertTrue(tried.isEmpty())
  }
}
