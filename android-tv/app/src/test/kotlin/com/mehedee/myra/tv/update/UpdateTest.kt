package com.mehedee.myra.tv.update

import android.content.pm.PackageInstaller
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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
    override val versionCode = 100L
    override val versionName = "0.1.0"
    override fun canInstall() = allowed
    override fun openInstallSettings() = true
    override fun install(apk: File) {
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

  private fun updater(platform: UpdatePlatform) = Updater(
    UpdateClient(server.url("/release").toString()) { true }, platform, folder.root,
    CoroutineScope(Dispatchers.Unconfined), Dispatchers.Unconfined,
  )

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
    runBlocking { withTimeout(10_000) { while (File(folder.root, APK_NAME).exists()) kotlinx.coroutines.delay(10) } }
    assertEquals("new myra", platform.installed)
    updater.installFailed(installMessage(PackageInstaller.STATUS_FAILURE_CONFLICT, null))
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
    assertFalse(File(folder.root, APK_NAME).exists())
  }
}
