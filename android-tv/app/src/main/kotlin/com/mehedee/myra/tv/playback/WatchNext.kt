package com.mehedee.myra.tv.playback

import android.net.Uri
import com.mehedee.myra.tv.core.EntertainmentPersonalData
import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.core.SeriesOutline
import com.mehedee.myra.tv.core.Title
import com.mehedee.myra.tv.player.PlaybackResult
import com.mehedee.myra.tv.player.watchnext.WatchNextEntry
import com.mehedee.myra.tv.player.watchnext.WatchNextType

/** What to do with a title's one row in "Continue watching". The content id is the title id. */
internal sealed interface WatchNextAction {
  data class Publish(val entry: WatchNextEntry) : WatchNextAction
  data class Remove(val contentId: String) : WatchNextAction
}

/** Null leaves the row as it is. [title] is read after the result was saved. */
internal fun watchNextAction(
  title: Title,
  result: PlaybackResult,
  personal: EntertainmentPersonalData,
  today: String,
  now: Long,
): WatchNextAction? {
  if (!result.completed && result.positionMs < 5_000) return null
  val outline = if (title.kind == Kind.SERIES) SeriesOutline(title, today) else null
  fun publish(
    type: WatchNextType,
    url: String,
    entry: SeriesOutline.Entry?,
    positionMs: Long,
    durationMs: Long,
  ) = WatchNextAction.Publish(
    WatchNextEntry(
      contentId = title.id,
      type = type,
      title = title.displayName,
      intentUri = Uri.parse(DeepLinks.play(title.id, url)),
      // Folder art is a LAN address, which the launcher may not be able to load.
      posterUri = title.metadata?.posterUrl?.let(Uri::parse),
      episodeTitle = entry?.name,
      seasonNumber = entry?.season,
      episodeNumber = entry?.number,
      lastPositionMs = positionMs,
      durationMs = durationMs,
      lastEngagementMs = now,
    )
  )
  if (!result.completed) {
    return publish(
      WatchNextType.CONTINUE, result.url, outline?.entryContaining(result.url), result.positionMs, result.durationMs,
    )
  }
  val next = outline?.neighbour(result.url, 1) ?: return WatchNextAction.Remove(title.id)
  val started = next.played?.takeIf(Releases::resumable)
  val version = started ?: Releases.choose(next.versions, title.id, personal) ?: return WatchNextAction.Remove(title.id)
  return publish(
    if (started == null) WatchNextType.NEXT else WatchNextType.CONTINUE, version.id, next,
    started?.let { (it.progressSeconds * 1000).toLong() } ?: 0,
    started?.let { (it.duration * 1000).toLong() } ?: 0,
  )
}
