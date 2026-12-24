package com.mehedee.myra.tv.data.tmdb

import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.core.Title
import com.mehedee.myra.tv.core.home.TitleYears

/** What a TMDB list result means for one title of the library. */
internal sealed interface BulkChange {
  val titleId: String

  /** The title is this TMDB entry. */
  data class Match(override val titleId: String, val item: ListItem, val kind: Kind) : BulkChange

  /** TMDB has more than one entry for the name and year. [providerId] is the match taken back. */
  data class Ambiguous(override val titleId: String, val providerId: Int) : BulkChange
}

/**
 * The names of the library, for matching TMDB's lists on the device. A match needs one library title
 * and one TMDB entry for a normalised name, year and kind. Lists come by votes, the most voted first,
 * so the first entry takes the title, and a later one with a tenth of its votes or more takes the match
 * back. A series without a year in its name takes only an entry whose name is unique and that has at
 * least [SOLE_NAME_VOTES] votes.
 */
internal class BulkIndex {
  enum class State { OPEN, MATCHED, CLOSED }

  private class Entry(val titleId: String, val kind: Kind, val yearless: Boolean, var state: State, var providerId: Int, var votes: Int)

  private val entries = HashMap<String, Entry>()

  /** Titles that a list result can still match. */
  val open: Int get() = entries.values.count { it.state == State.OPEN }

  /**
   * [state] is CLOSED for a title that must not change: it has its details, a correction or a recorded
   * ambiguous lookup. MATCHED is a match of an earlier run, with its [providerId] and [votes].
   */
  fun add(title: Title, state: State, providerId: Int = 0, votes: Int = 0) {
    // The same name and year as a search would use.
    val (text, year) = TitleYears.lookup(title)
    val name = MetadataService.comparable(text)
    if (name.isEmpty() || (year == null && title.kind != Kind.SERIES)) return
    put(key(title.kind, name, year), Entry(title.id, title.kind, year == null, state, providerId, votes))
    // A series without a year is only sure of its name when no other series here has it.
    if (year != null && title.kind == Kind.SERIES) put(key(title.kind, name, null), TAKEN_NAME)
  }

  private fun put(key: String, entry: Entry) {
    val old = entries[key]
    entries[key] = when {
      old == null -> entry
      old === TAKEN_NAME && entry === TAKEN_NAME -> entry
      else -> CLASH
    }
  }

  /** What [item] changes, and whether the library has its name and year at all. */
  fun offer(item: ListItem, kind: Kind): Pair<List<BulkChange>, Boolean> {
    val year = (item.releaseDate ?: item.firstAirDate)?.take(4)?.takeIf { it.length == 4 }
    val names = setOfNotNull(item.title ?: item.name, item.originalTitle ?: item.originalName)
      .mapTo(LinkedHashSet(), MetadataService::comparable).filter { it.isNotEmpty() }
    var known = false
    val changes = ArrayList<BulkChange>()
    for (name in names) {
      if (year != null) entries[key(kind, name, year)]?.let {
        known = true
        change(it, item)?.let(changes::add)
      }
      if (kind == Kind.SERIES) entries[key(kind, name, null)]?.takeIf { it !== TAKEN_NAME }?.let {
        known = true
        change(it, item)?.let(changes::add)
      }
    }
    return changes to known
  }

  private fun change(entry: Entry, item: ListItem): BulkChange? {
    val votes = item.voteCount ?: 0
    fun take(): BulkChange {
      entry.state = State.MATCHED
      entry.providerId = item.id
      entry.votes = votes
      return BulkChange.Match(entry.titleId, item, entry.kind)
    }
    return when (entry.state) {
      State.CLOSED -> null
      State.OPEN -> if (entry.yearless && votes < SOLE_NAME_VOTES) null else take()
      State.MATCHED -> when {
        entry.providerId == item.id -> null
        !entry.yearless && votes * 10L < entry.votes -> null
        !entry.yearless && entry.votes * 10L < votes -> take()
        else -> {
          entry.state = State.CLOSED
          BulkChange.Ambiguous(entry.titleId, entry.providerId)
        }
      }
    }
  }

  /** Another lookup was first for these titles: its answer stays. */
  fun close(titleIds: Set<String>) {
    if (titleIds.isNotEmpty()) for (entry in entries.values) if (entry.titleId in titleIds) entry.state = State.CLOSED
  }

  private fun key(kind: Kind, name: String, year: String?) = "${kind.id}|$name|${year.orEmpty()}"

  companion object {
    const val SOLE_NAME_VOTES = 200
    /** The name of a series that has a year; it only stops a title without one. */
    private val TAKEN_NAME = Entry("", Kind.SERIES, false, State.CLOSED, 0, 0)
    /** Two library titles have the same name, year and kind. */
    private val CLASH = Entry("", Kind.MOVIE, false, State.CLOSED, 0, 0)
  }
}
