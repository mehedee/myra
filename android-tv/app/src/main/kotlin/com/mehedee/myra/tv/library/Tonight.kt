package com.mehedee.myra.tv.library

import com.mehedee.myra.tv.core.EntertainmentPersonalData
import com.mehedee.myra.tv.core.home.HomeShelves
import com.mehedee.myra.tv.core.home.TitleRecord
import com.mehedee.myra.tv.core.recommend.Discovery
import com.mehedee.myra.tv.core.recommend.MyraRecommendation
import com.mehedee.myra.tv.core.recommend.MyraViewingContext
import com.mehedee.myra.tv.core.recommend.TonightPlan
import com.mehedee.myra.tv.core.recommend.TonightPlanner

/** The titles for the Tonight line, best first. A minute later only [plan] runs again. */
internal class RankedTonight(
  private val resume: TitleRecord?,
  private val ranked: List<MyraRecommendation>,
  val now: Long,
  val finishBy: Long?,
) {
  fun plan(now: Long, finishBy: Long?): TonightPlan = TonightPlanner.plan(resume, ranked, now, finishBy)

  /** The evening went on so far that nothing of this fits any more, or its finish time has passed. */
  fun isOver(plan: TonightPlan, finishBy: Long?): Boolean =
    this.finishBy != finishBy || plan.blocks.isEmpty() && plan.now - now >= TonightPlanner.STEP * 60_000L
}

/**
 * Ranks for the line. [unfinished] holds the minutes left of what is half watched, the latest first; the first of
 * them that may stand on the line starts it. World titles, titles that exist only in 3D, titles without a running
 * time, and everything seen or turned down in any release stay out.
 */
internal fun rankTonight(
  records: List<TitleRecord>, shelves: HomeShelves, personal: EntertainmentPersonalData, context: MyraViewingContext,
  unfinished: Map<String, Int>, record: (String) -> TitleRecord?, finishBy: Long?,
  checkCancelled: () -> Unit = {},
): RankedTonight {
  val discovery = Discovery(records, personal, context.now, zone = context.zone, checkCancelled = checkCancelled)
  val out = discovery.excludedFilms()
  val turnedDown = discovery.turnedDownFilms()
  val resume = unfinished.entries.firstNotNullOfOrNull { (id, minutes) ->
    record(id)?.takeIf { !it.isWorld && !it.isOnly3D && !discovery.isExcluded(it) && Discovery.filmKey(it) !in turnedDown }
      ?.let { it.copy(minutesNeeded = minutes.coerceAtLeast(1), resumePlayed = it.resumePlayed ?: context.now) }
  }
  val suggestible = shelves.suggestible.mapTo(HashSet()) { it.id }
  val first = resume?.let(Discovery::filmKey)
  val ranked = TonightPlanner.fitting(records, personal, context, finishBy, checkCancelled) {
    val film = Discovery.filmKey(it)
    it.id in suggestible && it.minutesNeeded != null && (film == null || film !in out && film != first)
  }
  return RankedTonight(resume, ranked, context.now, finishBy)
}
