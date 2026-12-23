package com.mehedee.myra.tv.data

import androidx.room.withTransaction
import com.mehedee.myra.tv.core.DirectoryEntry
import com.mehedee.myra.tv.core.EntertainmentGrouping
import com.mehedee.myra.tv.core.EntryKind
import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.core.MediaFile
import com.mehedee.myra.tv.core.Metadata
import com.mehedee.myra.tv.core.Title
import com.mehedee.myra.tv.core.Version
import com.mehedee.myra.tv.data.db.CatalogueFile
import com.mehedee.myra.tv.data.db.CatalogueRow
import com.mehedee.myra.tv.data.db.DiscoveryDao
import com.mehedee.myra.tv.data.db.DiscoveryEntity
import com.mehedee.myra.tv.data.db.MyraDatabase
import com.mehedee.myra.tv.data.db.SourceEntity
import com.mehedee.myra.tv.data.tmdb.MetadataService
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer

/**
 * Reads the whole library for the catalogue in a few queries per batch. A page of titles with their
 * TMDB columns, then the files and playback records of those titles in one more query. Credits,
 * episodes, season counts and the trailer are not read: the catalogue never uses them, and they
 * are most of the JSON a library holds. It reads the short lists that recommendations compare:
 * keywords, directors, eight actors and related TMDB ids. A title opened by id still gets all.
 */
internal class CatalogueReader(private val db: MyraDatabase, private val discovery: DiscoveryDao) {
  suspend fun forEach(batchSize: Int, block: suspend (List<Title>) -> Unit) {
    var sortKey = ""
    var id = ""
    while (true) {
      val batch = db.withTransaction {
        val sources = db.sources().all().associateBy { it.id }
        val rows = db.titles().catalogueAfter(sortKey, id, batchSize)
        if (rows.isEmpty()) return@withTransaction null
        Triple(rows, db.files().forTitles(rows.map { it.id }).groupBy { it.titleId }, sources)
      } ?: break
      val (rows, files, sources) = batch
      // Another database, so outside the transaction.
      val details = discovery.get(rows.map { it.id }).associateBy { it.titleId }
      val last = rows.last()
      sortKey = last.sortKey
      id = last.id
      block(rows.map { title(it, files[it.id].orEmpty(), sources, details[it.id]) })
    }
  }

  private fun title(
    row: CatalogueRow, files: List<CatalogueFile>, sources: Map<String, SourceEntity>, details: DiscoveryEntity?,
  ) =
    Title(
      row.id, row.name, row.year, if (row.kind == "series") Kind.SERIES else Kind.MOVIE,
      EntertainmentGrouping.orderVersions(files.map { version(it, sources[it.sourceId]) }),
      metadata(row, details?.takeIf { it.providerId == row.providerId }),
    )

  private fun version(file: CatalogueFile, source: SourceEntity?) = Version(
    MediaFile(
      file.sourceId, source?.name.orEmpty(), source?.url.orEmpty(),
      DirectoryEntry(file.name, file.url, EntryKind.FILE, file.size, file.modified),
      file.relativePath, file.artworkUrl,
    ),
    firstDiscovered = file.firstDiscovered,
    progressSeconds = file.seconds ?: 0.0,
    duration = file.duration ?: 0.0,
    lastPlayed = file.updated,
    season = file.season,
    episode = file.episode,
  )

  /** Null for a row that only records a failed lookup. */
  private fun metadata(row: CatalogueRow, details: DiscoveryEntity?): Metadata? {
    val provider = row.providerId ?: return null
    return Metadata(
      providerId = provider,
      title = row.metaTitle.orEmpty(),
      overview = row.overview.orEmpty(),
      posterUrl = MetadataService.image("w342", row.posterPath),
      rating = row.rating ?: 0.0,
      voteCount = row.voteCount ?: 0,
      releaseDate = row.releaseDate,
      genres = row.genres?.let { dataJson.decodeFromString(ListSerializer(String.serializer()), it) }.orEmpty(),
      language = row.language.orEmpty(),
      runtimeMinutes = row.runtimeMinutes,
      episodeReleaseDates = row.episodeReleaseDates?.let {
        dataJson.decodeFromString(MapSerializer(String.serializer(), String.serializer()), it)
      },
      backdropUrl = MetadataService.image("w1280", row.backdropPath),
      keywords = MetadataService.keywords(details?.keywords),
      directors = MetadataService.directors(details?.directors),
      cast = MetadataService.cast(details?.castMembers),
      tmdbRecommendationIds = MetadataService.idList(details?.recommendationIds),
      tmdbSimilarIds = MetadataService.idList(details?.similarIds),
    )
  }
}
