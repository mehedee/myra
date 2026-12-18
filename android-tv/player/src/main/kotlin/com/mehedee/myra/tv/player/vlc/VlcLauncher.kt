package com.mehedee.myra.tv.player.vlc

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.result.contract.ActivityResultContract
import com.mehedee.myra.tv.player.PlaybackRequest
import com.mehedee.myra.tv.player.engine.ExternalSubtitle

const val VLC_PACKAGE = "org.videolan.vlc"

/**
 * VLC's player screen. Myra opens it directly: through VLC's start screen, VLC 3.7 on the TV
 * relaunched its player twice and both loads of a film from an HTTP server failed with "cannot
 * seek", while the same film opened here played.
 */
const val VLC_PLAYER_ACTIVITY = "org.videolan.vlc.gui.video.VideoPlayerActivity"

/**
 * The VLC intent API. Verify on device: every extra below, with the VLC version on the TV.
 */
/** Register it when the activity is created, so that a result still arrives after process death. */
class VlcContract : ActivityResultContract<PlaybackRequest, VlcReturn>() {
  /** Set for the retry after the explicit player screen refused: the intent then names the package only. */
  @Volatile var packageOnly = false

  override fun createIntent(context: Context, input: PlaybackRequest): Intent =
    Intent(Intent.ACTION_VIEW).apply {
      val player = ComponentName(VLC_PACKAGE, VLC_PLAYER_ACTIVITY)
      // An older or newer VLC without that screen still gets the film through its start screen.
      if (!packageOnly && canOpen(context, player)) component = player else setPackage(VLC_PACKAGE)
      val uri = Uri.parse(input.url)
      setDataAndType(uri, "video/*")
      if (uri.scheme == ContentResolver.SCHEME_CONTENT) addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
      putExtra("title", input.title) // Verify on device.
      putExtra("position", input.startPositionMs) // Long, ms: VLC 3.7 reads it.
      putExtra("from_start", input.startPositionMs <= 0)
      // VLC's intent has no language extras (VideoPlayerActivity reads title, position, from_start and
      // subtitles_location only), so the preferred language can only choose which sidecar it is given.
      ExternalSubtitle.inLanguage(input.externalSubtitleUrls, input.preferredSubtitleLanguage)?.let {
        putExtra("subtitles_location", it) // Verify on device with an http URL.
      }
    }

  override fun parseResult(resultCode: Int, intent: Intent?): VlcReturn = VlcReturn(
    positionMs = intent.longExtra("extra_position"), // Verify on device.
    durationMs = intent.longExtra("extra_duration"), // Verify on device.
    success = resultCode == Activity.RESULT_OK,
    resultCode = resultCode,
  )

  private fun canOpen(context: Context, player: ComponentName): Boolean = try {
    @Suppress("DEPRECATION")
    context.packageManager.getActivityInfo(player, 0).exported
  } catch (_: PackageManager.NameNotFoundException) {
    false
  }

  @Suppress("DEPRECATION")
  private fun Intent?.longExtra(name: String): Long? = (this?.extras?.get(name) as? Number)?.toLong()
}

fun isVlcInstalled(context: Context): Boolean = try {
  context.packageManager.getPackageInfo(VLC_PACKAGE, 0)
  true
} catch (_: PackageManager.NameNotFoundException) {
  false
}

/** Starts VLC with its player screen, and once more with the package-only intent when that is refused. */
object VlcLaunch {
  /** [direct] starts the explicit screen; [packageOnly] starts the same film through VLC's start screen. */
  fun start(direct: () -> Unit, packageOnly: () -> Unit): Boolean {
    try {
      direct()
      return true
    } catch (error: RuntimeException) {
      if (!refused(error)) throw error
    }
    return try {
      packageOnly()
      true
    } catch (error: RuntimeException) {
      if (!refused(error)) throw error
      false
    }
  }

  private fun refused(error: RuntimeException) = error is ActivityNotFoundException || error is SecurityException
}
