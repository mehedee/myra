package com.mehedee.myra.tv.data

import com.mehedee.myra.tv.core.EntertainmentArchive
import com.mehedee.myra.tv.data.archive.ImportMode
import com.mehedee.myra.tv.data.archive.ImportPreview
import com.mehedee.myra.tv.data.setup.SetupActions
import com.mehedee.myra.tv.data.setup.SetupOverview
import com.mehedee.myra.tv.data.setup.SetupServer
import com.mehedee.myra.tv.data.setup.SetupState
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.Socket
import java.net.URI

class SetupServerTest {
  private var time = 0L
  private val calls = ArrayList<String>()
  private val actions = object : SetupActions {
    override suspend fun overview() = SetupOverview(false, emptyList())
    override suspend fun setToken(token: String) { calls.add("token $token") }
    override suspend fun addSource(name: String, url: String) { calls.add("add $name $url") }
    override suspend fun removeSource(id: String) { calls.add("remove $id") }
    override suspend fun refreshAll() { calls.add("refresh") }
    override suspend fun importArchive(archive: EntertainmentArchive, mode: ImportMode) { calls.add("import $mode") }
    override fun preview(archive: EntertainmentArchive) = ImportPreview(1, 2, 3, 4, 5, 6, 7)
    override suspend fun exportArchive(): ByteArray {
      calls.add("export")
      return export.toByteArray()
    }
  }
  private val server = SetupServer(actions, { "<html>setup</html>".toByteArray() }, { "127.0.0.1" }, { time })
  private val started: SetupState = server.start()
  private val client = OkHttpClient()

  @After
  fun stop() = server.stop()

  private fun call(path: String, code: String?, body: RequestBody? = null, host: String? = null): Pair<Int, String> {
    val request = Request.Builder().url(started.url + path)
    code?.let { request.header("X-Myra-Code", it) }
    host?.let { request.header("Host", it) }
    body?.let { request.post(it) }
    return client.newCall(request.build()).execute().use { it.code to it.body!!.string() }
  }

  private fun wrong() = if (server.state.value!!.code == "000000") "000001" else "000000"
  private val token = FormBody.Builder().add("token", "abc").build()

  @Test
  fun wrongOrMissingCodeIsRejected() {
    assertEquals(401, call("api/token", wrong(), token).first)
    assertEquals(401, call("api/token", null, token).first)
    assertEquals(401, call("api/state", wrong()).first)
    assertEquals(401, call("api/import/preview", wrong(), "{}".toRequestBody()).first)
    assertTrue(calls.isEmpty())
  }

  @Test
  fun codeInHeaderOrFormRunsActions() {
    assertEquals(200, call("api/token", started.code, token).first)
    val form = FormBody.Builder().add("name", "A & B").add("url", "http://x/y/").build()
    assertEquals(200, call("api/sources?code=${started.code}", null, form).first)
    assertEquals(listOf("token abc", "add A & B http://x/y/"), calls)
    assertEquals("Added source A & B", server.state.value!!.lastAction)
    assertTrue(call("api/state", started.code).second.contains("\"tokenSet\":false"))
    assertTrue(call("", null).second.contains("setup"))
    assertEquals("${started.url}#${started.code}", server.qrUrl())
  }

  private val export = """{"schemaVersion":1,"sources":[],"personal":{"schemaVersion":1,"watchlist":[],"watched":[],
    "collections":[],"followed":[],"knownEpisodeIDs":[],"matchCorrections":{},"preferences":{"notifications":false},
    "history":{}}}"""

  private fun upload(): String {
    val preview = call("api/import/preview", started.code, export.toRequestBody("application/json".toMediaType()))
    assertTrue(preview.second, preview.second.contains("\"history\":3"))
    return Regex("\"token\":\"([0-9a-f]+)\"").find(preview.second)!!.groupValues[1]
  }

