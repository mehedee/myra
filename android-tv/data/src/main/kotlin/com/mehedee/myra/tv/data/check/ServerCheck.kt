package com.mehedee.myra.tv.data.check

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.mehedee.myra.tv.core.MediaUrl
import com.mehedee.myra.tv.data.MyraLibrary
import java.util.concurrent.TimeUnit
import kotlinx.serialization.Serializable

/** Whether a server answered at [checked]. [server] is its host and port. */
@Serializable
data class ServerStatus(val server: String, val up: Boolean, val checked: Long)

fun serverOf(address: String): String =
  MediaUrl.parse(address)?.let { url -> url.host.orEmpty() + (url.port?.let { ":$it" } ?: "") }.orEmpty()

/** Asks each server about every six hours whether it is up. It changes nothing in the library. */
class ServerCheck(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
  override suspend fun doWork(): Result {
    MyraLibrary.get(applicationContext).checkServers(olderThan = RECENT)
    return Result.success()
  }

  companion object {
    /** A newer answer than this is not asked for again. */
    const val RECENT = 15 * 60_000L

    fun schedule(context: Context) {
      val work = PeriodicWorkRequestBuilder<ServerCheck>(6, TimeUnit.HOURS)
        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
      WorkManager.getInstance(context).enqueueUniquePeriodicWork("servers", ExistingPeriodicWorkPolicy.KEEP, work)
    }
  }
}
