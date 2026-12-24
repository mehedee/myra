package com.mehedee.myra.tv.data

import com.mehedee.myra.tv.core.PlaybackRecord
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer

/**
 * When Continue Watching was cleared, by title, as a setting of this device. Progress from before that
 * time must not come back: not from a player that was still open, and not from a merged archive. Call
 * inside the transaction that also touches the history.
 */
internal class ContinueClears(private val personal: PersonalStore) {
  private suspend fun times(): Map<String, Long> =
    personal.extra(KEY)?.let { runCatching { dataJson.decodeFromString(format, it) }.getOrNull() }.orEmpty()

  private suspend fun save(times: Map<String, Long>) =
    personal.setExtra(KEY, if (times.isEmpty()) null else dataJson.encodeToString(format, times))

  /** 0 for never. Null is a file that belongs to no title now: only a clear of everything counts. */
  suspend fun at(titleId: String?): Long = lookup()(titleId)

  /** [at] for many titles with one read. */
  suspend fun lookup(): (String?) -> Long {
    val times = times()
    return { titleId -> maxOf(titleId?.let(times::get) ?: 0, times[EVERY_TITLE] ?: 0) }
  }

  /** A clear of everything makes the entries of single titles needless. */
  suspend fun record(titleId: String?, now: Long) {
    if (titleId == null) return save(mapOf(EVERY_TITLE to now))
    val next = (times() + (titleId to now)).entries.sortedByDescending { it.value }
    save((next.take(MAXIMUM) + next.drop(MAXIMUM).filter { it.key == EVERY_TITLE }).associate { it.key to it.value })
  }

  /** A corrected title keeps its entry under its new id. */
  suspend fun move(from: String, to: String) {
    val times = times()
    val time = times[from] ?: return
    if (from != to) save(times - from + (to to maxOf(time, times[to] ?: 0)))
  }

  suspend fun reset() = save(emptyMap())

  companion object {
    private const val KEY = "tv.continue.cleared"
    private const val EVERY_TITLE = "*"
    private const val MAXIMUM = 2_000
    private val format = MapSerializer(String.serializer(), Long.serializer())

    /** Stopped part way, as `HistoryDao.unfinished` and the Mac define it. */
    fun isUnfinished(record: PlaybackRecord) =
      record.seconds >= 5 && (record.duration == 0.0 || record.duration > record.seconds + 10)
  }
}
