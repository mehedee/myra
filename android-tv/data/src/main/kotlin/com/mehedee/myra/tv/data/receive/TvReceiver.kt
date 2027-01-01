package com.mehedee.myra.tv.data.receive

import com.mehedee.myra.tv.data.MyraLibrary
import com.mehedee.myra.tv.data.PersonalPush
import com.mehedee.myra.tv.data.dataJson
import com.mehedee.myra.tv.data.library.LIBRARY_FORMAT
import com.mehedee.myra.tv.data.library.LibraryException
import fi.iki.elonen.NanoHTTPD
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import java.util.zip.GZIPInputStream
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

sealed interface Transfer {
  data object Idle : Transfer
  /** [done] runs from 0 to 1. */
  data class Receiving(val from: String, val done: Float) : Transfer
  data class Installing(val from: String) : Transfer
  data class Received(val from: String, val titles: Int) : Transfer
  data class Failed(val message: String) : Transfer
}

/** What the screens show of the receiver. [code] is set while this TV offers to pair. */
data class ReceiverState(
  val address: String? = null,
  val code: String? = null,
  val macs: List<PairedMac> = emptyList(),
  val transfer: Transfer = Transfer.Idle,
)

/**
 * Takes a library from a paired Mac over the home network: "Contract B" in the plan. It listens only
 * between [start] and [stop], which is while Myra is in front.
 */
