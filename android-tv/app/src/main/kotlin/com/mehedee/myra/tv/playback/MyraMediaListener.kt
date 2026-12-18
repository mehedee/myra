package com.mehedee.myra.tv.playback

import android.service.notification.NotificationListenerService
import com.mehedee.myra.tv.MyraApplication

/**
 * Holds the notification access that lets Myra read VLC's media session, and so the position VLC
 * reached. It reads no notification. Android starts it again after the process died, and then
 * Myra follows VLC again when a VLC run is pending.
 */
class MyraMediaListener : NotificationListenerService() {
  override fun onListenerConnected() {
    (application as? MyraApplication)?.resumeVlcTracking()
  }

  /** Access was revoked or the listener unbound: callbacks stop, and the position freezes. */
  override fun onListenerDisconnected() {
    (application as? MyraApplication)?.revokeVlcTracking()
  }
}
