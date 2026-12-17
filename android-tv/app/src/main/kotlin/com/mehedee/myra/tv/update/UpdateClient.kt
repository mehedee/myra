package com.mehedee.myra.tv.update

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

private const val LATEST_TV = "https://api.github.com/repos/mehedee/myra/releases/tags/tv-latest"
private const val METADATA_LIMIT = 1_000_000L
private const val APK_LIMIT = 200_000_000L
private const val REDIRECTS = 5

/**
 * Reads the rolling TV release. Redirects are followed by hand so that every address, the first
 * one included, passes [allowed].
 */
class UpdateClient(
  private val releaseUrl: String = LATEST_TV,
  private val allowed: (String) -> Boolean = ::allowedUrl,
) {
  private val http = OkHttpClient.Builder()
    .followRedirects(false)
    .followSslRedirects(false)
    .connectTimeout(20, TimeUnit.SECONDS)
    .readTimeout(30, TimeUnit.SECONDS)
    .build()

  /** The published version and where its APK is. */
  suspend fun latest(): Pair<VersionInfo, String> = withContext(Dispatchers.IO) {
    val assets = parseRelease(text(releaseUrl))
    parseVersion(text(assets.versionJson)) to assets.apk
  }

  /** Writes [url] to [target]; [progress] gets 0..1 when the size is known. */
  suspend fun download(url: String, target: File, progress: (Float) -> Unit) = withContext(Dispatchers.IO) {
    open(url).use { response ->
      val body = response.body!!
      val total = body.contentLength()
      var shown = -1
      target.outputStream().use { output ->
        copy(body.byteStream(), output, APK_LIMIT) { done ->
          val percent = if (total > 0) (done * 100 / total).toInt() else 0
          if (percent != shown) {
            shown = percent
            progress(percent / 100f)
          }
        }
      }
    }
  }

  private suspend fun text(url: String): String = open(url).use { response ->
    ByteArrayOutputStream().also { copy(response.body!!.byteStream(), it, METADATA_LIMIT) {} }
      .toByteArray().decodeToString()
  }

  private fun open(url: String): Response {
    var address = url
    repeat(REDIRECTS + 1) {
      if (!allowed(address)) throw UpdateException("The update server sent an address Myra does not trust.")
      val response = http.newCall(
        Request.Builder().url(address).header("User-Agent", "MyraTV").header("Accept", "*/*").build()
      ).execute()
      if (response.isSuccessful) return response
      val next = response.header("Location")?.let { response.request.url.resolve(it)?.toString() }
      response.close()
      if (response.code !in 300..399 || next == null) {
        throw UpdateException(
          when (response.code) {
            404 -> "No TV release is published yet."
            403, 429 -> "GitHub is limiting requests. Try again later."
            else -> "The update server answered ${response.code}."
          }
        )
      }
      address = next
    }
    throw UpdateException("The update server redirected too many times.")
  }

  private suspend fun copy(input: InputStream, output: OutputStream, limit: Long, read: (Long) -> Unit) {
    val chunk = ByteArray(64 * 1024)
    var done = 0L
    while (true) {
      coroutineContext.ensureActive()
      val count = input.read(chunk)
      if (count < 0) return
      done += count
      if (done > limit) throw IOException("The download is larger than expected.")
      output.write(chunk, 0, count)
      read(done)
    }
  }
}
