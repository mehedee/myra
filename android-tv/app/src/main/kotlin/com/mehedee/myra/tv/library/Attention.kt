@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.mehedee.myra.tv.library

import androidx.paging.PagingData
import com.mehedee.myra.tv.core.EntertainmentGrouping
import com.mehedee.myra.tv.core.home.AttentionAnalysis
import com.mehedee.myra.tv.core.home.AttentionKind
import com.mehedee.myra.tv.ui.model.AttentionLibrary
import com.mehedee.myra.tv.ui.model.AttentionRow
import com.mehedee.myra.tv.ui.model.AttentionSummary
import com.mehedee.myra.tv.ui.model.TitleCard
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest

/**
 * Needs Attention over the records in memory, which carry the kinds that apply ([AttentionAnalysis.mask]).
 * Whole titles are read only for the page on screen, and nothing runs while something plays.
 */
internal class Attention(
  private val data: LibraryData,
  private val ready: Flow<Catalogue>,
  private val cards: suspend (List<String>) -> List<TitleCard>,
  private val compute: CoroutineDispatcher,
) : AttentionLibrary {
  override fun summary(): Flow<AttentionSummary> = ready.mapLatest { current ->
    data.awaitIdle()
    val asked = data.unmatchedTitles()
    val counts = IntArray(AttentionKind.entries.size)
    var waiting = 0
    for (record in current.index.records) {
      if (record.attention == 0) continue
      for (kind in AttentionKind.entries) if (AttentionAnalysis.has(record.attention, kind)) {
        if (kind == AttentionKind.UNMATCHED && record.id !in asked) waiting++ else counts[kind.ordinal]++
      }
    }
    AttentionSummary(AttentionKind.entries.associateWith { counts[it.ordinal] }, waiting, data.hasToken())
  }.distinctUntilChanged().flowOn(compute)

  override fun rows(kind: AttentionKind, visible: Flow<Boolean>): Flow<PagingData<AttentionRow>> = ready.mapLatest { current ->
    data.awaitIdle()
    val asked = if (kind == AttentionKind.UNMATCHED) data.unmatchedTitles() else null
    current.index.records.filter { AttentionAnalysis.has(it.attention, kind) && (asked == null || it.id in asked) }
      .map { it.id to EntertainmentGrouping.sortKey(it.displayName) }.sortedBy { it.second }.map { it.first }
  }.whileVisible(visible).distinctUntilChanged().flowOn(compute).flatMapLatest { ids ->
    pagedIds(ids, PAGE) { page ->
      data.awaitIdle()
      val shown = cards(page).associateBy { it.id }
      page.mapNotNull { id ->
        val card = shown[id] ?: return@mapNotNull null
        // Null when the title changed since the list was made.
        data.title(id)?.title?.let { AttentionAnalysis.item(it, kind) }?.let { AttentionRow(card, it) }
      }
    }
  }

  private companion object {
    const val PAGE = 12
  }
}
