package com.mehedee.myra.tv.data.index

import com.mehedee.myra.tv.core.DirectoryException
import com.mehedee.myra.tv.core.DirectoryListing
import com.mehedee.myra.tv.core.DirectoryListingParser
import com.mehedee.myra.tv.core.MediaUrl
import com.mehedee.myra.tv.core.UrlBoundary
import java.io.IOException
import java.security.MessageDigest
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

internal data class FolderValidators(val etag: String?, val lastModified: String?, val hash: String)

internal sealed class Fetched {
  object Unchanged : Fetched()
  class Changed(val listing: DirectoryListing, val validators: FolderValidators) : Fetched()
}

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

  internal suspend fun fetch(url: String, boundary: UrlBoundary, known: FolderValidators?): Fetched {
    if (!boundary.contains(url)) throw DirectoryException.OutsideCategoryRoot()
    // Validators from an older parser version are not trusted.
    val usable = known?.takeIf { it.hash.startsWith(HASH_VERSION) }
    var target = url
    repeat(MAXIMUM_REDIRECTS + 1) {
      val request = Request.Builder().url(target).header("User-Agent", "Myra/1.0")
      usable?.etag?.let { tag -> request.header("If-None-Match", tag) }
      if (usable?.etag == null) usable?.lastModified?.let { request.header("If-Modified-Since", it) }
      val step = execute(request.build()) { response -> read(response, target, boundary, usable) }
      when (step) {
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

  private sealed class Step {
    class Done(val value: Fetched) : Step()
    class Redirect(val location: String) : Step()
  }

  private fun read(response: Response, url: String, boundary: UrlBoundary, known: FolderValidators?): Step {
    val code = response.code
    if (code == 304 && known != null) return Step.Done(Fetched.Unchanged)
    if (code in 300..399) {
      return Step.Redirect(response.header("Location") ?: throw DirectoryException.BadResponse(code))
    }
    if (!response.isSuccessful) throw DirectoryException.BadResponse(code)
    val body = response.body ?: throw DirectoryException.UnsupportedListing()
    val source = body.source()
    if (source.request(MAXIMUM_PAGE_BYTES + 1L)) throw IOException("The directory page is too large.")
    val bytes = source.buffer.readByteArray()
    val hash = HASH_VERSION + MessageDigest.getInstance("SHA-256").digest(bytes)
      .joinToString("") { "%02x".format(it) }
    if (known?.hash == hash) return Step.Done(Fetched.Unchanged)
    val listing = DirectoryListingParser.listing(DirectoryListingParser.decode(bytes), url, boundary)
    return Step.Done(
      Fetched.Changed(
        listing, FolderValidators(response.header("ETag"), response.header("Last-Modified"), hash),
      )
    )
  }

  private suspend fun <T> execute(request: Request, read: (Response) -> T): T =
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
    const val HASH_VERSION = "v2:"
    const val MAXIMUM_REDIRECTS = 5
    const val MAXIMUM_PAGE_BYTES = 6_000_000
  }
}
