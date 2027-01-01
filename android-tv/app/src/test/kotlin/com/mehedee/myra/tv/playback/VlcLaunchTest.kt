package com.mehedee.myra.tv.playback

import android.app.Application
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.mehedee.myra.tv.player.PlaybackRequest
import com.mehedee.myra.tv.player.vlc.VLC_PACKAGE
import com.mehedee.myra.tv.player.vlc.VLC_PLAYER_ACTIVITY
import com.mehedee.myra.tv.player.vlc.VlcIntents
import com.mehedee.myra.tv.player.vlc.VlcLaunch
import com.mehedee.myra.tv.player.vlc.VlcSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(application = android.app.Application::class)
class VlcLaunchTest {
  private val request = PlaybackRequest(
    url = "http://tv.local/Dune.mkv", title = "Dune", startPositionMs = 90_000,
    externalSubtitleUrls = listOf("http://tv.local/Dune.srt", "http://tv.local/Dune.en.srt"),
  )

  @Test fun theExplicitIntentOpensVlcsPlayerInANewTaskWithoutAResult() {
    val intent = VlcIntents.create(request.copy(preferredSubtitleLanguage = "en"), explicit = true)
    assertEquals(Intent.ACTION_VIEW, intent.action)
    assertEquals(VLC_PACKAGE, intent.component!!.packageName)
    assertEquals(VLC_PLAYER_ACTIVITY, intent.component!!.className)
    assertEquals("http://tv.local/Dune.mkv", intent.dataString)
    assertEquals("video/*", intent.type)
    val both = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
    assertEquals(both, intent.flags and both)
    assertEquals("Dune", intent.getStringExtra("title"))
    assertEquals(90_000L, intent.extras!!.get("position"))
    assertTrue(intent.extras!!.get("position") is Long)
    assertFalse(intent.getBooleanExtra("from_start", true))
    assertEquals("http://tv.local/Dune.en.srt", intent.getStringExtra("subtitles_location"))
  }

  @Test fun thePackageOnlyIntentKeepsTheFlagsAndExtras() {
    val intent = VlcIntents.create(request.copy(startPositionMs = 0, externalSubtitleUrls = emptyList()), explicit = false)
    assertNull(intent.component)
    assertEquals(VLC_PACKAGE, intent.`package`)
    val both = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
    assertEquals(both, intent.flags and both)
    assertTrue(intent.getBooleanExtra("from_start", false))
    assertEquals(0L, intent.extras!!.get("position"))
    assertFalse(intent.hasExtra("subtitles_location"))
  }

  @Test fun aContentUriGetsReadPermission() {
    val intent = VlcIntents.create(request.copy(url = "content://media/1"), explicit = true)
    assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
  }

  @Test fun startsWithAPlainStartActivityNotForAResult() {
    val context = ApplicationProvider.getApplicationContext<Application>()
    assertTrue(VlcLaunch.start(context, request))
    val started = shadowOf(context).nextStartedActivityForResult
    assertNotNull(started)
    // -1 is a plain startActivity: no result is asked, so VLC does not join Myra's task.
    assertEquals(-1, started.requestCode)
    assertEquals("Dune", started.intent.getStringExtra("title"))
  }

  @Test fun theNotificationAccessCommandNamesTheListener() {
    val context = ApplicationProvider.getApplicationContext<Application>()
    assertEquals(
      "adb shell cmd notification allow_listener com.mehedee.myra.tv.sony/com.mehedee.myra.tv.playback.MyraMediaListener",
      VlcAccess.adbCommand(context),
    )
    assertFalse(VlcAccess.isGranted(context))
  }

  @Test fun thePendingRunAndItsSnapshotSurviveAProcessRestart() {
    val context = ApplicationProvider.getApplicationContext<Application>()
    val first = PreferencesVlcStore(context)
    first.save(PendingVlc("movie|dune|2021", request.url, 90_000, 6_000_000, 7, "Dune", 5_000))
    first.saveSnapshot(VlcSnapshot(120_000, 6_000_000, playing = true, speed = 1.5f, updatedAt = 8_000))
    // A new store object reads the same file, as a restarted process does.
    val pending = PreferencesVlcStore(context).peek()!!
    assertEquals("Dune", pending.title)
    assertEquals(5_000L, pending.launchedAt)
    assertEquals(VlcSnapshot(120_000, 6_000_000, true, 1.5f, 8_000), pending.snapshot)
    first.clear()
    assertNull(PreferencesVlcStore(context).peek())
    // A snapshot with nothing pending is dropped.
    first.saveSnapshot(VlcSnapshot(1, 2, false))
    assertNull(PreferencesVlcStore(context).peek())
  }
}
