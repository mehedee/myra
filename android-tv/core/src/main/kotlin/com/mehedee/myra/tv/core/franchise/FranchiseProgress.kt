package com.mehedee.myra.tv.core.franchise

/** Watched state of one title, from its playback rows and the personal "watched" mark. */
object FranchiseProgress {
  /** A file counts as finished within this many seconds of its end, as in the player. */
  private const val TAIL = 10.0
  private const val STARTED = 5.0

  private fun finished(row: PlayRow) =
    (row.duration ?: 0.0) > 0 && (row.seconds ?: 0.0) >= row.duration!! - TAIL

  private fun fraction(row: PlayRow): Float {
    val duration = row.duration ?: return 0f
    val seconds = row.seconds ?: return 0f
    if (duration <= 0 || seconds < STARTED) return 0f
    return (seconds / duration).toFloat().coerceIn(0f, 1f)
  }

  /**
   * A film is watched when marked, or when a release finished. A series is watched when marked, or
   * when every episode that is on the servers finished; its progress is the share of them seen.
   */
  fun of(series: Boolean, marked: Boolean, rows: List<PlayRow>, declined: Boolean = false): TitleState {
    val last = rows.mapNotNull { it.updated }.maxOrNull()
    if (!series) {
      val done = marked || rows.any(::finished)
      val partial = rows.maxOfOrNull { if (finished(it)) 0f else fraction(it) } ?: 0f
      return TitleState(done, if (done) 1f else partial.takeIf { it > 0f }, declined, last)
    }
    val episodes = rows.groupBy { it.season to it.episode }
    val total = episodes.size
    if (total == 0) return TitleState(marked, if (marked) 1f else null, declined, last)
    val seen = episodes.values.count { group -> group.any(::finished) }
    val partial = episodes.values.sumOf { group ->
      if (group.any(::finished)) 0.0 else (group.maxOfOrNull(::fraction) ?: 0f).toDouble()
    }
    val share = ((seen + partial) / total).toFloat().coerceIn(0f, 1f)
    val done = marked || seen == total
    return TitleState(done, if (done) 1f else share.takeIf { it > 0f }, declined, last)
  }
}
