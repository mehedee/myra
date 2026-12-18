package com.mehedee.myra.tv.player.vlc

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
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
 *
 * VLC is started with a plain startActivity in a task of its own. With startActivityForResult Android
 * puts VLC's singleTask player in Myra's task, and VLC on a TV then relaunches its player in a second
 * task. The first one's onStop stops the shared playback service, and the film dies. VLC sends no
 * result then, so Myra reads the progress from VLC's media session (see [VlcSnapshot]).
 */
object VlcIntents {
  const val FLAGS = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK

  /** [explicit] names VLC's player screen; otherwise the intent names the package only. */
  fun create(input: PlaybackRequest, explicit: Boolean): Intent = Intent(Intent.ACTION_VIEW).apply {
    if (explicit) component = ComponentName(VLC_PACKAGE, VLC_PLAYER_ACTIVITY) else setPackage(VLC_PACKAGE)
    val uri = Uri.parse(input.url)
    setDataAndType(uri, "video/*")
    addFlags(FLAGS)
    if (uri.scheme == ContentResolver.SCHEME_CONTENT) addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    // An episode carries its line: VLC reports this title, and the series title alone fits every episode.
    putExtra("title", VlcMatch.display(input.title, input.subtitle)) // Verify on device.
    putExtra("position", input.startPositionMs) // Long, ms: VLC 3.7 reads it.
    putExtra("from_start", input.startPositionMs <= 0)
    // VLC's intent has no language extras (VideoPlayerActivity reads title, position, from_start and
    // subtitles_location only), so the preferred language can only choose which sidecar it is given.
    ExternalSubtitle.inLanguage(input.externalSubtitleUrls, input.preferredSubtitleLanguage)?.let {
      putExtra("subtitles_location", it) // Verify on device with an http URL.
    }
  }

  /** An older or newer VLC without the player screen still gets the film through its start screen. */
  fun create(context: Context, input: PlaybackRequest, packageOnly: Boolean = false): Intent =
    create(input, explicit = !packageOnly && canOpen(context))

  private fun canOpen(context: Context): Boolean = try {
    @Suppress("DEPRECATION")
    context.packageManager.getActivityInfo(ComponentName(VLC_PACKAGE, VLC_PLAYER_ACTIVITY), 0).exported
  } catch (_: PackageManager.NameNotFoundException) {
    false
  }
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

  /** Opens VLC in its own task: the player screen first, then VLC's start screen. */
  fun start(context: Context, request: PlaybackRequest): Boolean = start(
    direct = { context.startActivity(VlcIntents.create(context, request, packageOnly = false)) },
    packageOnly = { context.startActivity(VlcIntents.create(context, request, packageOnly = true)) },
  )

  private fun refused(error: RuntimeException) = error is ActivityNotFoundException || error is SecurityException
}
