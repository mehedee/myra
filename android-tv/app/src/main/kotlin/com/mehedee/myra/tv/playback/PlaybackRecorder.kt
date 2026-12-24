package com.mehedee.myra.tv.playback

import com.mehedee.myra.tv.library.LibraryData
import com.mehedee.myra.tv.player.PlaybackResult
import com.mehedee.myra.tv.player.SavedProgress
import com.mehedee.myra.tv.player.watchnext.WatchNextEntry
import com.mehedee.myra.tv.player.watchnext.WatchNextPublisher
import com.mehedee.myra.tv.ui.shell.Completion
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

internal interface WatchNextSink {
  suspend fun publish(entry: WatchNextEntry)
  suspend fun remove(contentId: String)
}

internal fun WatchNextPublisher.sink() = object : WatchNextSink {
  override suspend fun publish(entry: WatchNextEntry) {
    this@sink.publish(entry)
  }
  override suspend fun remove(contentId: String) {
    this@sink.remove(contentId)
  }
}

/**
 * Saves results one at a time in the order the player reports them, so the latest one wins. It
 * outlives the screen, which may be gone before a write ends.
 */
internal class PlaybackRecorder(
  private val data: LibraryData,
  private val watchNext: WatchNextSink,
  scope: CoroutineScope,
  private val clock: () -> Long = System::currentTimeMillis,
  private val today: () -> String = { LocalDate.now().toString() },
) {
  private class Job(
    val titleId: String = "",
    val result: PlaybackResult? = null,
    val session: Long = 0,
    val done: CompletableDeferred<Unit>? = null,
    /** Completes with whether the result was saved (or needed no saving). */
    val saved: CompletableDeferred<Boolean>? = null,
  )

  private val queue = Channel<Job>(Channel.UNLIMITED)
  /** The newest session that saved each file. Only the queue's consumer reads it. */
  private val newest = HashMap<String, Long>()
  /** Runs already announced as finished: the player reports one run more than once. */
  private val announced = HashSet<Pair<Long, String>>()
  private val finished = MutableStateFlow<Completion?>(null)

  /**
   * The latest item that the player itself marked finished, set after its save, so that nothing reads
   * it too early. Marking a title watched by hand does not come through here. Held until [consume].
   */
  val completion: StateFlow<Completion?> = finished

  fun consume(shown: Completion) {
    finished.compareAndSet(shown, null)
  }

  init {
    scope.launch {
      for (job in queue) {
        var ok = true
        try {
          job.result?.let { save(job.titleId, it, job.session) }
        } catch (error: CancellationException) {
          job.saved?.complete(false)
          throw error
        } catch (_: Exception) {
          // A lost position must not stop the ones that follow.
          ok = false
        }
        job.saved?.complete(ok)
        job.done?.complete(Unit)
      }
    }
  }

  /** [session] grows with each playback; an older one never overwrites a newer one's save. */
  fun record(titleId: String, result: PlaybackResult, session: Long = 0) {
    queue.trySend(Job(titleId, result, session))
  }

  /** Saves like [record] and returns whether the save succeeded. A caller deletes its own backup only on true. */
  suspend fun recordDurably(titleId: String, result: PlaybackResult, session: Long = 0): Boolean {
    val saved = CompletableDeferred<Boolean>()
    queue.trySend(Job(titleId, result, session, saved = saved))
    return saved.await()
  }

  /** Returns when everything recorded so far is saved. */
  suspend fun flush() {
    val done = CompletableDeferred<Unit>()
    queue.trySend(Job(done = done))
    done.await()
  }

  private suspend fun save(titleId: String, result: PlaybackResult, session: Long) {
    // Nothing was played, for example when a file could not be opened.
    if (result.positionMs <= 0 && result.durationMs <= 0 && !result.completed) return
    if (session < (newest[result.url] ?: 0)) return
    // The same run went on and was left unfinished after all.
    if (!result.completed && announced.remove(session to result.url)) {
      finished.value?.takeIf { it.url == result.url }?.let(::consume)
    }
    var before: Pair<Double, Double>? = null
    // VLC may still report a run that began before the viewer cleared Continue Watching: that saves nothing.
    val saved = data.recordPlayback(titleId, result.url, session, result.completed) { stored ->
      before = stored
      // A failed or empty result must not replace the progress already saved.
      if (!SavedProgress.shouldSave(stored?.first?.let { (it * 1000).toLong() }, result)) null
      else result.positionMs.coerceAtLeast(0) / 1000.0 to (if (result.durationMs > 0) result.durationMs / 1000.0 else stored?.second ?: 0.0)
    }
    if (!saved) return
    newest[result.url] = session
    if (result.completed && announced.add(session to result.url)) finished.value = Completion(titleId, result.url)
    val title = data.title(titleId)?.title ?: return
    when (val action = watchNextAction(title, result, data.personal.first(), today(), clock(), before)) {
      is WatchNextAction.Publish -> {
        watchNext.publish(action.entry)
        // A clear that came after the save has already emptied the launcher's row.
        if (session > 0 && session <= data.continueClearedAt(titleId)) watchNext.remove(action.entry.contentId)
      }
      is WatchNextAction.Remove -> watchNext.remove(action.contentId)
      null -> Unit
    }
  }
}
