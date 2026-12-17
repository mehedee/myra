package com.mehedee.myra.tv.playback

import android.content.Context
import androidx.compose.runtime.staticCompositionLocalOf
import com.mehedee.myra.tv.player.PlaybackRequest

/** What is needed to save VLC's result, even when Android stopped Myra while VLC played. */
internal data class PendingVlc(
  val titleId: String,
  val url: String,
  val startPositionMs: Long,
  val durationHintMs: Long,
  /** The playback session that launched VLC. */
  val session: Long,
)

internal interface PendingVlcStore {
  fun save(pending: PendingVlc)
  fun peek(): PendingVlc?
  fun clear()
}

internal class MemoryVlcStore : PendingVlcStore {
  private var held: PendingVlc? = null
  override fun save(pending: PendingVlc) {
    held = pending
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
      .putLong("session", pending.session).commit()
  }

  override fun peek(): PendingVlc? {
    val title = store.getString("title", null) ?: return null
    val url = store.getString("url", null) ?: return null
    return PendingVlc(title, url, store.getLong("start", 0), store.getLong("hint", 0), store.getLong("session", 0))
  }

  override fun clear() {
    store.edit().clear().commit()
  }
}

/** Starts VLC through the activity's result launcher; false when VLC refused. */
internal val LocalVlcStarter = staticCompositionLocalOf<(PlaybackRequest) -> Boolean> { { false } }
