package com.mehedee.myra.tv.core.recommend

import com.mehedee.myra.tv.core.AppleDate
import com.mehedee.myra.tv.core.EntertainmentPersonalData
import com.mehedee.myra.tv.core.RecommendationFeedback

/** The viewer's verdict on a title. [value] is what [EntertainmentPersonalData.thumbs] stores. */
enum class Thumb(val value: String) {
  DOWN("down"),
  UP("up"),
  LOVE("love");

  val isPositive: Boolean get() = this != DOWN

  companion object {
    fun of(value: String?): Thumb? = entries.firstOrNull { it.value == value }
  }
}

/**
 * The thumb in effect: an explicit thumb, else the older liked and disliked sets, else the stars
 * (1 and 2 are down, 4 is up, 5 is love). Reading changes nothing, so older data stays as it was.
 */
fun EntertainmentPersonalData.effectiveThumb(titleId: String): Thumb? {
  Thumb.of(thumbs?.get(titleId))?.let { return it }
  if (recommendationFeedback?.liked?.contains(titleId) == true) return Thumb.UP
  if (recommendationFeedback?.disliked?.contains(titleId) == true) return Thumb.DOWN
  return when (ratings?.get(titleId)) {
    1, 2 -> Thumb.DOWN
    4 -> Thumb.UP
    5 -> Thumb.LOVE
    else -> null
  }
}

/** [effectiveThumb] of every title that has one. */
fun EntertainmentPersonalData.effectiveThumbs(): Map<String, Thumb> {
  val ids = LinkedHashSet<String>()
  ids += thumbs.orEmpty().keys
  recommendationFeedback?.let { ids += it.liked; ids += it.disliked }
  ids += ratings.orEmpty().keys
  val result = LinkedHashMap<String, Thumb>()
  for (id in ids) effectiveThumb(id)?.let { result[id] = it }
  return result
}

/**
 * Sets or clears a thumb, and mirrors it into the liked and disliked sets for older apps. After
 * clearing, the stars apply again.
 */
fun EntertainmentPersonalData.settingThumb(titleId: String, thumb: Thumb?): EntertainmentPersonalData {
  val feedback = recommendationFeedback ?: RecommendationFeedback()
  val next = feedback.copy(
    liked = if (thumb?.isPositive == true) feedback.liked + titleId else feedback.liked - titleId,
    disliked = if (thumb == Thumb.DOWN) feedback.disliked + titleId else feedback.disliked - titleId,
  )
  val map = if (thumb == null) thumbs.orEmpty() - titleId else thumbs.orEmpty() + (titleId to thumb.value)
  return copy(
    thumbs = map.ifEmpty { null },
    recommendationFeedback = if (next == feedback) recommendationFeedback else next,
  )
}

/** More Like This, Less Like This, Not Tonight. */
enum class RecommendationReaction { LIKE, DISLIKE, NOT_TONIGHT }

/** Like and dislike are exclusive toggles; "Not tonight" hides a title for one evening. */
fun EntertainmentPersonalData.reacting(
  reaction: RecommendationReaction,
  titleId: String,
  now: Long,
): EntertainmentPersonalData {
  val feedback = recommendationFeedback ?: RecommendationFeedback()
  return when (reaction) {
    RecommendationReaction.LIKE -> settingThumb(titleId, if (titleId in feedback.liked) null else Thumb.UP)
    RecommendationReaction.DISLIKE -> settingThumb(titleId, if (titleId in feedback.disliked) null else Thumb.DOWN)
    RecommendationReaction.NOT_TONIGHT -> {
      val active = feedback.activeDismissals(now)
      val dismissed = feedback.dismissed.filterKeys { it in active } + (titleId to AppleDate.ofEpochMillis(now))
      copy(recommendationFeedback = feedback.copy(dismissed = dismissed))
    }
  }
}

/** Brings back every title hidden with "Not Tonight". */
fun EntertainmentPersonalData.clearingNotTonight(): EntertainmentPersonalData =
  copy(recommendationFeedback = recommendationFeedback?.copy(dismissed = emptyMap()))
