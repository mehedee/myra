package com.mehedee.myra.tv.update

import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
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
  /** Android wants a yes from the viewer before it installs. */
  data class AwaitingConfirmation(val version: VersionInfo?) : UpdateState
  data class Failed(val message: String) : UpdateState
}

/** What the updater needs from Android. */
interface UpdatePlatform {
  val versionCode: Long
  val versionName: String
  fun canInstall(): Boolean
  /** Opens the "Install unknown apps" setting. False when this TV has no such screen. */
  fun openInstallSettings(): Boolean
  /**
   * Copies [apk] into an install session and commits it. [onSession] gets the session's id first.
   * Results reach [Updater.confirmationNeeded] and [Updater.installFailed].
   */
  fun install(apk: File, onSession: (Int) -> Unit)
}

private const val PREFIX = "update-"

private const val PERMISSION =
  "Allow Myra to install apps: open Settings, turn on Myra under \"Install unknown apps\", then come back and choose Install."

/** No session yet for the current try, so no result belongs to it. */
private const val NO_SESSION = -1

/**
 * Checks for, downloads and installs a new Myra. Nothing runs until [check] or [install] is called
 * from a button. Calls must come from the main thread.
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

  private val mutableBusy = MutableStateFlow(false)
  /** True until an install try has wholly ended, the copy into Android's session included. */
  val busy: StateFlow<Boolean> = mutableBusy.asStateFlow()

  private var checkJob: Job? = null
  private var installJob: Job? = null
  private var apkUrl = ""
  private var available: VersionInfo? = null

  private var foreground = false
  private var confirmation: (() -> Boolean)? = null
  private var confirmationShown = false
  /** The session of the latest try; null in a new process, which accepts any result. */
  @Volatile private var session: Int? = null

  fun check() {
    checkJob?.cancel()
    val previous = installJob?.apply { cancel() }
    confirmation = null
    mutableState.value = UpdateState.Checking
    checkJob = scope.launch {
      guarded {
        previous?.join()
        withContext(io) { deleteLeftovers() }
        val (version, url) = client.latest()
        apkUrl = url
        available = version.takeIf { it.isNewerThan(platform.versionCode) }
        mutableState.value = available?.let { UpdateState.Available(it) } ?: UpdateState.UpToDate(platform.versionName)
      }
    }
  }

  fun install() {
    val version = available ?: return
    if (mutableState.value is UpdateState.Checking || installJob?.isCompleted == false) return
    if (!platform.canInstall()) {
      mutableState.value = UpdateState.NeedsPermission(version, PERMISSION)
      return
    }
    confirmation = null
    session = session?.let { NO_SESSION }
    mutableBusy.value = true
    mutableState.value = UpdateState.Downloading(version, 0f)
    val started = scope.launch {
      guarded {
        var file: File? = null
        try {
          // A file of this try's own, so no other try can write or delete it.
          val apk = withContext(io) {
            folder.mkdirs()
            File.createTempFile(PREFIX, ".apk", folder).also { file = it }
          }
          val download = currentCoroutineContext().job
          client.download(apkUrl, apk) { if (download.isActive) mutableState.value = UpdateState.Downloading(version, it) }
          withContext(io) { verifyDownload(apk, version.sha256) }
          mutableState.value = UpdateState.Installing(version)
          withContext(io) { platform.install(apk) { session = it } }
        } finally {
          // The install session holds its own copy.
          file?.delete()
        }
      }
    }
    installJob = started
    started.invokeOnCompletion { mutableBusy.value = false }
  }

  fun openInstallSettings() {
    val version = available ?: return
    if (!platform.openInstallSettings()) {
      mutableState.value = UpdateState.NeedsPermission(
        version, "Open the TV's Settings, then Apps, then Security & restrictions, and allow Myra to install apps.",
      )
    }
  }

  /**
   * Android asks the viewer to confirm. [show] opens its question and says whether it could. An app
   * in the background may not open it, so it then waits until Myra is in front again.
   */
  fun confirmationNeeded(sessionId: Int, show: () -> Boolean) {
    if (isStale(sessionId)) return
    confirmation = show
    confirmationShown = false
    mutableState.value = UpdateState.AwaitingConfirmation(available)
    if (foreground) confirm()
  }

  /** Opens Android's question, the first time or again. */
  fun confirm() {
    val show = confirmation ?: return
    confirmationShown = true
    if (!show()) installFailed("Android could not show the install question. Try again.")
  }

  fun resumed() {
    foreground = true
    // Only once: closing the question resumes Myra, which must not open it again by itself.
    if (!confirmationShown) confirm()
  }

  fun paused() {
    foreground = false
  }

  /** The install was refused or cancelled. A result of an earlier try's session is ignored. */
  fun installFailed(message: String, sessionId: Int? = null) {
    if (sessionId != null && isStale(sessionId)) return
    confirmation = null
    mutableState.value = available?.let { UpdateState.Available(it, message) } ?: UpdateState.Failed(message)
  }

  /** Stops any work when the Updates screen is left. */
  fun cancel() {
    checkJob?.cancel()
    installJob?.cancel()
    confirmation = null
    mutableState.value = UpdateState.Idle
  }

  private fun isStale(sessionId: Int) = sessionId >= 0 && session.let { it != null && it != sessionId }

  /** Downloads left by a process that ended mid-way. Called only while no try is running. */
  private fun deleteLeftovers() {
    folder.listFiles { file -> file.name.startsWith(PREFIX) || file.name == APK_NAME }?.forEach { it.delete() }
  }

  private suspend fun guarded(work: suspend () -> Unit) {
    try {
      work()
    } catch (error: CancellationException) {
      throw error
    } catch (error: UpdateException) {
      fail(error.message!!)
    } catch (_: IOException) {
      fail("The update could not be downloaded. Check the TV's internet connection.")
    } catch (error: Exception) {
      fail(error.message ?: "The update did not work.")
    }
  }

  private suspend fun fail(message: String) {
    // A try that was left or replaced must not change the screen.
    currentCoroutineContext().ensureActive()
    mutableState.value = UpdateState.Failed(message)
  }
}
