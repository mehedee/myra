@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.mehedee.myra.tv.player.engine

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.ForwardingRenderer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import com.mehedee.myra.tv.player.Buffers
import com.mehedee.myra.tv.player.PlaybackRequest
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient

/** Subtitle delay, written on the main thread and read on the playback thread. */
internal class SubtitleOffset {
  @Volatile var us: Long = 0
}

/** Media3 has no subtitle delay, so the text renderer sees a shifted clock. */
private class OffsetTextRenderer(renderer: Renderer, private val offset: SubtitleOffset) :
  ForwardingRenderer(renderer) {
  override fun render(positionUs: Long, elapsedRealtimeUs: Long) =
    super.render(positionUs - offset.us, elapsedRealtimeUs)
}

private class MyraRenderersFactory(context: Context, private val offset: SubtitleOffset) :
  DefaultRenderersFactory(context) {
  override fun buildTextRenderers(
    context: Context,
    output: TextOutput,
    outputLooper: Looper,
    extensionRendererMode: Int,
    out: ArrayList<Renderer>,
  ) {
    val added = ArrayList<Renderer>()
    super.buildTextRenderers(context, output, outputLooper, extensionRendererMode, added)
    added.mapTo(out) { OffsetTextRenderer(it, offset) }
  }
}

internal object PlayerEngineFactory {
  private val http by lazy {
    OkHttpClient.Builder()
      .connectTimeout(10, TimeUnit.SECONDS)
      .readTimeout(20, TimeUnit.SECONDS)
      .build()
  }

  /** A file that no hardware decoder can play fails here, and then goes to VLC. */
  private val videoInHardware = MediaCodecSelector { mimeType, secure, tunneling ->
    val decoders = MediaCodecSelector.DEFAULT.getDecoderInfos(mimeType, secure, tunneling)
    if (!MimeTypes.isVideo(mimeType)) decoders
    else DecoderOrder.video(decoders, { it.hardwareAccelerated }, { it.softwareOnly })
  }

  fun create(context: Context, request: PlaybackRequest, offset: SubtitleOffset, bandwidth: BandwidthProbe): ExoPlayer {
    val heapClass = context.getSystemService(ActivityManager::class.java).memoryClass
    // 4K releases run at 40 to 80 Mbit/s. The byte cap, not the time target, limits them,
    // so the buffer never grows past a quarter of the heap. A LAN source refills quickly.
    val loadControl = DefaultLoadControl.Builder()
      .setBufferDurationsMs(15_000, Buffers.MAX_AHEAD_SECONDS * 1000, 1_500, 3_000)
      .setTargetBufferBytes(Buffers.targetBytes(heapClass))
      .setPrioritizeTimeOverSizeThresholds(false)
      .setBackBuffer(0, false)
      .build()

    val httpSource = OkHttpDataSource.Factory(http).setDefaultRequestProperties(request.httpHeaders)
    val sources = DefaultMediaSourceFactory(DefaultDataSource.Factory(context, httpSource).setTransferListener(bandwidth))

    // Audio passthrough comes from the default audio sink, which reads the TV's (or
    // receiver's) capabilities.
    val renderers = MyraRenderersFactory(context, offset)
      .setMediaCodecSelector(videoInHardware)
      .setEnableDecoderFallback(true)

    return ExoPlayer.Builder(context, renderers)
      .setMediaSourceFactory(sources)
      .setLoadControl(loadControl)
      .setBandwidthMeter(bandwidth.meter)
      .setTrackSelector(DefaultTrackSelector(context))
      .setAudioAttributes(
        AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
        true,
      )
      .setHandleAudioBecomingNoisy(true)
      .build()
      .apply { videoChangeFrameRateStrategy = C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS }
  }

  fun mediaItem(request: PlaybackRequest, withSubtitles: Boolean): MediaItem {
    val subtitles = if (!withSubtitles) emptyList() else {
      request.externalSubtitleUrls.mapNotNull { url ->
        ExternalSubtitle.mimeType(url)?.let { mime -> url to mime }
      }.mapIndexed { index, (url, mime) ->
        MediaItem.SubtitleConfiguration.Builder(Uri.parse(url))
          .setId("$EXTERNAL_ID$index")
          .setMimeType(mime)
          .setLabel(ExternalSubtitle.name(url))
          .setLanguage(ExternalSubtitle.language(url))
          // Which one shows is decided by the track rules, not by the order of the files.
          .setSelectionFlags(0)
          .build()
      }
    }
    return MediaItem.Builder().setUri(request.url).setSubtitleConfigurations(subtitles).build()
  }

  /** The id prefix of a subtitle file next to the film, so the track list can say where a track came from. */
  const val EXTERNAL_ID = "myra-external:"
}
