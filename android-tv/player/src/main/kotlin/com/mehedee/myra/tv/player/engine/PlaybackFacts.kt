@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.mehedee.myra.tv.player.engine

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import com.mehedee.myra.tv.player.Buffers
import com.mehedee.myra.tv.player.HdrKind
import com.mehedee.myra.tv.player.PlaybackFacts
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/**
 * Hands every network transfer to Media3's bandwidth meter and counts the bytes. The meter's first
 * guess (before any data came in) is not a measurement, so [LiveFacts.connectionMbit] waits for the count.
 */
internal class BandwidthProbe(context: Context) : TransferListener {
  val meter: DefaultBandwidthMeter = DefaultBandwidthMeter.Builder(context).build()
  private val total = AtomicLong()
  val bytes: Long get() = total.get()

  override fun onTransferInitializing(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) =
    meter.onTransferInitializing(source, dataSpec, isNetwork)

  override fun onTransferStart(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) =
    meter.onTransferStart(source, dataSpec, isNetwork)

  override fun onBytesTransferred(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean, bytesTransferred: Int) {
    if (isNetwork) total.addAndGet(bytesTransferred.toLong())
    meter.onBytesTransferred(source, dataSpec, isNetwork, bytesTransferred)
  }

  override fun onTransferEnd(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) =
    meter.onTransferEnd(source, dataSpec, isNetwork)
}

/** The live numbers of the Info panel. A value that the player cannot give is null, and the panel leaves it out. */
internal object LiveFacts {
  /** Under this much data the bandwidth estimate is a first guess, not a measurement. */
  const val MIN_BYTES_FOR_SPEED = 1_000_000L

  /** Seconds of film that are loaded ahead of the position; null when the player does not know. */
  fun bufferSeconds(positionMs: Long, bufferedPositionMs: Long): Int? {
    if (bufferedPositionMs == C.TIME_UNSET || bufferedPositionMs < 0 || positionMs < 0) return null
    return ((bufferedPositionMs - positionMs).coerceAtLeast(0) / 1000).toInt()
  }

  /** Video and audio bit rates of the playing tracks, in Mbit/s. The video rate must be known. */
  fun bitrateMbit(videoBitsPerSecond: Int, audioBitsPerSecond: Int): Double? {
    if (videoBitsPerSecond <= 0) return null
    return (videoBitsPerSecond.toLong() + audioBitsPerSecond.coerceAtLeast(0)) / 1_000_000.0
  }

  /** Dropped and all frames since the decoder started; null before a frame was handled. */
  fun frames(dropped: Int, rendered: Int, skipped: Int): Pair<Int, Int>? {
    val total = rendered.toLong() + dropped + skipped
    if (total <= 0 || dropped < 0) return null
    return dropped to total.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
  }

  /** The measured speed from the server, in Mbit/s; null until enough data has come in. */
  fun connectionMbit(bytes: Long, bitsPerSecond: Long): Double? {
    if (bytes < MIN_BYTES_FOR_SPEED || bitsPerSecond <= 0 || bitsPerSecond == C.LENGTH_UNSET.toLong()) return null
    return bitsPerSecond / 1_000_000.0
  }

  /** "62 Mbit/s", with no decimals from 10 up. */
  fun speedText(mbit: Double): String =
    if (mbit >= 10) String.format(Locale.ROOT, "%.0f Mbit/s", mbit) else String.format(Locale.ROOT, "%.1f Mbit/s", mbit)

  /** "Wi-Fi · 62 Mbit/s", "Ethernet", or just the speed. Null when neither is known. */
  fun connection(network: String?, mbit: Double?): String? =
    listOfNotNull(network, mbit?.let(::speedText)).joinToString(" · ").ifEmpty { null }
}

/** "Wi-Fi", "Ethernet" or "Mobile" for the network in use; null when Android does not say. */
internal fun networkName(context: Context): String? {
  val manager = context.getSystemService(ConnectivityManager::class.java) ?: return null
  val capabilities = runCatching { manager.getNetworkCapabilities(manager.activeNetwork) }.getOrNull() ?: return null
  return when {
    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile"
    else -> null
  }
}

/**
 * What the running player knows, for the Info panel: formats of the video and audio track, the engine,
 * the state, and the live numbers (buffer, bit rate, dropped frames, connection speed). Anything that
 * the player cannot give stays null; the panel leaves it out and never shows a made-up number.
 */
internal fun PlayerController.playbackFacts(context: Context? = null): PlaybackFacts {
  val video = player.videoFormat
  val audio = player.audioFormat
  val counters = player.videoDecoderCounters?.also { it.ensureUpdated() }
  val frames = counters?.let { LiveFacts.frames(it.droppedBufferCount, it.renderedOutputBufferCount, it.skippedOutputBufferCount) }
  val speed = LiveFacts.connectionMbit(bandwidth.bytes, bandwidth.meter.bitrateEstimate)
  return PlaybackFacts(
    playing = wantsToPlay,
    buffering = isBuffering,
    errorMessage = errorMessage,
    videoMime = video?.sampleMimeType,
    videoWidth = video?.width?.coerceAtLeast(0) ?: 0,
    videoHeight = video?.height?.coerceAtLeast(0) ?: 0,
    frameRate = video?.frameRate?.takeIf { it > 0f } ?: 0f,
    lumaBitDepth = video?.colorInfo?.lumaBitdepth?.coerceAtLeast(0) ?: 0,
    hdr = video?.hdrKind(),
    audioMime = audio?.sampleMimeType,
    audioChannels = audio?.channelCount?.coerceAtLeast(0) ?: 0,
    audioLanguage = audio?.language?.takeIf { it != "und" }
      ?.let { Locale.forLanguageTag(it).getDisplayLanguage(Locale.ENGLISH) }
      ?.takeIf { it.isNotBlank() },
    container = containerLabel(request.url),
    connection = LiveFacts.connection(context?.let(::networkName), speed),
    bufferSeconds = LiveFacts.bufferSeconds(player.currentPosition, player.bufferedPosition),
    bufferTargetSeconds = Buffers.MAX_AHEAD_SECONDS,
    bitrateMbit = LiveFacts.bitrateMbit(video?.bitrateBps() ?: 0, audio?.bitrateBps() ?: 0),
    droppedFrames = frames?.first,
    totalFrames = frames?.second,
    connectionMbit = speed,
  )
}

private fun Format.bitrateBps(): Int = when {
  averageBitrate > 0 -> averageBitrate
  bitrate > 0 -> bitrate
  else -> 0
}

private fun Format.hdrKind(): HdrKind? = when {
  sampleMimeType == MimeTypes.VIDEO_DOLBY_VISION -> HdrKind.DOLBY_VISION
  colorInfo?.colorTransfer == C.COLOR_TRANSFER_ST2084 -> HdrKind.HDR10
  colorInfo?.colorTransfer == C.COLOR_TRANSFER_HLG -> HdrKind.HLG
  else -> null
}

/** "MKV" from the file extension in the address, or null when it is not one that Myra names. */
internal fun containerLabel(url: String): String? {
  val extension = url.substringBefore('?').substringAfterLast('.', "").lowercase(Locale.ROOT)
  return when (extension) {
    "mkv" -> "MKV"
    "mp4", "m4v" -> "MP4"
    "avi" -> "AVI"
    "ts", "m2ts" -> "TS"
    "mov" -> "MOV"
    "webm" -> "WebM"
    else -> null
  }
}
