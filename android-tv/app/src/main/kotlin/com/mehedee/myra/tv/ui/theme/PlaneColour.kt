package com.mehedee.myra.tv.ui.theme

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * The single flat colour each title owns, by the Mac's rule. White text on it, also on a button that is
 * white at 16 %, always has a contrast of 4.5:1 or more. Colours are opaque ARGB values.
 */
object PlaneColour {
  /** White laid over the plane for a second button. */
  const val BUTTON = .16f
  /** White of quieter text on a plane. */
  const val QUIET = .86f

  fun of(hue: Double, saturation: Double): Long {
    val s = if (saturation < .12) saturation else min(.72, max(.42, saturation))
    // Yellow and green read much brighter than blue at the same value, so they are set darker.
    return legible(hue, s, if (hue in .10..<.50) .32 else .40) { over(it, BUTTON) }
  }

  /** The colour at [value], or a little darker where white text on [under] would be hard to read. */
  private inline fun legible(hue: Double, saturation: Double, value: Double, under: (Long) -> Long): Long {
    var v = value
    while (contrast(WHITE, under(hsv(hue, saturation, v))) < 4.5) v -= .01
    return hsv(hue, saturation, v)
  }

  /** The colour of a title until its picture is known, and for good when it has none. */
  fun fallback(title: String): Long = of(hue(title), .58)

  /** The lighter diagonal of a generated cover. */
  fun diagonal(title: String): Long = legible((hue(title) + .06) % 1, .5, .52) { it }

  /** FNV-1a over the trimmed, lowercased title, as on the Mac: a title has one colour on every device. */
  internal fun hue(title: String): Double {
    var hash = 0xcbf29ce484222325uL
    title.trim().lowercase().encodeToByteArray().forEach {
      hash = (hash xor (it.toULong() and 0xFFuL)) * 0x100000001b3uL
    }
    return (hash % 3600uL).toDouble() / 3600
  }

  /** The plane of a small copy of a picture: the hue with the most weight, vivid pixels before grey ones. */
  fun of(pixels: IntArray): Long {
    val weights = DoubleArray(12)
    val hues = DoubleArray(12)
    val saturations = DoubleArray(12)
    for (pixel in pixels) {
      val r = (pixel shr 16 and 0xFF) / 255.0
      val g = (pixel shr 8 and 0xFF) / 255.0
      val b = (pixel and 0xFF) / 255.0
      val high = max(r, max(g, b))
      val range = high - min(r, min(g, b))
      val saturation = if (high == 0.0) 0.0 else range / high
      val hue = when {
        range == 0.0 -> 0.0
        high == r -> ((g - b) / range + 6) % 6
        high == g -> (b - r) / range + 2
        else -> (r - g) / range + 4
      } / 6
      val weight = saturation * high + .01
      val bin = min(11, (hue * 12).toInt())
      weights[bin] += weight
      hues[bin] += hue * weight
      saturations[bin] += saturation * weight
    }
    val best = weights.indices.maxByOrNull { weights[it] } ?: return of(.6, .1)
    if (weights[best] == 0.0) return of(.6, .1)
    return of(hues[best] / weights[best], saturations[best] / weights[best])
  }

  internal fun hsv(hue: Double, saturation: Double, value: Double): Long {
    fun channel(n: Int): Long {
      val k = (n + hue * 6) % 6
      return ((value - value * saturation * max(0.0, min(min(k, 4 - k), 1.0))) * 255 + .5).toLong()
    }
    return 0xFF000000 or (channel(5) shl 16) or (channel(3) shl 8) or channel(1)
  }

  /** White at [alpha] over [colour]. */
  internal fun over(colour: Long, alpha: Float): Long {
    fun channel(shift: Int): Long {
      val c = colour shr shift and 0xFF
      return (c + (255 - c) * alpha + .5f).toLong() shl shift
    }
    return 0xFF000000 or channel(16) or channel(8) or channel(0)
  }

  internal fun contrast(a: Long, b: Long): Double {
    val (dark, light) = listOf(luminance(a), luminance(b)).sorted()
    return (light + .05) / (dark + .05)
  }

  private fun luminance(colour: Long): Double {
    fun channel(shift: Int): Double {
      val c = (colour shr shift and 0xFF) / 255.0
      return if (c <= .03928) c / 12.92 else ((c + .055) / 1.055).pow(2.4)
    }
    return .2126 * channel(16) + .7152 * channel(8) + .0722 * channel(0)
  }

  internal const val WHITE = 0xFFFFFFFF
}
