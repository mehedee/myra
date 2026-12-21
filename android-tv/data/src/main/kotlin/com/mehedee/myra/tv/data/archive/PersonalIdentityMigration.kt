package com.mehedee.myra.tv.data.archive

import com.mehedee.myra.tv.core.AppleDate
import com.mehedee.myra.tv.core.EntertainmentGrouping
import com.mehedee.myra.tv.core.EntertainmentPersonalData
import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.core.PlaybackRecord
import com.mehedee.myra.tv.core.Title
import com.mehedee.myra.tv.core.Version
import com.mehedee.myra.tv.data.moveTitle

/**
 * Moves personal facts from the title ids used before 5.0 to the folder-based series ids.
 * Port of Swift `PersonalIdentityMigration`. Pure: the caller saves a copy of the old data first.
 */
object PersonalIdentityMigration {
  const val VERSION = 5

  /** [unmatched] counts old ids with no destination; their facts stay under the old id. */
  data class Result(val data: EntertainmentPersonalData, val changed: Boolean, val unmatched: Int = 0)

  private class Destination(val id: String, val total: Int) {
    val files = ArrayList<Version>()
  }

  /** [titles] is read once, so it can be a lazy sequence over a large library. */
  fun migrate(
    personal: EntertainmentPersonalData,
    titles: Sequence<Title>,
    currentIds: Set<String>,
    now: Long = System.currentTimeMillis(),
  ): Result {
    var data = personal.copy(identityVersion = VERSION)
    val orphans = referencedIds(personal) - currentIds
    if (orphans.isEmpty()) return Result(data, false)

    // Old id -> the new title that holds its files, and which files those were.
    val destinations = LinkedHashMap<String, Destination>()
    for (title in titles) {
      if (title.kind != Kind.SERIES) continue
      for (version in title.versions) {
        val old =
          EntertainmentGrouping.filePlacement(
            version.media.entry.name, version.media.entry.url, personal.matchCorrections[version.id],
          ).key
        if (old !in orphans) continue
        val target = destinations.getOrPut(old) { Destination(title.id, title.versions.size) }
        if (target.id == title.id) target.files.add(version)
      }
    }
    val history = HashMap(data.history)
    for ((old, target) in destinations) {
      // One watched file is one watched episode. It must not mark the whole series as watched.
      if (old in data.watched && target.files.size < target.total) {
        data = data.copy(watched = data.watched - old)
        for (file in target.files) {
          var record = history[file.id] ?: PlaybackRecord(1.0, 1.0, AppleDate.ofEpochMillis(now))
          if (record.duration <= 0) record = record.copy(duration = maxOf(1.0, record.seconds))
          history[file.id] = record.copy(seconds = record.duration)
        }
      }
      data = data.moveTitle(old, target.id)
    }
    return Result(
      data.copy(history = history), destinations.isNotEmpty(), orphans.size - destinations.size,
    )
  }

  fun referencedIds(data: EntertainmentPersonalData): Set<String> {
    val ids = HashSet<String>()
    ids += data.watchlist
    ids += data.watched
    ids += data.followed
    for (collection in data.collections) ids += collection.titleIDs
    ids += data.ratings.orEmpty().keys
    ids += data.notes.orEmpty().keys
    ids += data.titleQualities.orEmpty().keys
    ids += data.thumbs.orEmpty().keys
    data.recommendationFeedback?.let { ids += it.liked; ids += it.disliked; ids += it.dismissed.keys }
    return ids
  }
}