class TvReceiver internal constructor(
  private val library: MyraLibrary,
  private val macs: PairedMacs,
  private val tvId: String,
  private val tvName: () -> String,
  private val address: () -> String? = ::lanAddress,
  private val clock: () -> Long = System::currentTimeMillis,
  private val port: Int = PORT,
) {
  private val mutableState = MutableStateFlow(ReceiverState(macs = macs.all()))
  val state: StateFlow<ReceiverState> = mutableState
  private val pairing = Pairing(macs, clock)
  private val random = SecureRandom()
  private val nonces = LinkedHashMap<String, Long>()
  private val receiving = ReentrantLock()
  private var server: Server? = null
  private var host: String? = null

  /** Starts to listen and returns the port, or null without a home network. Called again, it follows a new address. */
  @Synchronized
  fun start(): Int? {
    val host = address()
    server?.let { if (host == this.host) return it.listeningPort }
    close()
    mutableState.value = mutableState.value.copy(address = null)
    if (host == null) return null
    // The usual port may be taken; the Mac finds any other one through the network's announcement.
    val started = listOf(port, 0).firstNotNullOfOrNull { candidate ->
      val next = Server(host, candidate)
      next.setAsyncRunner(BoundedRunner())
      try {
        next.start(READ_TIMEOUT, true)
        next
      } catch (_: IOException) {
        null
      }
    } ?: return null
    server = started
    this.host = host
    mutableState.value = mutableState.value.copy(address = "$host:${started.listeningPort}")
    return started.listeningPort
  }

  @Synchronized
  fun stop() {
    close()
    stopPairing()
    mutableState.value = mutableState.value.copy(address = null, transfer = Transfer.Idle)
  }

  private fun close() {
    server?.stop()
    server = null
    synchronized(nonces) { nonces.clear() }
  }

  /** Shows a code until a Mac used it. */
  fun startPairing() {
    val code = pairing.code ?: pairing.offer()
    mutableState.value = mutableState.value.copy(code = code)
  }

  fun stopPairing() {
    pairing.end()
    mutableState.value = mutableState.value.copy(code = null)
  }

  fun forget(mac: PairedMac) {
    macs.remove(mac.id)
    mutableState.value = mutableState.value.copy(macs = macs.all())
  }

  /** The result of the last transfer was read. */
  fun transferSeen() = transfer(Transfer.Idle)

  private fun transfer(next: Transfer) {
    mutableState.value = mutableState.value.copy(transfer = next)
  }

  private fun newNonce(): String = synchronized(nonces) {
    nonces.entries.removeAll { clock() - it.value > NONCE_LIFE }
    while (nonces.size >= NONCES) nonces.remove(nonces.keys.first())
    ByteArray(16).also(random::nextBytes).hex().also { nonces[it] = clock() }
  }

  private fun useNonce(nonce: String): Boolean = synchronized(nonces) {
    nonces.remove(nonce)?.let { clock() - it <= NONCE_LIFE } == true
  }

  private class Refusal(val status: NanoHTTPD.Response.IStatus, val reason: String, message: String) : Exception(message)

  private enum class Status(private val code: Int, private val text: String) : NanoHTTPD.Response.IStatus {
    TOO_MANY(429, "Too Many Requests"), NO_SPACE(507, "Insufficient Storage"), UNPROCESSABLE(422, "Unprocessable Content");

    override fun getRequestStatus() = code
    override fun getDescription() = "$code $text"
  }

  @Serializable
  private data class PairRequest(val mac: String, val name: String, val publicKey: String, val proof: String)

  private inner class Server(host: String, port: Int) : NanoHTTPD(host, port) {
    override fun serve(session: IHTTPSession): Response {
      val length = session.headers["content-length"]?.toLongOrNull() ?: 0
      val body = Body(session, length)
      val response = try {
        route(session, body)
      } catch (refusal: Refusal) {
        refuse(refusal.status, refusal.reason, refusal.message.orEmpty())
      } catch (_: Exception) {
        refuse(Response.Status.BAD_REQUEST, "bad_request", "The request could not be read.")
      }
      // A client that still sends would not see the answer, so a small rest is read first.
      if (!body.finished) {
        runCatching { body.drain() }
        response.closeConnection(true)
      }
      response.addHeader("Cache-Control", "no-store")
      return response
    }

    private fun route(session: IHTTPSession, body: Body): Response {
      // Only the Mac app talks to this server. A page in a browser always names its origin.
      if ("origin" in session.headers) throw Refusal(Response.Status.FORBIDDEN, "bad_request", "Use Myra for Mac.")
      return when ("${session.method} ${session.uri}") {
        "GET /v1/hello" -> hello()
        "POST /v1/pair" -> pair(body)
        "GET /v1/status" -> {
          signed(session)
          runBlocking {
            json(buildJsonObject {
              put("ok", true)
              put("build", library.store.read { it.info.build }.orEmpty())
              put("busy", library.playback.isPlaying)
              put("personal", library.personalImported())
            })
          }
        }
        "PUT /v1/library", "PUT /v1/personal" -> {
          val mac = signed(session)
          body.trusted = true
          val key = macs.key(mac.id) ?: throw Refusal(Response.Status.UNAUTHORIZED, "not_paired", "This Mac is not paired with the TV.")
          exclusive { if (session.uri == "/v1/library") receiveLibrary(session, body, mac, key) else receivePersonal(session, body, key) }
        }
        else -> throw Refusal(Response.Status.NOT_FOUND, "bad_request", "Not found.")
      }
    }

    private fun hello(): Response = json(buildJsonObject {
      put("ok", true)
      put("app", "myra-tv")
      put("protocol", 1)
      put("id", tvId)
      put("name", tvName())
      put("format", LIBRARY_FORMAT)
      put("nonce", newNonce())
      val key = pairing.publicKey
      put("pairing", key != null)
      key?.let { put("publicKey", Base64.getEncoder().encodeToString(it)) }
    })

    private fun pair(body: Body): Response {
      val request = dataJson.decodeFromString(PairRequest.serializer(), body.bytes(8_192).decodeToString())
      if (!identifier.matches(request.mac)) throw Refusal(Response.Status.BAD_REQUEST, "bad_request", "The request could not be read.")
      val name = request.name.filterNot(Char::isISOControl).trim().take(60).ifEmpty { "Mac" }
      val answer = pairing.answer(PairedMac(request.mac, name), Base64.getDecoder().decode(request.publicKey), unhex(request.proof))
      // Five wrong tries change the code on the screen.
      mutableState.value = mutableState.value.copy(code = pairing.code, macs = macs.all())
      return when (answer) {
        is Pairing.Answer.Paired -> json(buildJsonObject { put("ok", true); put("proof", answer.proof.hex()) })
        Pairing.Answer.WrongCode -> throw Refusal(Response.Status.UNAUTHORIZED, "wrong_code", "That is not the code on the TV.")
        Pairing.Answer.Locked -> throw Refusal(Status.TOO_MANY, "locked", "Too many wrong codes. Wait 30 seconds, then use the new code on the TV.")
        Pairing.Answer.NotPairing -> throw Refusal(Response.Status.CONFLICT, "not_pairing", "On the TV, open Settings, then Your Mac.")
      }
    }

    /** The Mac that signed this request. Nothing of the body is read before. */
    private fun signed(session: IHTTPSession): PairedMac {
      fun header(name: String) = session.headers[name].orEmpty()
      val id = header("x-myra-mac")
      val key = (if (identifier.matches(id)) macs.key(id) else null)
        ?: throw Refusal(Response.Status.UNAUTHORIZED, "not_paired", "This Mac is not paired with the TV.")
      val fields = listOf(
        session.method.name, session.uri, header("x-myra-nonce"), header("x-myra-sha256"), header("x-myra-build"), header("x-myra-size"),
      )
      val expected = PairingMath.hmac(key, fields.joinToString("\n").toByteArray())
      if (!MessageDigest.isEqual(expected, unhex(header("x-myra-signature"))) || !useNonce(header("x-myra-nonce"))) {
        throw Refusal(Response.Status.UNAUTHORIZED, "bad_signature", "The TV could not confirm that this came from your Mac. Try again.")
      }
      return macs.all().firstOrNull { it.id == id } ?: PairedMac(id, "Mac")
    }

    private inline fun exclusive(block: () -> Response): Response {
      if (!receiving.tryLock()) throw Refusal(Response.Status.CONFLICT, "receiving", "The TV is still busy with another transfer. Try again in a minute.")
      try {
        return block()
      } finally {
        receiving.unlock()
      }
    }

    private fun refuseWhilePlaying() {
      if (library.playback.isPlaying) throw Refusal(Response.Status.CONFLICT, "busy", "Something is playing on the TV. Send again when it has finished.")
    }

    private fun receiveLibrary(session: IHTTPSession, body: Body, mac: PairedMac, key: ByteArray): Response {
      val build = session.headers["x-myra-build"].orEmpty()
      val size = session.headers["x-myra-size"]?.toLongOrNull() ?: -1
      if (!identifier.matches(build) || size <= 0 || body.length <= 0) throw Refusal(Response.Status.BAD_REQUEST, "bad_request", "The request could not be read.")
      refuseWhilePlaying()
      if (body.length > MAXIMUM_PACKED || size > MAXIMUM_LIBRARY) {
        throw Refusal(Response.Status.PAYLOAD_TOO_LARGE, "too_large", "The library is too large for the TV.")
      }
      val needed = body.length + size + SPARE
      if (library.store.freeBytes < needed) {
        throw Refusal(Status.NO_SPACE, "no_space", "The TV needs ${needed / 1_000_000} MB of free space.")
      }
      val (packed, file) = runBlocking { library.store.incoming("incoming.gz") to library.store.incoming("incoming.db") }
      try {
        transfer(Transfer.Receiving(mac.name, 0f))
        val digest = MessageDigest.getInstance("SHA-256")
        packed.outputStream().use { out ->
          var shown = 0
          body.copyTo(out, digest) { done ->
            refuseWhilePlaying()
            val percent = (done * 100 / body.length).toInt()
            if (percent != shown) {
              shown = percent
              transfer(Transfer.Receiving(mac.name, percent / 100f))
            }
          }
        }
        if (digest.digest().hex() != session.headers["x-myra-sha256"]) throw Refusal(Status.UNPROCESSABLE, "bad_checksum", "The library changed on the way. Send it again.")
        transfer(Transfer.Installing(mac.name))
        unpack(packed, file, size, key)
        packed.delete()
        val info = runBlocking { library.install(file, build) }
        transfer(Transfer.Received(mac.name, info.titles))
        return json(buildJsonObject { put("ok", true); put("build", info.build) })
      } catch (error: Exception) {
        val refusal = when (error) {
          is Refusal -> error
          is LibraryException -> Refusal(if (error.reason == "no_space") Status.NO_SPACE else Status.UNPROCESSABLE, error.reason, error.message.orEmpty())
          else -> Refusal(Response.Status.BAD_REQUEST, "bad_request", "The transfer stopped. The TV keeps its library.")
        }
        transfer(Transfer.Failed(refusal.message.orEmpty()))
        throw refusal
      } finally {
        packed.delete()
        file.delete()
      }
    }

    private fun unpack(from: File, to: File, size: Long, key: ByteArray) {
      fun wrong(): Nothing = throw Refusal(Status.UNPROCESSABLE, "bad_library", "The library file is damaged. Send it again.")
      var written = 0L
      val plain = from.inputStream()
      (runCatching { GZIPInputStream(PairingMath.decrypted(key, plain), CHUNK) }.getOrNull() ?: plain.use { wrong() }).use { input ->
        to.outputStream().use { out ->
          val chunk = ByteArray(CHUNK)
          while (true) {
            val count = input.read(chunk)
            if (count < 0) break
            written += count
            if (written > size) wrong()
            out.write(chunk, 0, count)
          }
          out.fd.sync()
        }
      }
      if (written != size) wrong()
    }

    private fun receivePersonal(session: IHTTPSession, body: Body, key: ByteArray): Response {
      refuseWhilePlaying()
      val bytes = body.bytes(MAXIMUM_PERSONAL)
      if (MessageDigest.getInstance("SHA-256").digest(bytes).hex() != session.headers["x-myra-sha256"]) {
        throw Refusal(Status.UNPROCESSABLE, "bad_checksum", "The list changed on the way. Send it again.")
      }
      val push = dataJson.decodeFromString(PersonalPush.serializer(), PairingMath.decrypted(key, bytes.inputStream()).readBytes().decodeToString())
      if (!runBlocking { library.importPersonal(push) }) {
        throw Refusal(Response.Status.CONFLICT, "already_imported", "The TV has its own history now.")
      }
      return json(buildJsonObject { put("ok", true) })
    }

    private fun json(value: JsonObject, status: Response.IStatus = Response.Status.OK): Response =
      newFixedLengthResponse(status, "application/json; charset=utf-8", value.toString())

    private fun refuse(status: Response.IStatus, reason: String, message: String) =
      json(buildJsonObject { put("ok", false); put("error", message); put("reason", reason) }, status)
  }

  private class Body(private val session: NanoHTTPD.IHTTPSession, val length: Long) {
    private var done = 0L
    /** A paired Mac sends it, so all of it is read and the Mac sees the reason of a refusal. */
    var trusted = false
    val finished: Boolean get() = done >= length && "transfer-encoding" !in session.headers

    fun copyTo(out: OutputStream, digest: MessageDigest?, step: (Long) -> Unit = {}) {
      val chunk = ByteArray(CHUNK)
      while (done < length) {
        val count = session.inputStream.read(chunk, 0, minOf(chunk.size.toLong(), length - done).toInt())
        if (count < 0) throw IOException("The upload was interrupted.")
        done += count
        digest?.update(chunk, 0, count)
        out.write(chunk, 0, count)
        step(done)
      }
    }

    fun bytes(limit: Int): ByteArray {
      if (length !in 1..limit) throw Refusal(NanoHTTPD.Response.Status.PAYLOAD_TOO_LARGE, "too_large", "The request is too large.")
      return ByteArrayOutputStream(length.toInt()).also { copyTo(it, null) }.toByteArray()
    }

    fun drain() {
      val end = minOf(length, if (trusted) MAXIMUM_PACKED else done + DRAIN)
      val chunk = ByteArray(CHUNK)
      while (done < end) {
        val count = session.inputStream.read(chunk, 0, minOf(chunk.size.toLong(), end - done).toInt())
        if (count < 0) return
        done += count
      }
    }
  }

  /** A few requests run at once and a few wait; the rest are closed. */
  private class BoundedRunner : NanoHTTPD.AsyncRunner {
    private val open = ConcurrentHashMap.newKeySet<NanoHTTPD.ClientHandler>()
    private val pool = ThreadPoolExecutor(4, 4, 10, TimeUnit.SECONDS, ArrayBlockingQueue(8), { task -> Thread(task, "myra-receive").apply { isDaemon = true } })
      .apply { allowCoreThreadTimeOut(true) }

    override fun exec(handler: NanoHTTPD.ClientHandler) {
      open.add(handler)
      try {
        pool.execute(handler)
      } catch (_: RejectedExecutionException) {
        handler.close()
        open.remove(handler)
      }
    }

    override fun closed(handler: NanoHTTPD.ClientHandler) {
      open.remove(handler)
    }

    override fun closeAll() {
      open.forEach { it.close() }
      pool.shutdown()
    }
  }

  companion object {
    const val PORT = 47820
    const val SERVICE = "_myra-tv._tcp"
    private const val READ_TIMEOUT = 15_000
    private const val CHUNK = 64 * 1024
    private const val DRAIN = 1_000_000L
    private const val NONCES = 64
    private const val NONCE_LIFE = 5 * 60_000L
    private const val MAXIMUM_PACKED = 200_000_000L
    private const val MAXIMUM_LIBRARY = 600_000_000L
    private const val MAXIMUM_PERSONAL = 20_000_000
    private const val SPARE = 50_000_000L
    private val identifier = Regex("[0-9a-fA-F-]{36}")

    private fun unhex(text: String): ByteArray =
      if (text.length % 2 != 0 || text.any { Character.digit(it, 16) < 0 }) ByteArray(0)
      else ByteArray(text.length / 2) { text.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
  }
}
