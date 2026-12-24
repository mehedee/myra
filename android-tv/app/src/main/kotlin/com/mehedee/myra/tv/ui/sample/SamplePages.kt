@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.mehedee.myra.tv.ui.sample

import androidx.paging.PagingData
import com.mehedee.myra.tv.core.DirectoryEntry
import com.mehedee.myra.tv.core.EntertainmentCollection
import com.mehedee.myra.tv.core.EntertainmentPersonalData
import com.mehedee.myra.tv.core.EntryKind
import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.core.MediaFile
import com.mehedee.myra.tv.core.Metadata
import com.mehedee.myra.tv.core.SmartCollection
import com.mehedee.myra.tv.core.SmartField
import com.mehedee.myra.tv.core.SmartRule
import com.mehedee.myra.tv.core.Title
import com.mehedee.myra.tv.core.Version
import com.mehedee.myra.tv.core.creatingCollection
import com.mehedee.myra.tv.core.deletingCollection
import com.mehedee.myra.tv.core.deletingSmartCollection
import com.mehedee.myra.tv.core.home.SmartCollections
import com.mehedee.myra.tv.core.home.TitleRecord
import com.mehedee.myra.tv.core.home.TitleRecordFactory
import com.mehedee.myra.tv.core.home.fixedValues
import com.mehedee.myra.tv.core.newCollectionId
import com.mehedee.myra.tv.core.pinningSmartCollection
import com.mehedee.myra.tv.core.renamingCollection
import com.mehedee.myra.tv.core.savingSmartCollection
import com.mehedee.myra.tv.core.settingInCollection
import com.mehedee.myra.tv.library.pagedIds
import com.mehedee.myra.tv.ui.model.CollectionInfo
import com.mehedee.myra.tv.ui.model.CollectionLibrary
import com.mehedee.myra.tv.ui.model.CollectionShelf
import com.mehedee.myra.tv.ui.model.TitleCard
import com.mehedee.myra.tv.ui.model.TitleKind
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.update

/** The sample titles as the real rules see them, so that demo mode and screenshots run the real code. */
internal class SamplePages(
  private val cards: List<TitleCard>,
  private val watched: Flow<Set<String>>,
  private val decorated: (String) -> Flow<TitleCard>,
) {
  private val byId = cards.associateBy { it.id }
  private val now = 1_790_000_000_000

  private val titles: List<Title> = cards.mapIndexed { i, card ->
    val series = card.kind == TitleKind.Series
    val name = "${card.title}.${card.year}${if (series) ".S01E01" else ""}.${if (card.quality == "4K") "2160p" else card.quality}.mkv"
    val file = MediaFile("sample", "Living room server", "http://sample.invalid/", DirectoryEntry(name, "http://sample.invalid/$i/$name", EntryKind.FILE), name)
    Title(
      card.id, card.title, card.year?.toString(), if (series) Kind.SERIES else Kind.MOVIE,
      listOf(Version(file, firstDiscovered = now - (i * 41L % 200) * 86_400_000)),
      Metadata(
        i + 1, card.title, card.synopsis, rating = 6.0 + i % 4 * .8, voteCount = 100, genres = listOfNotNull(card.genre),
        language = languages[card.language] ?: "en", runtimeMinutes = if (series) 24 + i % 3 * 12 else 92 + (i * 13) % 58,
      ),
    )
  }
  private val records: List<TitleRecord> = TitleRecordFactory().let { titles.map(it::record) }

  private val personal = MutableStateFlow(
    EntertainmentPersonalData(
      collections = listOf(
        EntertainmentCollection("7C1D5A60-0000-4000-8000-000000000001", "Rainy evenings", cards.slice(listOf(1, 2, 0, 9, 18, 27)).map { it.id }.toSet()),
        EntertainmentCollection("7C1D5A60-0000-4000-8000-000000000002", "With the family", cards.slice(listOf(16, 4, 30, 47)).map { it.id }.toSet()),
      ),
    ),
  )

  val collections = object : CollectionLibrary {
    private fun ids(id: String, data: EntertainmentPersonalData, watched: Set<String>): List<String>? =
      data.collections.firstOrNull { it.id == id }?.let { found -> cards.map { it.id }.filter { it in found.titleIDs } }
        ?: SmartCollections.of(data).firstOrNull { it.id == id }?.let { SmartCollections.matching(it.rules, records, watched, now).map { r -> r.id } }

    private fun info(id: String, name: String, ids: List<String>, smart: SmartCollection? = null) =
      CollectionInfo(id, name, ids.size, ids.take(CollectionInfo.POSTERS).map { byId.getValue(it).poster }, smart)

    override fun shelf(): Flow<CollectionShelf> = combine(personal, watched) { data, watched ->
      CollectionShelf(
        data.collections.map { info(it.id, it.name, ids(it.id, data, watched).orEmpty()) },
        SmartCollections.of(data).map { info(it.id, it.name, ids(it.id, data, watched).orEmpty(), it) },
      )
    }

    override fun collection(id: String): Flow<CollectionInfo?> = combine(shelf(), personal) { shelf, _ -> (shelf.own + shelf.smart).firstOrNull { it.id == id } }

    override fun titles(id: String): Flow<PagingData<TitleCard>> = combine(personal, watched) { data, watched -> ids(id, data, watched).orEmpty() }
      .flatMapLatest { ids -> pagedIds(ids) { page -> page.map { decorated(it).first() } } }

    override suspend fun memberships(titleId: String) =
      personal.value.collections.map { info(it.id, it.name, it.titleIDs.toList()) to (titleId in it.titleIDs) }
    override suspend fun setMember(id: String, titleId: String, member: Boolean) = personal.update { it.settingInCollection(id, titleId, member) }
    override suspend fun create(name: String, titleId: String?) = newCollectionId().let { id -> personal.update { it.creatingCollection(id, name, titleId) } }
    override suspend fun rename(id: String, name: String) = personal.update { it.renamingCollection(id, name) }
    override suspend fun delete(id: String) = personal.update { it.deletingCollection(id) }
    override suspend fun saveSmart(collection: SmartCollection) = personal.update { it.savingSmartCollection(collection) }
    override suspend fun deleteSmart(id: String) = personal.update { it.deletingSmartCollection(id) }
    override suspend fun pinSmart(id: String, pinned: Boolean) = personal.update { it.pinningSmartCollection(id, pinned) }
    override suspend fun count(rules: List<SmartRule>) = SmartCollections.matching(rules, records, watched.first(), now).size
    override suspend fun values(field: SmartField): List<String> = when (field) {
      SmartField.LANGUAGE -> records.mapNotNull { it.metadataLanguage }.distinct().sorted()
      SmartField.GENRE -> records.flatMap { it.genreNames }.distinct().sorted()
      else -> field.fixedValues
    }
  }

  private companion object {
    val languages = mapOf("Bangla" to "bn", "Korean" to "ko", "Malayalam" to "ml", "Japanese" to "ja")
  }
}