  private fun apply(token: String?): Int {
    val form = FormBody.Builder().add("mode", "merge")
    token?.let { form.add("token", it) }
    return call("api/import/apply", started.code, form.build()).first
  }

  @Test
  fun previewThenApply() {
    assertEquals(400, apply(null))
    val token = upload()
    assertTrue(calls.isEmpty())
    assertEquals(400, apply(null))
    assertEquals(200, apply(token))
    assertEquals(listOf("import MERGE"), calls)
  }

  @Test
  fun applyOnlyTakesTheLatestPreview() {
    val first = upload()
    val second = upload()
    assertNotEquals(first, second)
    assertEquals(400, apply(first))
    assertTrue(calls.isEmpty())
    assertEquals(200, apply(second))
  }

  /** Sends only the headers, so the answer must come without the server waiting for a body. */
  private fun headersOnly(code: String, length: Long): String =
    Socket("127.0.0.1", URI(started.url).port).use { socket ->
      socket.soTimeout = 3_000
      socket.getOutputStream().write(
        ("POST /api/import/preview HTTP/1.1\r\nHost: 127.0.0.1:${socket.port}\r\nX-Myra-Code: $code\r\n" +
          "Content-Type: application/json\r\nContent-Length: $length\r\n\r\n").toByteArray()
      )
      socket.getInputStream().readBytes().decodeToString()
    }

  @Test
  fun refusalsAnswerAndCloseWithoutReadingTheBody() {
    assertTrue(headersOnly(wrong(), 19_000_000).startsWith("HTTP/1.1 401"))
    assertTrue(headersOnly(started.code, Long.MAX_VALUE).startsWith("HTTP/1.1 413"))
    assertTrue(calls.isEmpty())
  }

  @Test
  fun requestsWithoutACodeAreNotCountedAsGuesses() {
    repeat(10) {
      assertEquals(404, call("favicon.ico", null).first)
      assertEquals(401, call("api/state", null).first)
    }
    assertEquals(started.code, server.state.value!!.code)
    assertEquals(200, call("api/state", started.code).first)
  }

  @Test
  fun largeUploadIsRefused() {
    val big = ByteArray(20_000_001).toRequestBody("application/json".toMediaType())
    val result = runCatching { call("api/import/preview", started.code, big) }
    // The server may close the connection before the phone has sent everything.
    assertTrue(result.getOrNull()?.first == 413 || result.isFailure)
    assertTrue(calls.isEmpty())
  }

  @Test
  fun repeatedWrongCodesLockAndChangeTheCode() {
    repeat(5) { call("api/state", wrong()) }
    val next = server.state.value!!.code
    assertNotEquals(started.code, next)
    assertEquals(429, call("api/state", next).first)
    time += 31_000
    assertEquals(200, call("api/state", next).first)
  }

  @Test
  fun otherHostNamesAreRefused() {
    assertEquals(403, call("api/state", started.code, host = "evil.example").first)
  }

  @Test
  fun backupNeedsTheCodeAndDownloadsAsAFile() {
    assertEquals(401, call("api/export", wrong()).first)
    assertEquals(401, call("api/export", null).first)
    assertTrue(calls.isEmpty())
    val request = Request.Builder().url("${started.url}api/export?code=${started.code}").build()
    client.newCall(request).execute().use {
      assertEquals(200, it.code)
      assertEquals("no-store", it.header("Cache-Control"))
      val name = it.header("Content-Disposition")!!
      assertTrue(name, Regex("attachment; filename=\"myra-tv-backup-\\d{4}-\\d{2}-\\d{2}-\\d{4}\\.json\"").matches(name))
      assertEquals(export, it.body!!.string())
    }
    assertEquals(listOf("export"), calls)
    assertEquals("Backup downloaded", server.state.value!!.lastAction)
  }

  @Test
  fun stopClearsState() {
    server.stop()
    assertNull(server.state.value)
    assertNull(server.qrUrl())
  }
}
