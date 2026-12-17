package com.mehedee.myra.tv.playback

import com.mehedee.myra.tv.core.BestVersionPicker
import com.mehedee.myra.tv.core.EntertainmentPersonalData
import com.mehedee.myra.tv.core.Version
import com.mehedee.myra.tv.core.home.ReleaseFacts

/** Which of several releases plays, by the same precedence as Swift `BestVersionPicker.choose`. */
internal object Releases {
  /** The title's saved quality, else the preferred quality, else the best ranked release. */
  fun choose(versions: List<Version>, titleQuality: String?, preferred: String?): Version? {
    val ranked = ranked(versions)
    val target = height(titleQuality) ?: height(preferred) ?: return ranked.firstOrNull()
    ranked.firstOrNull { BestVersionPicker.height(it) == target }?.let { return it }
    // Nothing at the wanted quality: the best one below it, else the lowest of the rest.
    return ranked.filter { BestVersionPicker.height(it) in 1 until target }.maxByOrNull(BestVersionPicker::height)
      ?: ranked.minByOrNull(BestVersionPicker::height)
  }

  fun choose(versions: List<Version>, titleId: String, personal: EntertainmentPersonalData): Version? =
    choose(versions, personal.titleQualities?.get(titleId), personal.preferences.preferredQuality)

  /** The releases with the one that would play first. */
  fun offered(versions: List<Version>, titleId: String, personal: EntertainmentPersonalData): List<Version> {
    val chosen = choose(versions, titleId, personal) ?: return emptyList()
    return listOf(chosen) + ranked(versions).filter { it.id != chosen.id }
  }

  /** Best first, with 3D releases after the rest: they need glasses this TV may not have. */
  private fun ranked(versions: List<Version>) = BestVersionPicker.ranked(versions).sortedBy(ReleaseFacts::is3D)

  /** Far enough in to resume, and not finished. */
  fun resumable(version: Version): Boolean =
    version.progressSeconds >= 5 && (version.duration == 0.0 || version.duration > version.progressSeconds + 10)

  private fun height(label: String?): Int? =
    label?.takeIf { it.endsWith("p") }?.dropLast(1)?.toIntOrNull()
}
