package com.mehedee.myra.tv.playback

import android.content.Context
import androidx.compose.runtime.staticCompositionLocalOf
import com.mehedee.myra.tv.player.PlaybackRequest
import com.mehedee.myra.tv.player.vlc.VlcSnapshot

/** What is needed to save VLC's result, even when Android stopped Myra while VLC played. */
internal data class PendingVlc(
  val titleId: String,
  val url: String,
  val startPositionMs: Long,
  val durationHintMs: Long,
  /** The playback session that launched VLC. */
  val session: Long,
  /** The title shown to VLC, to match its media session. */
  val title: String = "",
  /** SystemClock.elapsedRealtime at the launch. */
  val launchedAt: Long = 0,
  /** The episode line of the item (null for a film), which tells episodes of one series apart. */
  val subtitle: String? = null,
  /** VLC's last reported position. Null without notification access or before VLC reports one. */
  val snapshot: VlcSnapshot? = null,
)

internal interface PendingVlcStore {
  fun save(pending: PendingVlc)
  /** Keeps VLC's latest position with the pending item, for a Myra process that VLC outlives. */
  fun saveSnapshot(snapshot: VlcSnapshot?)
  fun peek(): PendingVlc?
  fun clear()
}

internal class MemoryVlcStore : PendingVlcStore {
  private var held: PendingVlc? = null
  override fun save(pending: PendingVlc) {
    held = pending
  }
  override fun saveSnapshot(snapshot: VlcSnapshot?) {
    held = held?.copy(snapshot = snapshot)
  }
  override fun peek() = held
  override fun clear() {
    held = null
  }
}

/** Survives the process and a lost saved state. Writes are synchronous: VLC starts right after. */
internal class PreferencesVlcStore(context: Context) : PendingVlcStore {
  private val store = context.getSharedPreferences("myra-vlc", Context.MODE_PRIVATE)

  override fun save(pending: PendingVlc) {
    store.edit().putString("title", pending.titleId).putString("url", pending.url)
      .putLong("start", pending.startPositionMs).putLong("hint", pending.durationHintMs)
      .putLong("session", pending.session).putString("name", pending.title).putLong("launched", pending.launchedAt)
      .putString("episode", pending.subtitle)
      .apply { writeSnapshot(pending.snapshot) }.commit()
  }

  private fun android.content.SharedPreferences.Editor.writeSnapshot(snapshot: VlcSnapshot?) {
    if (snapshot == null) {
      remove("snap.at")
      return
    }
    putLong("snap.pos", snapshot.positionMs).putLong("snap.dur", snapshot.durationMs).putBoolean("snap.playing", snapshot.playing)
      .putLong("snap.played", snapshot.playedMs).putFloat("snap.speed", snapshot.speed).putLong("snap.at", snapshot.updatedAt)
  }

  override fun saveSnapshot(snapshot: VlcSnapshot?) {
    if (store.getString("url", null) == null) return
    store.edit().apply { writeSnapshot(snapshot) }.commit()
  }

  override fun peek(): PendingVlc? {
    val title = store.getString("title", null) ?: return null
    val url = store.getString("url", null) ?: return null
    val snapshot = if (store.contains("snap.at")) VlcSnapshot(
      store.getLong("snap.pos", 0), store.getLong("snap.dur", 0), store.getBoolean("snap.playing", false),
      store.getFloat("snap.speed", 1f), store.getLong("snap.at", 0), store.getLong("snap.played", 0),
    ) else null
    return PendingVlc(
      title, url, store.getLong("start", 0), store.getLong("hint", 0), store.getLong("session", 0),
      store.getString("name", "") ?: "", store.getLong("launched", 0), store.getString("episode", null), snapshot,
    )
  }

  override fun clear() {
    store.edit().clear().commit()
  }
}

/** Starts VLC in a task of its own; false when VLC refused. VLC sends no result. */
internal val LocalVlcStarter = staticCompositionLocalOf<(PlaybackRequest) -> Boolean> { { false } }
