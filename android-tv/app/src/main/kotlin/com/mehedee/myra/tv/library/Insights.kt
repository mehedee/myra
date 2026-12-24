@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.mehedee.myra.tv.library

import com.mehedee.myra.tv.core.InsightsHistory
import com.mehedee.myra.tv.core.InsightsPeriod
import com.mehedee.myra.tv.core.InsightsSample
import com.mehedee.myra.tv.core.InsightsSummary
import com.mehedee.myra.tv.core.home.TitleRecord
import com.mehedee.myra.tv.ui.model.InsightsLibrary
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest

/** The last recorded play of one file. */
data class PlaybackFact(val titleId: String, val seconds: Double, val duration: Double, val playedAt: Long)

/** Insights from the playback history of this TV and the records in memory. */
internal class Insights(
  private val data: LibraryData,
  private val ready: Flow<Catalogue>,
  private val marks: Flow<Marks>,
  private val compute: CoroutineDispatcher,
  private val clock: () -> Long,
  private val zone: () -> ZoneId,
) : InsightsLibrary {
  override fun insights(period: InsightsPeriod): Flow<InsightsSummary> = combine(ready, marks, days(), ::Triple).mapLatest { (current, marks, day) ->
    data.awaitIdle()
    val watched = marks.personal.watched
    InsightsSummary.make(insightsSamples(data.playbackHistory(), watched, current.index::record), watched, period, clock(), day.second)
  }.distinctUntilChanged().flowOn(compute)

  /** The local day and time zone, again at midnight and when either changes. Runs only while collected. */
  private fun days(): Flow<Pair<LocalDate, ZoneId>> = flow {
    while (true) {
      val now = Instant.ofEpochMilli(clock()).atZone(zone())
      emit(now.toLocalDate() to now.zone)
      val midnight = Duration.between(now, now.toLocalDate().plusDays(1).atStartOfDay(now.zone)).toMillis()
      // A new time zone or clock is seen within a minute.
      delay(midnight.coerceIn(1, 60_000))
    }
  }.distinctUntilChanged()
}

/** One sample per played file, and one for each title that was only marked watched. */
internal fun insightsSamples(history: List<PlaybackFact>, watched: Set<String>, record: (String) -> TitleRecord?): List<InsightsSample> {
  val played = HashSet<String>()
  val samples = history.mapNotNullTo(ArrayList()) { fact ->
    record(fact.titleId)?.let {
      played += it.id
      InsightsSample(it.id, it.displayName, it.kind, it.genreNames, fact.playedAt, InsightsHistory.reached(fact.seconds, fact.duration))
    }
  }
  for (id in watched) if (id !in played) record(id)?.let {
    samples += InsightsHistory.marked(it.id, it.displayName, it.kind, it.genreNames, it.metadataRuntime)
  }
  return samples
}
