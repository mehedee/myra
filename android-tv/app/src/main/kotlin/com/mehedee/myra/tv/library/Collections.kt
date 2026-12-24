@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.mehedee.myra.tv.library

import com.mehedee.myra.tv.ui.model.artOf
import androidx.paging.PagingData
import com.mehedee.myra.tv.core.EntertainmentPersonalData
import com.mehedee.myra.tv.core.SmartCollection
import com.mehedee.myra.tv.core.SmartField
import com.mehedee.myra.tv.core.SmartRule
import com.mehedee.myra.tv.core.creatingCollection
import com.mehedee.myra.tv.core.deletingCollection
import com.mehedee.myra.tv.core.deletingSmartCollection
import com.mehedee.myra.tv.core.home.SmartCollections
import com.mehedee.myra.tv.core.home.TitleRecord
import com.mehedee.myra.tv.core.home.fixedValues
import com.mehedee.myra.tv.core.newCollectionId
import com.mehedee.myra.tv.core.pinningSmartCollection
import com.mehedee.myra.tv.core.renamingCollection
import com.mehedee.myra.tv.core.savingSmartCollection
import com.mehedee.myra.tv.core.settingInCollection
import com.mehedee.myra.tv.ui.model.CollectionInfo
import com.mehedee.myra.tv.ui.model.CollectionLibrary
import com.mehedee.myra.tv.ui.model.CollectionShelf
import com.mehedee.myra.tv.ui.model.TitleCard
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.withContext

/** Collections over the records in memory; only the titles on screen are read from the database. */
internal class Collections(
  private val data: LibraryData,
  private val ready: Flow<Catalogue>,
  private val marks: Flow<Marks>,
  private val cards: suspend (List<String>, Catalogue, Marks) -> List<TitleCard>,
  private val compute: CoroutineDispatcher,
  private val clock: () -> Long,
) : CollectionLibrary {
  /** The titles of one collection in page order; null when it is gone. */
  private class Found(val id: String, val name: String, val ids: List<String>, val smart: SmartCollection?)

  private fun own(personal: EntertainmentPersonalData, records: List<TitleRecord>) = personal.collections.map { collection ->
    Found(collection.id, collection.name, records.filter { it.id in collection.titleIDs }.sortedBy { it.displayName.lowercase() }.map { it.id }, null)
  }

  private fun smart(collection: SmartCollection, personal: EntertainmentPersonalData, records: List<TitleRecord>) =
    Found(collection.id, collection.name, smartTitles(collection, personal, records, clock()), collection)

  private fun find(id: String, personal: EntertainmentPersonalData, records: List<TitleRecord>): Found? =
    personal.collections.firstOrNull { it.id == id }?.let { own(personal.copy(collections = listOf(it)), records).single() }
      ?: SmartCollections.of(personal).firstOrNull { it.id == id }?.let { smart(it, personal, records) }

  private suspend fun info(found: List<Found>): List<CollectionInfo> {
    val heads = data.summaries(found.flatMap { it.ids.take(CollectionInfo.POSTERS) }.distinct())
    return found.map { collection ->
      val posters = collection.ids.take(CollectionInfo.POSTERS).mapNotNull { id -> heads[id]?.let { artOf(it.name, it.posterUrl) } }
      CollectionInfo(collection.id, collection.name, collection.ids.size, posters, collection.smart)
    }
  }

  override fun shelf(): Flow<CollectionShelf> = combine(ready, data.personal, ::Pair).mapLatest { (current, personal) ->
    val records = current.index.records
    val own = own(personal, records)
    val all = info(own + SmartCollections.of(personal).map { smart(it, personal, records) })
    CollectionShelf(all.take(own.size), all.drop(own.size))
  }.distinctUntilChanged().flowOn(compute)

  override fun collection(id: String): Flow<CollectionInfo?> = combine(ready, data.personal, ::Pair).mapLatest { (current, personal) ->
    find(id, personal, current.index.records)?.let { info(listOf(it)).single() }
  }.distinctUntilChanged().flowOn(compute)

  private data class Page(val ids: List<String>, val catalogue: Catalogue, val marks: Marks)

  override fun titles(id: String, visible: Flow<Boolean>): Flow<PagingData<TitleCard>> = combine(ready, marks, ::Pair).mapLatest { (current, marks) ->
    Page(find(id, marks.personal, current.index.records)?.ids.orEmpty(), current, marks)
  }.whileVisible(visible).distinctUntilChanged { old, new -> old.ids == new.ids && old.marks == new.marks }.flowOn(compute)
    .flatMapLatest { (ids, current, marks) -> pagedIds(ids) { cards(it, current, marks) } }

  override suspend fun memberships(titleId: String): List<Pair<CollectionInfo, Boolean>> =
    data.personal.first().collections.map { CollectionInfo(it.id, it.name, it.titleIDs.size) to (titleId in it.titleIDs) }

  override suspend fun setMember(id: String, titleId: String, member: Boolean) =
    data.editPersonal { it.settingInCollection(id, titleId, member) }

  override suspend fun create(name: String, titleId: String?) {
    val id = newCollectionId()
    data.editPersonal { it.creatingCollection(id, name, titleId) }
  }

  override suspend fun rename(id: String, name: String) = data.editPersonal { it.renamingCollection(id, name) }
  override suspend fun delete(id: String) = data.editPersonal { it.deletingCollection(id) }
  override suspend fun saveSmart(collection: SmartCollection) = data.editPersonal { it.savingSmartCollection(collection) }
  override suspend fun deleteSmart(id: String) = data.editPersonal { it.deletingSmartCollection(id) }
  override suspend fun pinSmart(id: String, pinned: Boolean) = data.editPersonal { it.pinningSmartCollection(id, pinned) }

  override suspend fun count(rules: List<SmartRule>): Int = withContext(compute) {
    ready.first().index.records.count(SmartCollections.matcher(rules, data.personal.first().watched, clock()))
  }

  override suspend fun values(field: SmartField): List<String> = withContext(compute) {
    when (field) {
      SmartField.LANGUAGE ->
        ready.first().index.records.mapNotNullTo(HashSet()) { it.metadataLanguage?.lowercase()?.ifBlank { null } }.sorted()
      SmartField.GENRE -> ready.first().index.records.flatMapTo(HashSet()) { it.genreNames }.sorted()
      else -> field.fixedValues
    }
  }
}

/** What a smart collection holds, the newest on the servers first. */
internal fun smartTitles(collection: SmartCollection, personal: EntertainmentPersonalData, records: List<TitleRecord>, now: Long): List<String> =
  SmartCollections.matching(collection.rules, records, personal.watched, now).sortedByDescending { it.latestDiscovered }.map { it.id }
