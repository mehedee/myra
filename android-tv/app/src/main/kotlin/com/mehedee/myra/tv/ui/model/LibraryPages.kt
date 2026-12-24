package com.mehedee.myra.tv.ui.model

import androidx.paging.PagingData
import com.mehedee.myra.tv.core.SmartCollection
import com.mehedee.myra.tv.core.SmartField
import com.mehedee.myra.tv.core.SmartRule
import kotlinx.coroutines.flow.Flow

/** Optional capability for sources that have the pages about the viewer's own library. */
interface LibraryPages {
  val collections: CollectionLibrary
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
  fun titles(id: String): Flow<PagingData<TitleCard>>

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
