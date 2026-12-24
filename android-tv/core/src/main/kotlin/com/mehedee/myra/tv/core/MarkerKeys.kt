package com.mehedee.myra.tv.core

/**
 * How the Mac files intro and credits times: by what a file name says it is, so that every release of
 * an episode shares them, or by its series. Times of one episode win over those of its series.
 */
object MarkerKeys {
  fun file(fileName: String): String = MediaIdentity.parse(fileName).cacheKey

  fun series(fileName: String): String =
    "series|" + MediaIdentity.parse(fileName).copy(season = null, episode = null).cacheKey

  /** [url] is how this app looked them up before; an export may hold such a key. */
  fun find(markers: Map<String, SkipMarkers>, fileName: String, url: String): SkipMarkers? =
    if (markers.isEmpty()) null else markers[file(fileName)] ?: markers[url] ?: markers[series(fileName)]
}
