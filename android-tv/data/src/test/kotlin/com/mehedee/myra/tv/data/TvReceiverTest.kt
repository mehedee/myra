package com.mehedee.myra.tv.data

import com.mehedee.myra.tv.data.receive.PairedMac
import com.mehedee.myra.tv.data.receive.PairedMacs
import com.mehedee.myra.tv.data.receive.PairingMath
import com.mehedee.myra.tv.data.receive.Transfer
import com.mehedee.myra.tv.data.receive.TvReceiver
import com.mehedee.myra.tv.data.receive.hex
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.util.Base64
import java.util.Locale
import java.util.UUID
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

class MemoryMacs : PairedMacs {
  val keys = HashMap<String, ByteArray>()
  private val names = HashMap<String, PairedMac>()
  override fun key(id: String) = keys[id]
  override fun all() = names.values.toList()
  override fun save(mac: PairedMac, key: ByteArray) { names[mac.id] = mac; keys[mac.id] = key }
  override fun remove(id: String) { names.remove(id); keys.remove(id) }
}

@RunWith(RobolectricTestRunner::class)
class TvReceiverTest {
  private val test = TestLibrary()
  private val macs = MemoryMacs()
  private val receiver = TvReceiver(test.library, macs, UUID.randomUUID().toString(), { "Sony" }, { "127.0.0.1" }, { test.now[0] }, 0)
  private val port = receiver.start()!!
  private val client = OkHttpClient()
  private val mac = UUID.randomUUID().toString()

  @After fun close() = receiver.stop()

  private fun call(request: Request.Builder): JsonObject =
    client.newCall(request.build()).execute().use { Json.parseToJsonElement(it.body!!.string()).jsonObject }
  private fun url(path: String) = Request.Builder().url("http://127.0.0.1:$port$path")
  private fun hello() = call(url("/v1/hello"))
  private fun JsonObject.text(key: String) = this[key]?.jsonPrimitive?.content
  private fun ByteArray.sha() = MessageDigest.getInstance("SHA-256").digest(this).hex()
  private fun bytes(hex: String) = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

  private fun pair(code: String): JsonObject {
    val own = PairingMath.newPair(SecureRandom())
    val public = PairingMath.encode(own.public as ECPublicKey)
    val tv = Base64.getDecoder().decode(hello().text("publicKey"))
    val key = PairingMath.sharedKey(PairingMath.agree(own, tv)!!, code, public, tv)
    val proof = PairingMath.hmac(key, "mac".toByteArray()).hex()
    val body = """{"mac":"$mac","name":"My Mac","publicKey":"${Base64.getEncoder().encodeToString(public)}","proof":"$proof"}"""
    val answer = call(url("/v1/pair").post(body.toRequestBody()))
    if (answer.text("ok") == "true") {
      assertEquals(PairingMath.hmac(key, "tv".toByteArray()).hex(), answer.text("proof"))
      assertEquals(PairingMath.hmac(key, "key".toByteArray()).hex(), macs.keys.getValue(mac).hex())
    }
    return answer
  }

  private fun paired() {
    receiver.startPairing()
    assertEquals("true", pair(receiver.state.value.code!!).text("ok"))
  }

  private fun signed(
    method: String, path: String, body: ByteArray, build: String = "", size: String = "", nonce: String = hello().text("nonce")!!,
    sent: ByteArray = body,
  ): Request.Builder {
    val message = listOf(method, path, nonce, body.sha(), build, size).joinToString("\n")
    val request = url(path).header("X-Myra-Mac", mac).header("X-Myra-Nonce", nonce).header("X-Myra-SHA256", body.sha())
      .header("X-Myra-Signature", PairingMath.hmac(macs.keys[mac] ?: ByteArray(1), message.toByteArray()).hex())
    if (build.isNotEmpty()) request.header("X-Myra-Build", build).header("X-Myra-Size", size)
    return if (method == "GET") request else request.method(method, sent.toRequestBody())
  }

