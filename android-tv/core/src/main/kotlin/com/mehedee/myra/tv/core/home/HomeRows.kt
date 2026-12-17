package com.mehedee.myra.tv.core.home

import com.mehedee.myra.tv.core.EntertainmentPersonalData
import com.mehedee.myra.tv.core.HomeCategoryPreferences
import com.mehedee.myra.tv.core.MediaIdentity
import com.mehedee.myra.tv.core.Title

/** One row of Home, described by ids; the UI loads the titles it shows. */
data class HomeRow(
  /** Stable key, such as "recent" or "category:anime". */
  val key: String,
  val section: HomeSection,
  val title: String,
  /** At most the preview length of the row. */
  val titleIds: List<String>,
  /** The full length, for "See All". */
  val total: Int,
  val category: HomeCategoryKind? = null,
)

object HomeRows {
  /** A shelf previews this many cards. */
  const val SHELF_LIMIT = 60
  const val STILL_LIMIT = 20
  const val RECENT_LIMIT = 12

  /**
   * The rows under the Now plate and Tonight line, in the user's order, empty rows left out.
   * The first of [HomeProjection.continueWatching] belongs to the Now plate, so the Continue
   * Watching row starts from the second. [recommended] comes from the recommender and
   * [newEpisodes] from [newEpisodeTitleIds]. The Browse tiles are in [HomeProjection.browse].
   */
  fun build(
    projection: HomeProjection,
    personal: EntertainmentPersonalData,
    recommended: List<String> = emptyList(),
    newEpisodes: Set<String> = emptySet(),
  ): List<HomeRow> {
    val preferences = personal.homeCategories ?: HomeCategoryPreferences()
    val rows = ArrayList<HomeRow>()
    fun add(
      section: HomeSection,
      ids: List<String>,
      limit: Int = SHELF_LIMIT,
      title: String = section.title,
      key: String = section.id,
      category: HomeCategoryKind? = null,
    ) {
      if (ids.isNotEmpty()) rows.add(HomeRow(key, section, title, ids.take(limit), ids.size, category))
    }
    for (section in preferences.arrangedSections()) {
      if (!preferences.isShown(section)) continue
      when (section) {
        HomeSection.TONIGHT, HomeSection.BROWSE -> {}
        HomeSection.CONTINUE_WATCHING ->
          add(section, projection.continueWatching.drop(1), STILL_LIMIT)
        HomeSection.PINNED, HomeSection.CATEGORIES ->
          for (shelf in projection.shelves) {
            if (shelf.isPinned != (section == HomeSection.PINNED)) continue
            add(
              section, shelf.titleIds, title = shelf.kind.displayName,
              key = "category:${shelf.kind.id}", category = shelf.kind,
            )
          }
        HomeSection.NEW_EPISODES ->
          if (newEpisodes.isNotEmpty()) {
            add(section, projection.filtered.filter { it in newEpisodes && it in personal.followed }, STILL_LIMIT)
          }
        HomeSection.RECOMMENDED -> {
          val plate = projection.continueWatching.firstOrNull()
          if (recommended.count { it != plate } >= 3) add(section, recommended)
        }
        HomeSection.RECENT -> add(section, projection.recent, RECENT_LIMIT)
        HomeSection.WATCHLIST -> add(section, projection.watchlist)
        HomeSection.TOP_RATED -> add(section, projection.movies)
        HomeSection.LATEST -> add(section, projection.latest)
        HomeSection.COLLECTIONS ->
          for (collection in personal.collections) {
            if (collection.titleIDs.isEmpty()) continue
            add(
              section, projection.filtered.filter { it in collection.titleIDs },
              title = collection.name, key = "collection:${collection.id}",
            )
          }
      }
    }
    return rows
  }

  /** The key `knownEpisodeIDs` stores for one file. */
  fun episodeId(fileName: String): String = MediaIdentity.parse(fileName).cacheKey

  /** Followed series that hold an episode `personal.knownEpisodeIDs` has not seen. */
  fun newEpisodeTitleIds(followedSeries: Iterable<Title>, personal: EntertainmentPersonalData): Set<String> =
    followedSeries.filter { title ->
      title.id in personal.followed &&
        title.versions.any { episodeId(it.media.entry.name) !in personal.knownEpisodeIDs }
    }.mapTo(LinkedHashSet()) { it.id }
}
