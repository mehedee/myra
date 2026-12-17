package com.mehedee.myra.tv.player.vlc

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.mehedee.myra.tv.player.PlaybackRequest
import com.mehedee.myra.tv.player.PlaybackResult

const val VLC_PACKAGE = "org.videolan.vlc"

/**
 * The VLC intent API. Verify on device: every extra below, with the VLC version on the TV.
 */
internal class VlcContract : ActivityResultContract<PlaybackRequest, VlcReturn>() {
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

/** The external player path. Create it with [rememberVlcLauncher]. */
class VlcLauncher internal constructor(
  private val context: Context,
  private val launcher: ActivityResultLauncher<PlaybackRequest>,
  private val remember: (PlaybackRequest) -> Unit,
) {
  val isInstalled: Boolean get() = isVlcInstalled(context)

  /** Returns false when VLC is missing or refuses the intent. The result callback then never runs. */
  fun launch(request: PlaybackRequest): Boolean {
    if (!isInstalled) return false
    remember(request)
    return try {
      launcher.launch(request)
      true
    } catch (_: ActivityNotFoundException) {
      false
    }
  }
}

/** The pending item is saved, so the result still arrives if Android stops Myra while VLC plays. */
@Composable
fun rememberVlcLauncher(onResult: (PlaybackResult) -> Unit): VlcLauncher {
  val context = LocalContext.current
  val callback by rememberUpdatedState(onResult)
  var url by rememberSaveable { mutableStateOf("") }
  var start by rememberSaveable { mutableLongStateOf(0) }
  var hint by rememberSaveable { mutableLongStateOf(0) }
  val launcher = rememberLauncherForActivityResult(VlcContract()) { returned ->
    callback(VlcResults.toResult(url, start, hint, returned))
  }
  return remember(context, launcher) {
    VlcLauncher(context, launcher) {
      url = it.url
      start = it.startPositionMs
      hint = it.durationHintMs ?: 0
    }
  }
}
