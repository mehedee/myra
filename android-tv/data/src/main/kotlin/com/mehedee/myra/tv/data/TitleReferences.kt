package com.mehedee.myra.tv.data

import com.mehedee.myra.tv.core.EntertainmentPersonalData
import com.mehedee.myra.tv.core.RecommendationFeedback

private fun Set<String>.moved(from: String, to: String) = if (from in this) this - from + to else this

/**
 * Carries every personal fact stored against one title from its old grouping ID to the new one.
 * Where both IDs hold a note, the two are kept together. Port of `moveTitleReferences`.
 */
internal fun EntertainmentPersonalData.moveTitle(from: String, to: String): EntertainmentPersonalData {
  if (from == to) return this
  fun <V> Map<String, V>.moved(): Map<String, V>? {
    val value = this[from] ?: return this
    val next = this - from
    return if (to in next) next else next + (to to value)
  }
  val movedNotes = notes?.let { map ->
    val note = map[from] ?: return@let map
    val existing = map[to]
    map - from + (to to if (existing.isNullOrEmpty()) note else "$existing\n\n$note")
  }
  val feedback = recommendationFeedback?.let {
    val date = it.dismissed[from]
    RecommendationFeedback(
      it.liked.moved(from, to),
      it.disliked.moved(from, to),
      if (date == null) it.dismissed else it.dismissed - from + (to to date),
    )
  }
  return copy(
    watchlist = watchlist.moved(from, to),
    watched = watched.moved(from, to),
    followed = followed.moved(from, to),
    collections = collections.map { it.copy(titleIDs = it.titleIDs.moved(from, to)) },
    titleQualities = titleQualities?.moved(),
    thumbs = thumbs?.moved(),
    recommendationFeedback = feedback,
    ratings = ratings?.moved()?.takeIf { it.isNotEmpty() },
    notes = movedNotes?.takeIf { it.isNotEmpty() },
  )
}
