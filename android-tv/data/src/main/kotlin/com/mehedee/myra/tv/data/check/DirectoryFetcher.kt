package com.mehedee.myra.tv.data.check

import com.mehedee.myra.tv.core.DirectoryException
import com.mehedee.myra.tv.core.DirectoryListing
import com.mehedee.myra.tv.core.DirectoryListingParser
import com.mehedee.myra.tv.core.MediaUrl
import com.mehedee.myra.tv.core.UrlBoundary
import java.io.IOException
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/**
 * Fetches directory pages. The dispatcher allows two calls at a time for the whole process, and a
 * page is read and parsed inside the call, so at most two pages are ever in memory.
 */
class DirectoryFetcher(base: OkHttpClient = OkHttpClient()) {
  private val client =
    base.newBuilder()
      .dispatcher(Dispatcher().apply { maxRequests = 2; maxRequestsPerHost = 2 })
      // Redirects are followed by hand, so a target outside the source is never requested.
      .followRedirects(false)
      .followSslRedirects(false)
      .connectTimeout(10, TimeUnit.SECONDS)
      .readTimeout(30, TimeUnit.SECONDS)
      .callTimeout(60, TimeUnit.SECONDS)
      .build()
  private val probe = client.newBuilder().callTimeout(5, TimeUnit.SECONDS).build()

  /** [zone] is the one the server's dates are read in. */
  suspend fun fetch(url: String, boundary: UrlBoundary, zone: ZoneId): DirectoryListing {
    if (!boundary.contains(url)) throw DirectoryException.OutsideCategoryRoot()
    var target = url
    repeat(MAXIMUM_REDIRECTS + 1) {
      val request = Request.Builder().url(target).header("User-Agent", "Myra/1.0").build()
      when (val step = execute(request) { response -> read(response, target, boundary, zone) }) {
        is Step.Done -> return step.value
        is Step.Redirect -> {
          val next = MediaUrl.parse(target)?.resolve(step.location)?.toString()
          if (next == null || !boundary.contains(next)) throw DirectoryException.OutsideCategoryRoot()
          target = next
        }
      }
    }
    throw DirectoryException.BadResponse(310)
  }

  /** One small request: does the server answer at all? Any HTTP status counts. */
  suspend fun answers(url: String): Boolean = try {
    val request = Request.Builder().url(url).header("User-Agent", "Myra/1.0").head().build()
    execute(request, probe) { true }
  } catch (_: IOException) {
    false
  }

  private sealed class Step {
    class Done(val value: DirectoryListing) : Step()
    class Redirect(val location: String) : Step()
  }

  private fun read(response: Response, url: String, boundary: UrlBoundary, zone: ZoneId): Step {
    val code = response.code
    if (code in 300..399) {
      return Step.Redirect(response.header("Location") ?: throw DirectoryException.BadResponse(code))
    }
    if (!response.isSuccessful) throw DirectoryException.BadResponse(code)
    val source = (response.body ?: throw DirectoryException.UnsupportedListing()).source()
    if (source.request(MAXIMUM_PAGE_BYTES + 1L)) throw IOException("The directory page is too large.")
    val html = DirectoryListingParser.decode(source.buffer.readByteArray())
    return Step.Done(DirectoryListingParser.listing(html, url, boundary, zone))
  }

  private suspend fun <T> execute(request: Request, client: OkHttpClient = this.client, read: (Response) -> T): T =
    suspendCancellableCoroutine { continuation ->
      val call = client.newCall(request)
      continuation.invokeOnCancellation { call.cancel() }
      call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
          if (continuation.isActive) continuation.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
          val result = try {
            Result.success(response.use(read))
          } catch (error: Exception) {
            Result.failure(error)
          }
          if (!continuation.isActive) return
          result.fold({ continuation.resume(it) }, { continuation.resumeWithException(it) })
        }
      })
    }

  private companion object {
    const val MAXIMUM_REDIRECTS = 5
    const val MAXIMUM_PAGE_BYTES = 6_000_000
  }
}
