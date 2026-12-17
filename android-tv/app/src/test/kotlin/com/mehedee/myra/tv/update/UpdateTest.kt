package com.mehedee.myra.tv.update

import android.content.Intent
import android.content.pm.PackageInstaller
import androidx.test.core.app.ApplicationProvider
import com.mehedee.myra.tv.MyraApplication
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** Any well-formed checksum. */
private const val SHA = "0a5f8cd6b1d07b91e2a4a4a1b0a3c6f0c9a59f3a5f1c6f9b0d2e7a1c5b6d7e8f"

@RunWith(RobolectricTestRunner::class)
class UpdateTest {
  @get:Rule val folder = TemporaryFolder()
  private val server = MockWebServer()

  @After fun close() = server.shutdown()

  private fun version(code: Long = 200, sha: String = SHA) =
    """{"versionName":"0.2.0","versionCode":$code,"sha256":"$sha","apk":"MyraTV.apk"}"""

  @Test fun onlyAHigherVersionCodeIsNewer() {
    val info = parseVersion(version(200))
    assertTrue(info.isNewerThan(100))
    assertFalse(info.isNewerThan(200))
    assertFalse(info.isNewerThan(10_000))
  }

  @Test fun versionJsonIsReadAndBadOnesRefused() {
    assertEquals(VersionInfo("0.2.0", 200, SHA, "MyraTV.apk"), parseVersion(version()))
    val bad = listOf(
      "", "[]", "{}", version(0), version(sha = "abc"),
      version().replace("0.2.0", "0.2"), version().replace("MyraTV.apk", "../x.apk"),
      version().replace("200", "\"200\""),
    )
    for (text in bad) assertThrows(text, UpdateException::class.java) { parseVersion(text) }
  }

  @Test fun releaseAssetsAreFoundByName() {
    fun asset(name: String) = """{"name":"$name","browser_download_url":"https://github.com/$name"}"""
    val assets = parseRelease("""{"assets":[${asset("version.json")},${asset("MyraTV.apk")}]}""")
    assertEquals(ReleaseAssets("https://github.com/version.json", "https://github.com/MyraTV.apk"), assets)
    assertThrows(UpdateException::class.java) { parseRelease("""{"assets":[${asset("version.json")}]}""") }
    assertThrows(UpdateException::class.java) { parseRelease("""{"message":"Not Found"}""") }
  }

  @Test fun onlyHttpsGitHubReleaseHostsAreAllowed() {
    for (url in listOf(
      "https://api.github.com/repos/mehedee/myra/releases/tags/tv-latest",
      "https://github.com/mehedee/myra/releases/download/tv-latest/MyraTV.apk",
      "https://objects.githubusercontent.com/a?x=1",
      "https://release-assets.githubusercontent.com/a?x=1",
    )) assertTrue(url, allowedUrl(url))
    for (url in listOf(
      "http://github.com/a", "https://evil.example/a", "https://github.com.evil.example/a",
      "https://raw.githubusercontent.com/a", "https://user@github.com/a", "https://github.com:8443/a",
      "file:///sdcard/a", "not a url",
    )) assertFalse(url, allowedUrl(url))
  }

  @Test fun aChecksumMismatchDeletesTheDownload() {
    val file = folder.newFile().apply { writeText("new myra") }
    verifyDownload(file, sha256(file))
    assertTrue(file.exists())
    assertThrows(UpdateException::class.java) { verifyDownload(file, "0".repeat(64)) }
    assertFalse(file.exists())
  }

  @Test fun aRedirectOffTheAllowListIsNotFollowed() {
    server.enqueue(MockResponse().setResponseCode(302).addHeader("Location", "http://evil.invalid/x"))
    val start = server.url("/release").toString()
    val client = UpdateClient(start) { it == start }
    val error = assertThrows(UpdateException::class.java) { runBlocking { client.latest() } }
    assertTrue(error.message!!.contains("does not trust"))
    assertEquals(1, server.requestCount)
  }

