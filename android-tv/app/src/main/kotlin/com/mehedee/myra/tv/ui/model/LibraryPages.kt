package com.mehedee.myra.tv.ui.model

import androidx.paging.PagingData
import com.mehedee.myra.tv.core.InsightsPeriod
import com.mehedee.myra.tv.core.InsightsSummary
import com.mehedee.myra.tv.core.SmartCollection
import com.mehedee.myra.tv.core.SmartField
import com.mehedee.myra.tv.core.SmartRule
import com.mehedee.myra.tv.core.home.AttentionItem
import com.mehedee.myra.tv.core.home.AttentionKind
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/** Optional capability for sources that have the pages about the viewer's own library. */
interface LibraryPages {
  val collections: CollectionLibrary
  val attention: AttentionLibrary
  val insights: InsightsLibrary
  /** Forgets where the viewer stopped in [titleId], or in every title. Nothing else changes. */
  suspend fun clearContinueWatching(titleId: String? = null)
}

/** How many titles need each kind of decision. */
data class AttentionSummary(
  val counts: Map<AttentionKind, Int>,
  /** Titles that TMDB was not asked about yet. They are not called unmatched. */
  val waiting: Int,
  val hasToken: Boolean,
) {
  val total: Int get() = counts.values.sum()
}

data class AttentionRow(val card: TitleCard, val item: AttentionItem)

/** Titles that need a decision by the viewer. */
interface AttentionLibrary {
  fun summary(): Flow<AttentionSummary>
  /** The titles of one kind by name. The list follows the library only while [visible]. */
  fun rows(kind: AttentionKind, visible: Flow<Boolean> = flowOf(true)): Flow<PagingData<AttentionRow>>
}

interface InsightsLibrary {
  fun insights(period: InsightsPeriod): Flow<InsightsSummary>
}

/** One collection as its card and the head of its page show it. */
data class CollectionInfo(
  val id: String,
  val name: String,
  val count: Int,
  /** The posters of its first titles, at most [POSTERS]. */
  val posters: List<Art> = emptyList(),
  /** Null for a collection whose titles the viewer picks. */
  val smart: SmartCollection? = null,
) {
  companion object {
    const val POSTERS = 3
  }
}

data class CollectionShelf(val own: List<CollectionInfo>, val smart: List<CollectionInfo>)

/** Collections and smart collections. World titles are listed here as well. */
interface CollectionLibrary {
  fun shelf(): Flow<CollectionShelf>
  /** Null once the collection is gone. */
  fun collection(id: String): Flow<CollectionInfo?>
  fun titles(id: String, visible: Flow<Boolean> = flowOf(true)): Flow<PagingData<TitleCard>>

  /** The viewer's own collections, and whether [titleId] is in each. */
  suspend fun memberships(titleId: String): List<Pair<CollectionInfo, Boolean>>
  suspend fun setMember(id: String, titleId: String, member: Boolean)
  /** Makes a collection, with [titleId] in it when given. */
  suspend fun create(name: String, titleId: String? = null)
  suspend fun rename(id: String, name: String)
  suspend fun delete(id: String)

  suspend fun saveSmart(collection: SmartCollection)
  suspend fun deleteSmart(id: String)
  suspend fun pinSmart(id: String, pinned: Boolean)
  /** How many titles match now. */
  suspend fun count(rules: List<SmartRule>): Int
  /** The values the editor offers for a field; languages and genres are those of the library. */
  suspend fun values(field: SmartField): List<String>
}
