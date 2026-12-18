package com.mehedee.myra.tv.core.franchise

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The curated franchise list that ships with the app (`franchises.json`). TMDB supplies the films;
 * this file says which collections, keywords, companies and single titles make one franchise, what
 * to call it and, where an official story order exists, in what order to watch it.
 *
 * Everything is keyed by TMDB ids, never by name: a name only orders a story list.
 * Raise [version] whenever the file changes, so membership is derived again.
 */
@Serializable
data class FranchiseCatalogue(val version: Int, val franchises: List<FranchiseDef>) {
  init {
    require(version > 0) { "The franchise catalogue needs a version." }
    val ids = franchises.map { it.id }
    require(ids.size == ids.toSet().size) { "Franchise ids repeat: ${ids.groupBy { it }.filterValues { it.size > 1 }.keys}" }
    require(franchises.none { AUTO_ID.matches(it.id) }) { "Ids like c123 belong to automatic collections." }
  }

  fun get(id: String): FranchiseDef? = franchises.firstOrNull { it.id == id }

  companion object {
    private val AUTO_ID = Regex("c[0-9]+")
    const val RESOURCE = "/com/mehedee/myra/tv/core/franchise/franchises.json"

    @OptIn(ExperimentalSerializationApi::class)
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    fun parse(text: String): FranchiseCatalogue = json.decodeFromString(serializer(), text)

    val EMPTY = FranchiseCatalogue(1, emptyList())

    /** The catalogue inside the app. */
    fun bundled(): FranchiseCatalogue {
      val stream = FranchiseCatalogue::class.java.getResourceAsStream(RESOURCE)
        ?: throw IllegalStateException("franchises.json is missing from the app.")
      return stream.use { parse(it.readBytes().toString(Charsets.UTF_8)) }
    }
  }
}

@Serializable
enum class FranchiseDefKind {
  /** A curated universe: several collections, rules and single titles. */
  @SerialName("universe") UNIVERSE,
  /** A film series, normally one TMDB collection. */
  @SerialName("series") SERIES,
}

/**
 * One franchise. A movie joins when it is in [films], when its collection is in [collections], or
 * when it has a keyword in [keywords] and also a company in [companies] (or [keywordAlone] is set).
 * A company alone never joins. A series joins only when it is in [series]. [exclude] wins over all.
 */
@Serializable
data class FranchiseDef(
  val id: String,
  val name: String,
  val kind: FranchiseDefKind = FranchiseDefKind.SERIES,
  /** TMDB language code when the most common one of the members is not the right label. */
  val language: String? = null,
  val overview: String? = null,
  val collections: List<Int> = emptyList(),
  val companies: List<Int> = emptyList(),
  val keywords: List<Int> = emptyList(),
  val keywordAlone: Boolean = false,
  val films: List<TitleRef> = emptyList(),
  val series: List<TitleRef> = emptyList(),
  /** TMDB movie ids that never join. */
  val exclude: List<Int> = emptyList(),
  /** The official story order; empty means release order only. */
  val story: List<StoryRef> = emptyList(),
  /** The collection whose art stands for the franchise; else the first member's. */
  val artCollection: Int? = null,
) {
  val isUniverse: Boolean get() = kind == FranchiseDefKind.UNIVERSE
}

/** A title named by its TMDB id; [title] and the date are shown when it is not on the servers. */
@Serializable
data class TitleRef(val tmdb: Int, val title: String, val year: Int? = null, val releaseDate: String? = null)

/**
 * One step of a story order: a title by [tmdb] id, or by [title] (and [year]) as TMDB names it, or a
 * whole [collection] in release order. A step that matches no member is skipped.
 */
@Serializable
data class StoryRef(val tmdb: Int? = null, val title: String? = null, val year: Int? = null, val collection: Int? = null)
