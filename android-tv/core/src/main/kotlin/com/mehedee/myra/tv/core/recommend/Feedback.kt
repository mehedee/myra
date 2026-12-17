package com.mehedee.myra.tv.core.recommend

import com.mehedee.myra.tv.core.AppleDate
import com.mehedee.myra.tv.core.EntertainmentPersonalData
import com.mehedee.myra.tv.core.RecommendationFeedback

/** More Like This, Less Like This, Not Tonight. */
enum class RecommendationReaction { LIKE, DISLIKE, NOT_TONIGHT }

/** Like and dislike are exclusive toggles; "Not tonight" hides a title for one evening. */
fun EntertainmentPersonalData.reacting(
  reaction: RecommendationReaction,
  titleId: String,
  now: Long,
): EntertainmentPersonalData {
  val feedback = recommendationFeedback ?: RecommendationFeedback()
  fun Set<String>.toggle(value: String) = if (value in this) this - value else this + value
  val result =
    when (reaction) {
      RecommendationReaction.LIKE ->
        feedback.copy(liked = feedback.liked.toggle(titleId), disliked = feedback.disliked - titleId)
      RecommendationReaction.DISLIKE ->
        feedback.copy(disliked = feedback.disliked.toggle(titleId), liked = feedback.liked - titleId)
      RecommendationReaction.NOT_TONIGHT -> {
        val active = feedback.activeDismissals(now)
        feedback.copy(dismissed = feedback.dismissed.filterKeys { it in active } + (titleId to AppleDate.ofEpochMillis(now)))
      }
    }
  return copy(recommendationFeedback = result)
}

/** Brings back every title hidden with "Not Tonight". */
fun EntertainmentPersonalData.clearingNotTonight(): EntertainmentPersonalData =
  copy(recommendationFeedback = recommendationFeedback?.copy(dismissed = emptyMap()))
