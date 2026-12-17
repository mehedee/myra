package com.mehedee.myra.tv.data.index

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.mehedee.myra.tv.data.MyraRepository
import java.util.concurrent.TimeUnit

/** One source's refresh. It is unique per source, so the same source is never queued twice. */
class RefreshWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
  override suspend fun doWork(): Result {
    val sourceId = inputData.getString(SOURCE_ID) ?: return Result.failure()
    val repository = MyraRepository.get(applicationContext)
    // A failed scan is recorded on the source; WorkManager does not repeat it on its own.
    repository.scanNow(sourceId)
    // Work that stopped for playback comes back after a delay.
    return if (repository.isDeferred(sourceId)) Result.retry() else Result.success()
  }

  internal class Scheduler(private val context: Context) : RefreshScheduler {
    private fun name(sourceId: String) = "myra-index-$sourceId"

    override fun enqueue(sourceId: String, replace: Boolean) {
      val request =
        OneTimeWorkRequestBuilder<RefreshWorker>()
          .setInputData(workDataOf(SOURCE_ID to sourceId))
          .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
          .setBackoffCriteria(BackoffPolicy.LINEAR, RETRY_SECONDS, TimeUnit.SECONDS)
          .addTag(TAG)
          .build()
      val policy = if (replace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP
      WorkManager.getInstance(context).enqueueUniqueWork(name(sourceId), policy, request)
    }

    override fun cancel(sourceId: String) {
      WorkManager.getInstance(context).cancelUniqueWork(name(sourceId))
    }
  }

  private companion object {
    const val SOURCE_ID = "sourceId"
    const val TAG = "myra-index"
    /** The delay grows by this much each time, so a long film is not polled every few seconds. */
    const val RETRY_SECONDS = 30L
  }
}

internal interface RefreshScheduler {
  /** [replace] cancels work that is queued or running; otherwise it is left to finish. */
  fun enqueue(sourceId: String, replace: Boolean = false)
  fun cancel(sourceId: String)
}
