package com.mehedee.myra.tv.playback

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.mehedee.myra.tv.core.Trailers

/** Opens a trailer in the YouTube app, else in whatever opens its web page. */
object TrailerLaunch {
  /** False when no app can show it. */
  fun start(context: Context, key: String): Boolean =
    listOfNotNull(Trailers.appUri(key), Trailers.webUrl(key)).any { address ->
      // Trying is the only reliable test: package visibility can hide an app from a query.
      try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(address)))
        true
      } catch (_: ActivityNotFoundException) {
        false
      } catch (_: SecurityException) {
        false
      }
    }
}
