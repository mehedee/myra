package com.mehedee.myra.tv.core.recommend

import com.mehedee.myra.tv.core.EntertainmentPersonalData
import com.mehedee.myra.tv.core.home.TitleRecord
import java.time.DayOfWeek
import java.time.ZoneId
import kotlin.random.Random

/**
 * "Pick for Me": one suggestion at a time from a ranked list. "Suggest Another" never repeats a
 * title until every match has been shown once. Immutable: each action returns the next session.
 */
data class PickSession(
  /** Where the picks come from, shown to the viewer, for example "your Watchlist". */
  val scope: String,
  val picks: List<MyraRecommendation>,
  val index: Int = 0,
  /** True after the list wrapped round, so the view can say that every match was shown. */
  val hasWrapped: Boolean = false,
) {
  val current: MyraRecommendation? get() = picks.getOrNull(index)
  val canSuggestAnother: Boolean get() = picks.size > 1

  fun suggestAnother(): PickSession =
    when {
      picks.size <= 1 -> this
      index + 1 >= picks.size -> copy(index = 0, hasWrapped = true)
      else -> copy(index = index + 1)
    }

  /** Drops the current title for this evening and moves to the next one. */
  fun dismissCurrent(): PickSession {
    if (index !in picks.indices) return this
    val rest = picks.filterIndexed { i, _ -> i != index }
    return if (index >= rest.size) {
      copy(picks = rest, index = 0, hasWrapped = rest.isNotEmpty())
    } else {
      copy(picks = rest)
    }
  }

  companion object {
    const val LIMIT = 120

    /** Ranks [records] for now. [random] varies the order between sessions. */
    fun begin(
      records: Iterable<TitleRecord>,
      personal: EntertainmentPersonalData,
      scope: String,
      now: Long,
      zone: ZoneId = ZoneId.systemDefault(),
      mood: MyraMood? = null,
      random: Random = Random.Default,
      weekend: Set<DayOfWeek> = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY),
    ): PickSession {
      val context = MyraViewingContext.of(personal, now, zone, mood, random.nextLong(), weekend)
      return PickSession(scope, MyraRecommender.recommend(records, personal, context, LIMIT))
    }
  }
}