  private fun library(vararg names: String): Triple<String, ByteArray, Long> {
    val file = File(test.folder, "made.db")
    val build = makeLibrary(file, names.map { Film("x/", "$it.2001.mkv") })
    return Triple(build, sealed(gzip(file.readBytes())), file.length())
  }
  private fun gzip(data: ByteArray) = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(data) } }.toByteArray()
  /** `iv || AES-256-CTR`, as the Mac sends it. */
  private fun sealed(data: ByteArray): ByteArray {
    val iv = ByteArray(16).also(SecureRandom()::nextBytes)
    val cipher = Cipher.getInstance("AES/CTR/NoPadding")
    val key = PairingMath.hmac(macs.keys[mac] ?: ByteArray(32), "encrypt".toByteArray())
    cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
    return iv + cipher.doFinal(data)
  }
  private fun put(library: Triple<String, ByteArray, Long>) =
    call(signed("PUT", "/v1/library", library.second, library.first, "${library.third}"))
  private fun build() = runBlocking { test.store.read { it.info.build } }

  @Test fun theSharedVectorHolds() {
    val vector = Json.parseToJsonElement(javaClass.getResource("/contract-vector.json")!!.readText()).jsonObject
    fun hex(key: String) = bytes(vector.text(key)!!)
    val key = PairingMath.sharedKey(hex("z"), vector.text("code")!!, hex("macPublic"), hex("tvPublic"))
    assertEquals(vector.text("k"), key.hex())
    assertEquals(vector.text("macProof"), PairingMath.hmac(key, "mac".toByteArray()).hex())
    assertEquals(vector.text("tvProof"), PairingMath.hmac(key, "tv".toByteArray()).hex())
    assertEquals(vector.text("key"), PairingMath.hmac(key, "key".toByteArray()).hex())
    assertEquals(vector.text("signature"), PairingMath.hmac(hex("key"), vector.text("message")!!.toByteArray()).hex())
    assertEquals(vector.text("encryptionKey"), PairingMath.hmac(hex("key"), "encrypt".toByteArray()).hex())
    assertEquals(vector.text("plain"), PairingMath.decrypted(hex("key"), hex("body").inputStream()).readBytes().decodeToString())
  }

  @Test fun aKeyOffTheCurveIsRefused() {
    val own = PairingMath.newPair(SecureRandom())
    val good = PairingMath.encode(PairingMath.newPair(SecureRandom()).public as ECPublicKey)
    assertEquals(32, PairingMath.agree(own, good)!!.size)
    assertNull(PairingMath.agree(own, good.also { it[64] = (it[64] + 1).toByte() }))
    assertNull(PairingMath.agree(own, ByteArray(65).also { it[0] = 4 }))
  }

  @Test fun pairsOnlyWithTheCodeOnTheScreen() {
    assertFalse(hello()["pairing"]!!.jsonPrimitive.boolean)
    receiver.startPairing()
    val code = receiver.state.value.code!!
    val wrong = if (code == "000000") "000001" else "000000"
    repeat(5) { assertEquals("wrong_code", pair(wrong).text("reason")) }
    assertNotEquals(code, receiver.state.value.code)
    assertEquals("locked", pair(receiver.state.value.code!!).text("reason"))
    test.now[0] += 31_000
    assertEquals("true", pair(receiver.state.value.code!!).text("ok"))
    assertNull(receiver.state.value.code)
    assertEquals(listOf("My Mac"), receiver.state.value.macs.map { it.name })
  }

  @Test fun takesALibraryOnceAndReportsIt() {
    paired()
    val sent = library("One", "Two")
    assertEquals(sent.first, put(sent).text("build"))
    assertEquals(Transfer.Received("My Mac", 2), receiver.state.value.transfer)
    assertEquals(sent.first, put(sent).text("build"))
    assertFalse(test.store.state.value.previous)
    val status = call(signed("GET", "/v1/status", ByteArray(0)))
    assertEquals(sent.first, status.text("build"))
    assertEquals("false", status.text("personal"))
  }

  @Test fun refusesStrangersReplaysAndChangedBodies() {
    assertEquals("not_paired", put(library("One")).text("reason"))
    paired()
    val sent = library("One")
    val nonce = hello().text("nonce")!!
    assertEquals("true", call(signed("GET", "/v1/status", ByteArray(0), nonce = nonce)).text("ok"))
    assertEquals("bad_signature", call(signed("GET", "/v1/status", ByteArray(0), nonce = nonce)).text("reason"))
    val old = hello().text("nonce")!!
    test.now[0] += 6 * 60_000
    assertEquals("bad_signature", call(signed("GET", "/v1/status", ByteArray(0), nonce = old)).text("reason"))
    val other = sent.second.copyOf().also { it[40] = (it[40] + 1).toByte() }
    assertEquals("bad_checksum", call(signed("PUT", "/v1/library", sent.second, sent.first, "${sent.third}", sent = other)).text("reason"))
    // The announced size is signed too.
    assertEquals("bad_signature", call(signed("PUT", "/v1/library", sent.second, sent.first, "${sent.third}").header("X-Myra-Size", "1")).text("reason"))
    assertEquals("bad_library", put(sent.copy(third = sent.third - 1)).text("reason"))
    assertEquals("too_large", put(sent.copy(third = 700_000_000)).text("reason"))
    assertEquals("bad_library", put(Triple(sent.first, sealed(gzip("nothing".toByteArray())), 7)).text("reason"))
    assertEquals("bad_request", call(url("/v1/hello").header("Origin", "http://page.test")).text("reason"))
    receiver.forget(receiver.state.value.macs.single())
    assertEquals("not_paired", put(sent).text("reason"))
    assertNull(build())
  }

  @Test fun keepsItsLibraryWhileAFilmPlaysAndWhenTheTransferBreaks() {
    paired()
    val first = library("One")
    put(first)
    val next = library("One", "Two")
    test.gate.player(true)
    assertEquals("busy", put(next).text("reason"))
    test.gate.player(false)
    // The Mac disappears half way.
    val request = signed("PUT", "/v1/library", next.second, next.first, "${next.third}").build()
    Socket("127.0.0.1", port).use { socket ->
      val head = "PUT /v1/library HTTP/1.1\r\nHost: tv\r\nContent-Length: ${next.second.size}\r\n" + request.headers.joinToString("") { "${it.first}: ${it.second}\r\n" } + "\r\n"
      socket.getOutputStream().apply { write(head.toByteArray()); write(next.second, 0, next.second.size / 2); flush() }
    }
    val end = System.currentTimeMillis() + 5_000
    while (receiver.state.value.transfer !is Transfer.Failed && System.currentTimeMillis() < end) Thread.sleep(10)
    assertTrue(receiver.state.value.transfer is Transfer.Failed)
    assertEquals(first.first, build())
    assertEquals(emptyList<String>(), File(test.folder, "library").list()!!.filter { it.startsWith("incoming") })
    assertEquals(next.first, put(next).text("build"))
  }

  @Test fun followsANewAddressAndKeepsTheCode() {
    var address: String? = "127.0.0.1"
    val moving = TvReceiver(test.library, macs, UUID.randomUUID().toString(), { "Sony" }, { address }, { test.now[0] }, 0)
    try {
      moving.start()
      moving.startPairing()
      val before = moving.state.value
      assertEquals(before.address, moving.also { it.start() }.state.value.address)
      address = null
      assertNull(moving.start())
      assertNull(moving.state.value.address)
      address = "localhost"
      val port = moving.start()!!
      assertEquals("localhost:$port", moving.state.value.address)
      assertEquals(before.code, moving.state.value.code)
      assertEquals(200, client.newCall(Request.Builder().url("http://localhost:$port/v1/hello").build()).execute().use { it.code })
    } finally {
      moving.stop()
    }
  }

  @Test fun aLanguageWithOtherDigitsStillGetsAUsableCode() {
    val before = Locale.getDefault()
    try {
      Locale.setDefault(Locale.forLanguageTag("bn-BD-u-nu-beng"))
      receiver.startPairing()
      assertTrue(receiver.state.value.code!!.all { it in '0'..'9' })
    } finally {
      Locale.setDefault(before)
    }
  }

  @Test fun importsPersonalDataOnceAndKeepsWhatIsNewer() = runBlocking {
    paired()
    val film = Film("x/", "One.2001.mkv")
    test.install(listOf(film, Film("x/", "Two.2001.mkv")))
    val one = ROOT + "x/One.2001.mkv"
    val two = ROOT + "x/Two.2001.mkv"
    test.library.saveProgress(one, 900.0, 6_000.0)
    val body = """{"watchlist":["movie|two|2001"],"watched":["movie|old|1999"],"history":[
      {"url":"$one","seconds":10,"duration":6000,"updated":5},{"url":"$two","seconds":300,"duration":6000,"updated":6}]}""".toByteArray()
    assertEquals("true", call(signed("PUT", "/v1/personal", sealed(body))).text("ok"))
    assertEquals(900.0, test.library.playbackPosition(one)!!.first, 0.0)
    assertEquals(listOf("One", "Two"), test.library.continueWatching(5).map { it.title.name })
    assertEquals("already_imported", call(signed("PUT", "/v1/personal", sealed(body))).text("reason"))
    assertEquals("true", call(signed("GET", "/v1/status", ByteArray(0))).text("personal"))
  }
}
