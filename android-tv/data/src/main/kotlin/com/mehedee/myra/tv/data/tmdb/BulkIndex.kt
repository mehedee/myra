package com.mehedee.myra.tv.data.tmdb

import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.core.Title
import com.mehedee.myra.tv.core.home.TitleYears

/** What TMDB's lists mean for one title of the library, once no later entry can change it. */
internal sealed interface BulkChange {
  val titleId: String

  /** The title is this TMDB entry. */
  data class Match(override val titleId: String, val item: ListItem, val kind: Kind) : BulkChange

  /** TMDB has more than one entry for the name and year. */
  data class Ambiguous(override val titleId: String) : BulkChange
}

/**
 * The names of the library, for matching TMDB's lists on the device. A match needs one library title and
 * one TMDB entry for a normalised name, year and kind. Entries are only collected here, the best two by
 * votes for each title, and [settle] decides when no list can bring another rival. So the order of the
 * lists does not matter.
 *
 * The most voted entry wins when the next one has less than a tenth of its votes. A series without a year
 * in its name takes only an entry whose name is unique and that has at least [SOLE_NAME_VOTES] votes. An
 * entry whose two names fit two library titles is the match of neither, but still a rival.
 */
internal class BulkIndex {
  private class Candidate(val item: ListItem, val shared: Boolean) {
    val votes: Int get() = item.voteCount ?: 0
  }

  /** [next] is another library title with the same name, year and kind. */
  private class Entry(val titleId: String, val kind: Kind, val yearless: Boolean, var open: Boolean, val next: Entry?) {
    var best: Candidate? = null
    var second: Candidate? = null

    fun offer(candidate: Candidate) {
      val id = candidate.item.id
      if (!open || best?.item?.id == id || second?.item?.id == id) return
      val first = best
      if (first == null || candidate.votes > first.votes) {
        best = candidate
        second = first
      } else if (candidate.votes > (second?.votes ?: -1)) second = candidate
    }

    fun close() {
      open = false
      best = null
      second = null
    }
  }

  /** What an entry of a list has to do with the library. */
  enum class Hit { NONE, KNOWN, OPEN }

  private val dated = HashMap<String, Entry>()
  private val yearless = HashMap<String, Entry>()
  /** Names of series that have a year. A series without one is not sure of such a name. */
  private val datedSeries = HashSet<String>()

  private fun entries() = (dated.values.asSequence() + yearless.values).flatMap { generateSequence(it) { entry -> entry.next } }

  /** Titles that a list can still match. */
  val open: Int get() = entries().count { it.open }

  /** [open] is false for a title that must not change: it was looked up, matched or corrected before. */
  fun add(title: Title, open: Boolean) {
    // The same name and year as a search would use.
    val (text, year) = TitleYears.lookup(title)
    val name = MetadataService.comparable(text)
    if (name.isEmpty() || (year == null && title.kind != Kind.SERIES)) return
    if (year == null) {
      yearless[name] = Entry(title.id, title.kind, true, open, yearless[name])
    } else {
      val key = key(title.kind, name, year)
      dated[key] = Entry(title.id, title.kind, false, open, dated[key])
      if (title.kind == Kind.SERIES) datedSeries += name
    }
  }

  fun offer(item: ListItem, kind: Kind): Hit {
    val year = (item.releaseDate ?: item.firstAirDate)?.take(4)?.takeIf { it.length == 4 }
    val names = setOfNotNull(item.title ?: item.name, item.originalTitle ?: item.originalName)
      .mapTo(LinkedHashSet(), MetadataService::comparable).filter { it.isNotEmpty() }
    // All library titles over both names first: only then is it clear whether the entry fits one.
    val fits = LinkedHashMap<String, Entry>()
    fun collect(first: Entry?) = generateSequence(first) { it.next }.forEach { fits[it.titleId] = it }
    for (name in names) {
      if (year != null) collect(dated[key(kind, name, year)])
      if (kind == Kind.SERIES && name !in datedSeries) collect(yearless[name])
    }
    if (fits.isEmpty()) return Hit.NONE
    val candidate = Candidate(item, shared = fits.size > 1)
    val open = fits.values.any { it.open }
    fits.values.forEach { it.offer(candidate) }
    return if (open) Hit.OPEN else Hit.KNOWN
  }

  /**
   * Decides the titles of [kind] whose entries are complete, and closes them. [unseen] is the most votes
   * that an entry not seen yet can have; -1 when the lists are read to their ends.
   */
  fun settle(kind: Kind, unseen: Int): List<BulkChange> {
    val changes = ArrayList<BulkChange>()
    for (entry in entries()) {
      val best = entry.best?.takeIf { entry.open && entry.kind == kind } ?: continue
      // Every entry of that name counts against a series without a year, however few votes it has.
      if (unseen >= 0 && (entry.yearless || unseen * 10L >= best.votes)) continue
      val rival = entry.second?.takeIf { entry.yearless || it.votes * 10L >= best.votes }
      when {
        entry.yearless && best.votes < SOLE_NAME_VOTES -> Unit
        rival != null -> changes += BulkChange.Ambiguous(entry.titleId)
        !best.shared -> changes += BulkChange.Match(entry.titleId, best.item, entry.kind)
      }
      entry.close()
    }
    return changes
  }

  private fun key(kind: Kind, name: String, year: String) = "${kind.id}|$name|$year"

  companion object {
    const val SOLE_NAME_VOTES = 200
  }
}
