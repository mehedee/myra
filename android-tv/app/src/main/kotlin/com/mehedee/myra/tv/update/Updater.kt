package com.mehedee.myra.tv.update

import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface UpdateState {
  data object Idle : UpdateState
  data object Checking : UpdateState
  data class UpToDate(val versionName: String) : UpdateState
  /** [message] says why the last try to install did not start. */
  data class Available(val version: VersionInfo, val message: String? = null) : UpdateState
  /** Android does not yet let Myra install apps. */
  data class NeedsPermission(val version: VersionInfo, val message: String) : UpdateState
  data class Downloading(val version: VersionInfo, val progress: Float) : UpdateState
  data class Installing(val version: VersionInfo) : UpdateState
  data class Failed(val message: String) : UpdateState
}

/** What the updater needs from Android. */
interface UpdatePlatform {
  val versionCode: Long
  val versionName: String
  fun canInstall(): Boolean
  /** Opens the "Install unknown apps" setting. False when this TV has no such screen. */
  fun openInstallSettings(): Boolean
  /** Copies [apk] into an install session and commits it. Results reach [Updater.installFailed]. */
  fun install(apk: File)
}

private const val PERMISSION =
  "Allow Myra to install apps: open Settings, turn on Myra under \"Install unknown apps\", then come back and choose Install."

/**
 * Checks for, downloads and installs a new Myra. Nothing runs until [check] or [install] is called
 * from a button. The call that starts work must come from the main thread.
 */
class Updater(
  private val client: UpdateClient,
  private val platform: UpdatePlatform,
  private val folder: File,
  private val scope: CoroutineScope,
  private val io: CoroutineDispatcher = Dispatchers.IO,
) {
  private val mutableState = MutableStateFlow<UpdateState>(UpdateState.Idle)
  val state: StateFlow<UpdateState> = mutableState.asStateFlow()

  private var job: Job? = null
  private var apkUrl = ""
  private var available: VersionInfo? = null

  fun check() {
    job?.cancel()
    mutableState.value = UpdateState.Checking
    job = scope.launch {
      guarded {
        withContext(io) { apk().delete() }
        val (version, url) = client.latest()
        apkUrl = url
        available = version.takeIf { it.isNewerThan(platform.versionCode) }
        mutableState.value = available?.let { UpdateState.Available(it) } ?: UpdateState.UpToDate(platform.versionName)
      }
    }
  }

  fun install() {
    val version = available ?: return
    if (mutableState.value is UpdateState.Downloading) return
    if (!platform.canInstall()) {
      mutableState.value = UpdateState.NeedsPermission(version, PERMISSION)
      return
    }
    job?.cancel()
    mutableState.value = UpdateState.Downloading(version, 0f)
    job = scope.launch {
      guarded {
        val file = apk()
        try {
          withContext(io) { folder.mkdirs() }
          client.download(apkUrl, file) { mutableState.value = UpdateState.Downloading(version, it) }
          withContext(io) { verifyDownload(file, version.sha256) }
          mutableState.value = UpdateState.Installing(version)
          withContext(io) { platform.install(file) }
        } finally {
          // The install session holds its own copy.
          file.delete()
        }
      }
    }
  }

  fun openInstallSettings() {
    val version = available ?: return
    if (!platform.openInstallSettings()) {
      mutableState.value = UpdateState.NeedsPermission(
        version, "Open the TV's Settings, then Apps, then Security & restrictions, and allow Myra to install apps.",
      )
    }
  }

  /** The install was refused or cancelled. */
  fun installFailed(message: String) {
    mutableState.value = available?.let { UpdateState.Available(it, message) } ?: UpdateState.Failed(message)
  }

  /** Stops any work when the Updates screen is left. */
  fun cancel() {
    job?.cancel()
    mutableState.value = UpdateState.Idle
  }

  private fun apk() = File(folder, APK_NAME)

  private suspend fun guarded(work: suspend () -> Unit) {
    try {
      work()
    } catch (error: CancellationException) {
      throw error
    } catch (error: UpdateException) {
      mutableState.value = UpdateState.Failed(error.message!!)
    } catch (_: IOException) {
      mutableState.value = UpdateState.Failed("The update could not be downloaded. Check the TV's internet connection.")
    } catch (error: Exception) {
      mutableState.value = UpdateState.Failed(error.message ?: "The update did not work.")
    }
  }
}
