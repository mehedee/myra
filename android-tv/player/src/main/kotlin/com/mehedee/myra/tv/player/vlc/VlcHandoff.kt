package com.mehedee.myra.tv.player.vlc

import androidx.media3.common.PlaybackException

/** Decides when a Media3 problem is one that VLC can solve. */
internal object VlcHandoff {
  private val unsupported = setOf(
    PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
    PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
    PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED,
    PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
    PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
    PlaybackException.ERROR_CODE_DECODING_FAILED,
    PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
    PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
    PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
    PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED,
  )

  /** Network and file errors are not listed: VLC would fail on them too. */
  fun isFormatError(errorCode: Int): Boolean = errorCode in unsupported

  fun shouldHandOff(errorCode: Int, autoSwitch: Boolean): Boolean = autoSwitch && isFormatError(errorCode)

  /** Media3 plays on without a track it cannot decode, so this never raises an error. */
  fun hasUnplayableTracks(
    hasAudio: Boolean,
    audioSupported: Boolean,
    hasVideo: Boolean,
    videoSupported: Boolean,
  ): Boolean = (hasAudio && !audioSupported) || (hasVideo && !videoSupported)
}