  private class FakePlatform(var allowed: Boolean = true) : UpdatePlatform {
    var installed: String? = null
    val files = mutableListOf<File>()
    /** While set, the copy into the session does not finish. */
    @Volatile var copying: CountDownLatch? = null
    override val versionCode = 100L
    override val versionName = "0.1.0"
    override fun canInstall() = allowed
    override fun openInstallSettings() = true
    override fun install(apk: File, onSession: (Int) -> Unit) {
      files += apk
      onSession(files.size)
      copying?.await(10, TimeUnit.SECONDS)
      installed = apk.readText()
    }
  }

  private fun publish(sha: String) {
    val base = server.url("/").toString()
    server.enqueue(MockResponse().setBody(
      """{"assets":[{"name":"version.json","browser_download_url":"${base}v"},
        {"name":"MyraTV.apk","browser_download_url":"${base}a"}]}"""
    ))
    server.enqueue(MockResponse().setResponseCode(302).addHeader("Location", "/moved"))
    server.enqueue(MockResponse().setBody(version(sha = sha)))
    server.enqueue(MockResponse().setBody("new myra"))
  }

  private fun updater(platform: UpdatePlatform, io: CoroutineDispatcher = Dispatchers.Unconfined) = Updater(
    UpdateClient(server.url("/release").toString()) { true }, platform, folder.root,
    CoroutineScope(Dispatchers.Unconfined), io,
  )

  private fun waitUntil(condition: () -> Boolean) = runBlocking {
    withTimeout(10_000) { while (!condition()) delay(10) }
  }

  private fun downloads() = folder.root.listFiles().orEmpty().filter { it.name.startsWith("update-") }

  /** An updater that has checked and is ready to install. */
  private fun ready(platform: FakePlatform, io: CoroutineDispatcher = Dispatchers.Unconfined): Updater {
    publish(sha256(folder.newFile().apply { writeText("new myra") }))
    return updater(platform, io).apply {
      check()
      await { it is UpdateState.Available }
    }
  }

  private fun Updater.await(match: (UpdateState) -> Boolean) = runBlocking {
    withTimeout(10_000) { state.first(match) }
  }

  @Test fun checkThenInstallVerifiesAndDeletesTheApk() {
    val expected = sha256(folder.newFile().apply { writeText("new myra") })
    publish(expected)
    val platform = FakePlatform(allowed = false)
    val updater = updater(platform)
    assertEquals(UpdateState.Idle, updater.state.value)
    assertEquals(0, server.requestCount)
    updater.check()
    updater.await { it is UpdateState.Available }
    updater.install()
    assertTrue(updater.state.value is UpdateState.NeedsPermission)
    platform.allowed = true
    updater.install()
    updater.await { it is UpdateState.Installing }
    waitUntil { !updater.busy.value }
    assertEquals(emptyList<File>(), downloads())
    assertEquals("new myra", platform.installed)
    updater.installFailed(installMessage(PackageInstaller.STATUS_FAILURE_CONFLICT, "INSTALL_FAILED_UPDATE_INCOMPATIBLE"))
    assertTrue((updater.state.value as UpdateState.Available).message!!.contains("different key"))
  }

  @Test fun aWrongChecksumNeverReachesTheInstaller() {
    publish("0".repeat(64))
    val platform = FakePlatform()
    val updater = updater(platform)
    updater.check()
    updater.await { it is UpdateState.Available }
    updater.install()
    updater.await { it is UpdateState.Failed }
    assertEquals(null, platform.installed)
    waitUntil { !updater.busy.value }
    assertEquals(emptyList<File>(), downloads())
  }

  @Test fun noSecondTryStartsWhileTheSessionCopyRuns() {
    val platform = FakePlatform()
    val copy = CountDownLatch(1).also { platform.copying = it }
    val updater = ready(platform, Dispatchers.IO)
    updater.install()
    updater.await { it is UpdateState.Installing }
    waitUntil { platform.files.size == 1 }
    assertTrue(updater.busy.value)
    updater.install()
    assertTrue(updater.state.value is UpdateState.Installing)
    assertEquals(1, platform.files.size)

    // Leaving and checking again waits for the copy, and leaves its file alone.
    updater.cancel()
    publish("0".repeat(64))
    updater.check()
    assertEquals(UpdateState.Checking, updater.state.value)
    assertTrue(platform.files[0].exists())

    copy.countDown()
    updater.await { it is UpdateState.Available }
    assertEquals("new myra", platform.installed)
    assertFalse(platform.files[0].exists())
    assertFalse(updater.busy.value)
  }

