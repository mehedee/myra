package com.mehedee.myra.tv.player.vlc

import android.app.Activity
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.result.contract.ActivityResultContract
import com.mehedee.myra.tv.player.PlaybackRequest

const val VLC_PACKAGE = "org.videolan.vlc"

/**
 * The VLC intent API. Verify on device: every extra below, with the VLC version on the TV.
 */
/** Register it when the activity is created, so that a result still arrives after process death. */
class VlcContract : ActivityResultContract<PlaybackRequest, VlcReturn>() {
  override fun createIntent(context: Context, input: PlaybackRequest): Intent =
    Intent(Intent.ACTION_VIEW).apply {
      setPackage(VLC_PACKAGE)
      val uri = Uri.parse(input.url)
      setDataAndType(uri, "video/*")
      if (uri.scheme == ContentResolver.SCHEME_CONTENT) addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
      putExtra("title", input.title) // Verify on device.
      putExtra("position", input.startPositionMs) // Long, ms. Verify on device.
      input.externalSubtitleUrls.firstOrNull()?.let {
        putExtra("subtitles_location", it) // Verify on device with an http URL.
      }
    }

  override fun parseResult(resultCode: Int, intent: Intent?): VlcReturn = VlcReturn(
    positionMs = intent.longExtra("extra_position"), // Verify on device.
    durationMs = intent.longExtra("extra_duration"), // Verify on device.
    success = resultCode == Activity.RESULT_OK,
  )

  @Suppress("DEPRECATION")
  private fun Intent?.longExtra(name: String): Long? = (this?.extras?.get(name) as? Number)?.toLong()
}

fun isVlcInstalled(context: Context): Boolean = try {
  context.packageManager.getPackageInfo(VLC_PACKAGE, 0)
  true
} catch (_: PackageManager.NameNotFoundException) {
  false
}
