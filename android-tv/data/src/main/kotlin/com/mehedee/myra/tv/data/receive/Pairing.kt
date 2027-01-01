package com.mehedee.myra.tv.data.receive

import java.io.DataInputStream
import java.io.InputStream
import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.security.spec.ECFieldFp
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** The arithmetic of "Contract B": P-256, HKDF and HMAC. Pure, so the shared test vector covers it. */
internal object PairingMath {
  private const val INFO = "myra-tv-pair-1"
  private val curve: ECParameterSpec =
    AlgorithmParameters.getInstance("EC").apply { init(ECGenParameterSpec("secp256r1")) }.getParameterSpec(ECParameterSpec::class.java)

  fun hmac(key: ByteArray, data: ByteArray): ByteArray =
    Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(data)

  /** Reads `iv || AES-256-CTR(...)`. The signature covers the bytes as sent, so they are checked before this. */
  fun decrypted(key: ByteArray, from: InputStream): InputStream {
    val iv = ByteArray(16)
    DataInputStream(from).readFully(iv)
    val cipher = Cipher.getInstance("AES/CTR/NoPadding")
    cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(hmac(key, "encrypt".toByteArray()), "AES"), IvParameterSpec(iv))
    return CipherInputStream(from, cipher)
  }

  /** HKDF-SHA256 for one block of 32 bytes. */
  fun sharedKey(secret: ByteArray, code: String, mac: ByteArray, tv: ByteArray): ByteArray =
    hmac(hmac(code.toByteArray(), secret), INFO.toByteArray() + mac + tv + byteArrayOf(1))

  fun newPair(random: SecureRandom): KeyPair =
    KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1"), random) }.generateKeyPair()

  /** 65 bytes: 4, X, Y. */
  fun encode(key: ECPublicKey): ByteArray = byteArrayOf(4) + fixed(key.w.affineX) + fixed(key.w.affineY)

  private fun fixed(value: BigInteger): ByteArray {
    val bytes = value.toByteArray()
    return ByteArray(32).also { out -> bytes.takeLast(32).toByteArray().let { it.copyInto(out, 32 - it.size) } }
  }

  /** The X coordinate of the shared point, or null when [other] is no point of the curve. */
  fun agree(own: KeyPair, other: ByteArray): ByteArray? {
    if (other.size != 65 || other[0] != 4.toByte()) return null
    val x = BigInteger(1, other.copyOfRange(1, 33))
    val y = BigInteger(1, other.copyOfRange(33, 65))
    val p = (curve.curve.field as ECFieldFp).p
    // A point of another curve would give the private key away bit by bit.
    if (x >= p || y >= p || (y * y - (x * x * x + curve.curve.a * x + curve.curve.b)).mod(p).signum() != 0) return null
    val key = KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(ECPoint(x, y), curve))
    return KeyAgreement.getInstance("ECDH").run {
      init(own.private)
      doPhase(key, true)
      generateSecret()
    }
  }
}

internal fun ByteArray.hex(): String = joinToString("") { "%02x".format(it) }

/** A Mac that may send to this TV. */
data class PairedMac(val id: String, val name: String)

/** Where the keys of paired Macs are kept: storage that only this app can read. */
interface PairedMacs {
  fun key(id: String): ByteArray?
  fun all(): List<PairedMac>
  fun save(mac: PairedMac, key: ByteArray)
  fun remove(id: String)
}

/**
 * One offer to pair: the code on the screen and a key pair. The code never crosses the network; each side
 * proves that it knows it. Five wrong tries lock pairing for 30 seconds and change both.
 */
internal class Pairing(private val macs: PairedMacs, private val clock: () -> Long) {
  sealed interface Answer {
    class Paired(val proof: ByteArray, val mac: PairedMac) : Answer
    data object WrongCode : Answer
    data object Locked : Answer
    data object NotPairing : Answer
  }

  private val random = SecureRandom()
  private var failures = 0
  private var lockedUntil = 0L
  private var pair: KeyPair? = null
  @Volatile var code: String? = null
    private set

  /** The public half while a code is on the screen. */
  @get:Synchronized
  val publicKey: ByteArray? get() = pair?.let { PairingMath.encode(it.public as ECPublicKey) }

  @Synchronized
  fun offer(): String {
    pair = PairingMath.newPair(random)
    // Always the digits 0 to 9, whatever the language of the TV.
    return String.format(Locale.US, "%06d", random.nextInt(1_000_000)).also { code = it }
  }

  @Synchronized
  fun end() {
    pair = null
    code = null
  }

  @Synchronized
  fun answer(mac: PairedMac, macKey: ByteArray, proof: ByteArray): Answer {
    val own = pair ?: return Answer.NotPairing
    val shown = code ?: return Answer.NotPairing
    if (clock() < lockedUntil) return Answer.Locked
    val key = PairingMath.agree(own, macKey)
      ?.let { PairingMath.sharedKey(it, shown, macKey, PairingMath.encode(own.public as ECPublicKey)) }
    if (key == null || !MessageDigest.isEqual(PairingMath.hmac(key, "mac".toByteArray()), proof)) {
      if (++failures >= ATTEMPTS) {
        failures = 0
        lockedUntil = clock() + LOCK
        offer()
      }
      return Answer.WrongCode
    }
    failures = 0
    macs.save(mac, PairingMath.hmac(key, "key".toByteArray()))
    end()
    return Answer.Paired(PairingMath.hmac(key, "tv".toByteArray()), mac)
  }

  private companion object {
    const val ATTEMPTS = 5
    const val LOCK = 30_000L
  }
}
