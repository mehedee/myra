package com.mehedee.myra.tv.update

import java.io.File
import java.net.URI
import java.security.MessageDigest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/** A failure with a message the Updates screen can show as it is. */
class UpdateException(message: String) : Exception(message)

/** What `version.json` of a release says. */
data class VersionInfo(val versionName: String, val versionCode: Long, val sha256: String, val apk: String)

/** Where a release's two files are. */
data class ReleaseAssets(val versionJson: String, val apk: String)

const val APK_NAME = "MyraTV.apk"
private const val VERSION_NAME = "version.json"
private const val BROKEN = "The update information could not be read."

/** GitHub and the hosts it redirects release downloads to. */
private val HOSTS = setOf(
  "api.github.com",
  "github.com",
  "objects.githubusercontent.com",
  "release-assets.githubusercontent.com",
)

/** HTTPS only, on the standard port, without a user, on a GitHub release host. */
fun allowedUrl(url: String): Boolean {
  val uri = runCatching { URI(url) }.getOrNull() ?: return false
  return uri.scheme.equals("https", true) && uri.host?.lowercase() in HOSTS &&
    uri.rawUserInfo == null && (uri.port == -1 || uri.port == 443)
}

private fun JsonElement?.text() = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun parseObject(json: String): JsonObject = Json.parseToJsonElement(json).jsonObject

/** Reads a GitHub release and picks the two assets the updater needs. */
fun parseRelease(json: String): ReleaseAssets {
  val assets = try {
    parseObject(json)["assets"]!!.jsonArray.associate {
      val asset = it.jsonObject
      asset["name"].text() to asset["browser_download_url"].text()
    }
  } catch (_: RuntimeException) {
    throw UpdateException(BROKEN)
  }
  val version = assets[VERSION_NAME]
  val apk = assets[APK_NAME]
  if (version == null || apk == null) throw UpdateException("The published release is incomplete. Try again later.")
  return ReleaseAssets(version, apk)
}

fun parseVersion(json: String): VersionInfo {
  val value = try {
    parseObject(json)
  } catch (_: RuntimeException) {
    throw UpdateException(BROKEN)
  }
  val name = value["versionName"].text()?.takeIf { it.matches(Regex("""\d+\.\d+\.\d+""")) }
  val code = (value["versionCode"] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toLongOrNull()?.takeIf { it > 0 }
  val sha = value["sha256"].text()?.lowercase()?.takeIf { it.matches(Regex("[0-9a-f]{64}")) }
  val apk = value["apk"].text()?.takeIf { it == APK_NAME }
  if (name == null || code == null || sha == null || apk == null) throw UpdateException(BROKEN)
  return VersionInfo(name, code, sha, apk)
}

fun VersionInfo.isNewerThan(installedCode: Long) = versionCode > installedCode

fun sha256(file: File): String {
  val digest = MessageDigest.getInstance("SHA-256")
  file.inputStream().use { input ->
    val chunk = ByteArray(64 * 1024)
    while (true) {
      val count = input.read(chunk)
      if (count < 0) break
      digest.update(chunk, 0, count)
    }
  }
  return digest.digest().joinToString("") { "%02x".format(it) }
}

/** Deletes [file] and throws unless it is exactly the file the release describes. */
fun verifyDownload(file: File, expected: String) {
  if (sha256(file).equals(expected, ignoreCase = true)) return
  file.delete()
  throw UpdateException("The download does not match the published checksum, so it was deleted. Try again.")
}
