package com.mehedee.myra.tv.data

import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer

/**
 * When Continue Watching was cleared, by title, as a setting of this device. Progress from before that
 * time must not come back, for example from a player that was still open. Call inside
 * the transaction that also touches the history.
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

  private companion object {
    const val KEY = "tv.continue.cleared"
    const val EVERY_TITLE = "*"
    const val MAXIMUM = 2_000
    val format = MapSerializer(String.serializer(), Long.serializer())
  }
}