  @Test fun everyTryHasItsOwnFile() {
    val platform = FakePlatform()
    val updater = ready(platform)
    updater.install()
    waitUntil { !updater.busy.value }
    val other = File(folder.root, "update-other.apk").apply { writeText("another try's file") }
    server.enqueue(MockResponse().setBody("new myra"))
    updater.install()
    waitUntil { platform.files.size == 2 && !updater.busy.value }
    assertTrue(platform.files[0].name != platform.files[1].name)
    assertTrue(other.exists())
  }

  @Test fun aQuestionThatArrivesInTheBackgroundWaitsForMyra() {
    val platform = FakePlatform()
    val updater = ready(platform)
    updater.install()
    waitUntil { !updater.busy.value }
    var shown = 0
    updater.paused()
    updater.confirmationNeeded(1) { shown++; true }
    assertTrue(updater.state.value is UpdateState.AwaitingConfirmation)
    assertEquals(0, shown)
    updater.resumed()
    assertEquals(1, shown)
    // Closing the question resumes Myra again: only Continue opens it a second time.
    updater.paused()
    updater.resumed()
    assertEquals(1, shown)
    updater.confirm()
    assertEquals(2, shown)
    // A late result of an older session changes nothing.
    updater.installFailed("old", sessionId = 99)
    assertTrue(updater.state.value is UpdateState.AwaitingConfirmation)
    updater.installFailed("The install was cancelled.", sessionId = 1)
    assertEquals("The install was cancelled.", (updater.state.value as UpdateState.Available).message)
    updater.confirm()
    assertEquals(2, shown)
  }

  @Test fun aQuestionInFrontOpensAtOnceAndAFailureToOpenItIsReported() {
    val updater = updater(FakePlatform())
    updater.resumed()
    var shown = 0
    updater.confirmationNeeded(7) { shown++; true }
    assertEquals(1, shown)
    updater.confirmationNeeded(8) { false }
    assertTrue(updater.state.value is UpdateState.Failed)
  }

  @Test fun theReceiverStartsNoActivityWhileMyraIsInTheBackground() {
    val app = ApplicationProvider.getApplicationContext<MyraApplication>()
    InstallReceiver().onReceive(
      app,
      Intent()
        .putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_PENDING_USER_ACTION)
        .putExtra(Intent.EXTRA_INTENT, Intent("test.CONFIRM")),
    )
    assertTrue(app.updater.state.value is UpdateState.AwaitingConfirmation)
    assertEquals(null, shadowOf(app).nextStartedActivity)
    app.updater.resumed()
    assertEquals("test.CONFIRM", shadowOf(app).nextStartedActivity.action)
  }

  @Test fun onlyASignatureMismatchAdvisesRemovingMyra() {
    val conflict = PackageInstaller.STATUS_FAILURE_CONFLICT
    for (detail in listOf(
      "INSTALL_FAILED_UPDATE_INCOMPATIBLE: Existing package signatures do not match newer version; ignoring!",
      "INSTALL_PARSE_FAILED_INCONSISTENT_CERTIFICATES",
    )) assertTrue(detail, installMessage(conflict, detail).contains("different key"))
    val other = installMessage(conflict, "INSTALL_FAILED_DUPLICATE_PERMISSION")
    assertEquals("Android refused the update: INSTALL_FAILED_DUPLICATE_PERMISSION", other)
    assertEquals("Android refused the update.", installMessage(conflict, null))
    assertEquals(
      "Android refused the update: INSTALL_PARSE_FAILED_NO_CERTIFICATES",
      installMessage(PackageInstaller.STATUS_FAILURE_INVALID, "INSTALL_PARSE_FAILED_NO_CERTIFICATES"),
    )
  }
}
