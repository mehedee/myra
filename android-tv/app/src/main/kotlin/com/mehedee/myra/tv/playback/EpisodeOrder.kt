package com.mehedee.myra.tv.playback

import com.mehedee.myra.tv.core.SeriesOutline
import com.mehedee.myra.tv.library.item
import com.mehedee.myra.tv.ui.model.nextForAutoplay

/** The immediate successor inside the season; null at a gap or at the season's end. */
internal fun SeriesOutline.nextInSeason(entry: SeriesOutline.Entry): SeriesOutline.Entry? {
  val season = season(entry.season) ?: return null
  val id = season.entries.map { it.item(null) }.nextForAutoplay(entry.id)?.id ?: return null
  return season.entries.first { it.id == id }
}

/** [nextInSeason], or the first episode of the next season when nothing is missing in between. */
internal fun SeriesOutline.following(entry: SeriesOutline.Entry): SeriesOutline.Entry? {
  val season = season(entry.season) ?: return null
  if (season.entries.lastOrNull()?.id != entry.id) return nextInSeason(entry)
  if (entry.season == 0) return null
  val first = season(entry.season + 1)?.entries?.firstOrNull() ?: return null
  return first.takeIf { !it.isMissing && (it.number <= 1 || it.number == entry.number + 1) }
}

/** [SeriesOutline.nextUp] that stays on the last finished episode instead of skipping a gap. */
internal fun SeriesOutline.continueWith(): SeriesOutline.Entry? {
  val latest = playable.filter { it.played != null }.maxByOrNull { it.played!!.lastPlayed!! }
  return if (latest == null || !latest.isFinished) nextUp else following(latest) ?: latest
}
