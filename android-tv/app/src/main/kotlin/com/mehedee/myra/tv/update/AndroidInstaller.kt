package com.mehedee.myra.tv.update

import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.mehedee.myra.tv.MyraApplication
import java.io.File

/** [UpdatePlatform] over [PackageInstaller]. */
class AndroidInstaller(private val context: Context) : UpdatePlatform {
  private val info get() = context.packageManager.getPackageInfo(context.packageName, 0)

  @Suppress("DEPRECATION")
  override val versionCode: Long
    get() = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()

  override val versionName: String get() = info.versionName.orEmpty()

  override fun canInstall() = context.packageManager.canRequestPackageInstalls()

  override fun openInstallSettings(): Boolean = try {
    context.startActivity(
      Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    )
    true
  } catch (_: ActivityNotFoundException) {
    false
  }

  override fun install(apk: File, onSession: (Int) -> Unit) {
    val installer = context.packageManager.packageInstaller
    val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
    params.setAppPackageName(context.packageName)
    params.setSize(apk.length())
    val id = installer.createSession(params)
    onSession(id)
    // Sessions left by an earlier try would pile up.
    installer.mySessions.filter { it.sessionId != id }.forEach { runCatching { installer.abandonSession(it.sessionId) } }
    try {
      installer.openSession(id).use { session ->
        session.openWrite(APK_NAME, 0, apk.length()).use { output ->
          apk.inputStream().use { it.copyTo(output) }
          session.fsync(output)
        }
        // The system fills in the result, so the intent must be mutable; it names our receiver only.
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
          if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
        val result = PendingIntent.getBroadcast(context, id, Intent(context, InstallReceiver::class.java), flags)
        session.commit(result.intentSender)
      }
    } catch (error: Exception) {
      runCatching { installer.abandonSession(id) }
      throw error
    }
  }
}

/** Android's words for "the new APK is signed with another key than the installed one". */
private val SIGNATURE_MISMATCH = Regex(
  "UPDATE_INCOMPATIBLE|INCONSISTENT_CERTIFICATES|signatures? (do|does) not match|(signature|certificate) mismatch",
  RegexOption.IGNORE_CASE,
)

/** What to tell the viewer about a [PackageInstaller] status. */
fun installMessage(status: Int, detail: String?): String = when {
  status == PackageInstaller.STATUS_FAILURE_ABORTED -> "The install was cancelled."
  SIGNATURE_MISMATCH.containsMatchIn(detail.orEmpty()) ->
    "Android refused the update because it is signed with a different key than the installed Myra. " +
      "Back up to your phone, remove Myra, then install the new version."
  status == PackageInstaller.STATUS_FAILURE_STORAGE -> "The TV does not have enough free space for the update."
  else -> "Android refused the update" + if (detail.isNullOrBlank()) "." else ": $detail"
}

/** Gets the result of an install session. */
class InstallReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    val updater = (context.applicationContext as? MyraApplication)?.updater ?: return
    val session = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
    when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
      PackageInstaller.STATUS_SUCCESS -> Unit
      PackageInstaller.STATUS_PENDING_USER_ACTION -> {
        @Suppress("DEPRECATION")
        val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
        if (confirm == null) {
          updater.installFailed(installMessage(PackageInstaller.STATUS_FAILURE, null), session)
          return
        }
        val app = context.applicationContext
        updater.confirmationNeeded(session) {
          runCatching { app.startActivity(Intent(confirm).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
        }
      }
      else -> updater.installFailed(installMessage(status, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)), session)
    }
  }
}
