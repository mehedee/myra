package com.mehedee.myra.tv.player.watchnext

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.tvprovider.media.tv.TvContractCompat
import androidx.tvprovider.media.tv.WatchNextProgram
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class WatchNextType { CONTINUE, NEXT }

data class WatchNextEntry(
  /** The caller's stable key. One row exists for each key. */
  val contentId: String,
  val type: WatchNextType,
  val title: String,
  /** For example `myra://play?id=...`. The app handles it. */
  val intentUri: Uri,
  val posterUri: Uri? = null,
  val episodeTitle: String? = null,
  val seasonNumber: Int? = null,
  val episodeNumber: Int? = null,
  val lastPositionMs: Long = 0,
  val durationMs: Long = 0,
  val lastEngagementMs: Long = System.currentTimeMillis(),
) {
  val isEpisode: Boolean get() = episodeNumber != null
}

/** Writes Myra's rows in the Google TV "Continue watching" row. Failures are logged, not thrown. */
@SuppressLint("RestrictedApi")
class WatchNextPublisher(context: Context) {
  private val resolver = context.applicationContext.contentResolver

  /** Adds the row, or updates it. Returns false when the TV provider refuses. */
  suspend fun publish(entry: WatchNextEntry): Boolean = guarded {
    val existing = find(entry.contentId)
    val values = program(entry).toContentValues()
    // A row the user removed stays hidden on update, so replace it after new playback.
    val visible = existing.firstOrNull { it.isBrowsable }
    existing.filter { it.id != visible?.id }.forEach { delete(it.id) }
    if (visible != null) {
      resolver.update(TvContractCompat.buildWatchNextProgramUri(visible.id), values, null, null) > 0
    } else {
      resolver.insert(TvContractCompat.WatchNextPrograms.CONTENT_URI, values) != null
    }
  }

  suspend fun remove(contentId: String): Boolean = guarded {
    find(contentId).forEach { delete(it.id) }
    true
  }

  private suspend fun guarded(block: () -> Boolean): Boolean = lock.withLock {
    withContext(Dispatchers.IO) {
      try {
        block()
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (error: Exception) {
        Log.w("MyraWatchNext", "Watch Next update failed", error)
        false
      }
    }
  }

  private fun delete(id: Long) {
    resolver.delete(TvContractCompat.buildWatchNextProgramUri(id), null, null)
  }

  /** The provider rejects a selection from apps, so filter the rows here. It returns only our rows. */
  private fun find(contentId: String): List<WatchNextProgram> {
    val found = mutableListOf<WatchNextProgram>()
    resolver.query(TvContractCompat.WatchNextPrograms.CONTENT_URI, WatchNextProgram.PROJECTION, null, null, null)
      ?.use { cursor ->
        while (cursor.moveToNext()) {
          val program = WatchNextProgram.fromCursor(cursor)
          if (program.internalProviderId == contentId) found += program
        }
      }
    return found
  }

  private fun program(entry: WatchNextEntry): WatchNextProgram {
    val builder = WatchNextProgram.Builder()
    builder.setType(
      if (entry.isEpisode) TvContractCompat.PreviewPrograms.TYPE_TV_EPISODE
      else TvContractCompat.PreviewPrograms.TYPE_MOVIE,
    )
    builder.setWatchNextType(
      when (entry.type) {
        WatchNextType.CONTINUE -> TvContractCompat.WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE
        WatchNextType.NEXT -> TvContractCompat.WatchNextPrograms.WATCH_NEXT_TYPE_NEXT
      },
    )
    builder.setLastEngagementTimeUtcMillis(entry.lastEngagementMs)
    builder.setTitle(entry.title)
    builder.setIntentUri(entry.intentUri)
    builder.setInternalProviderId(entry.contentId)
    entry.posterUri?.let { builder.setPosterArtUri(it) }
    entry.episodeTitle?.let { builder.setEpisodeTitle(it) }
    entry.seasonNumber?.let { builder.setSeasonNumber(it) }
    entry.episodeNumber?.let { builder.setEpisodeNumber(it) }
    if (entry.durationMs > 0) {
      builder.setDurationMillis(entry.durationMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
      builder.setLastPlaybackPositionMillis(entry.lastPositionMs.coerceIn(0, entry.durationMs).toInt())
    }
    return builder.build()
  }

  private companion object {
    val lock = Mutex()
  }
}
