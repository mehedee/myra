package com.mehedee.myra.tv.core.home

import com.mehedee.myra.tv.core.MediaFile
import com.mehedee.myra.tv.core.Version

/**
 * Which library row a source belongs to. A source may carry its own name for this; without one it
 * comes from the source's name, then from the last folder of its address.
 */
object SourceLibraries {
  const val ENGLISH = "English 1080p"
  const val HINDI = "Hindi"
  const val BANGLA = "Bangla"
  const val SOUTH_INDIAN = "South Indian"
  const val KOREAN = "Korean"
  const val ANIMATION = "Animation"
  const val IMDB = "IMDb Top 250"
  /** Browsable, but never recommended. */
  const val THREE_D = "3D Movies"

  /** The order of the known rows; every other library follows them by name. */
  val known = listOf(ENGLISH, HINDI, BANGLA, SOUTH_INDIAN, KOREAN, ANIMATION, IMDB)

  private fun match(text: String): String? {
    val words = lettersAndNumbers(text)
    fun has(vararg wanted: String) = wanted.any { it in words }
    return when {
      has("3d") -> THREE_D
      has("imdb") -> IMDB
      has("animation", "animated", "anime", "cartoon", "cartoons") -> ANIMATION
      has("south") && has("indian") -> SOUTH_INDIAN
      has("hindi", "bollywood") -> HINDI
      has("bangla", "bengali", "bangladeshi", "kolkata") -> BANGLA
      has("korean", "korea", "kdrama") -> KOREAN
      has("english", "hollywood") -> ENGLISH
      else -> null
    }
  }

  /** The answer for each source seen: a library holds a dozen sources and asks about every file. */
  private val remembered = java.util.concurrent.ConcurrentHashMap<Pair<String, String>, String>()

  /** A source that matches nothing has a row of its own, named after it. */
  fun defaultFor(name: String, url: String): String {
    if (remembered.size > MAXIMUM_REMEMBERED) remembered.clear()
    return remembered.getOrPut(name to url) { compute(name, url) }
  }

  private const val MAXIMUM_REMEMBERED = 512

  private fun compute(name: String, url: String): String {
    match(name)?.let { return it }
    // "Foreign Language" and "TV Series" keep their own name, whatever folder they point at.
    val words = lettersAndNumbers(name)
    if ("foreign" in words || "series" in words) return name
    val folder = url.trimEnd('/').substringAfterLast('/').replace("%20", " ")
    return match(folder) ?: name
  }

  fun of(media: MediaFile): String = defaultFor(media.sourceName, media.sourceRoot)

  /** Libraries in row order. */
  fun sorted(libraries: Collection<String>): List<String> =
    libraries.distinct().sortedWith(compareBy<String> { known.indexOf(it).let { i -> if (i < 0) known.size else i } }.thenBy { it.lowercase() })
}

/** The resolution and layout of one release, from its names. */
object ReleaseFacts {
  private val threeD = setOf("3d", "sbs", "hsbs")

  private fun heightIn(text: String): Int {
    val lower = text.lowercase()
    // A word can only be there if its letters are, so most names are never split into words.
    fun hasWord(word: String) = word in lower && word in lettersAndNumbers(lower)
    return when {
      "2160p" in lower || hasWord("4k") || hasWord("uhd") -> 2160
      "1080p" in lower -> 1080
      "720p" in lower -> 720
      "480p" in lower || "576p" in lower || "dvdrip" in lower -> 480
      else -> 0
    }
  }

  /** The file name decides; without a tag there, its folders and source do. 0 when unknown. */
  fun height(version: Version): Int =
    heightIn(version.media.entry.name).takeIf { it > 0 }
      ?: heightIn(version.media.relativePath).takeIf { it > 0 }
      ?: heightIn(version.media.sourceName)

  fun is3D(version: Version): Boolean {
    val name = version.media.entry.name
    val lower = name.lowercase()
    // "hsbs" holds "sbs", so these two cover every word in [threeD].
    val tagged = ("3d" in lower || "sbs" in lower) && lettersAndNumbers(name).any { it in threeD }
    return tagged || SourceLibraries.of(version.media) == SourceLibraries.THREE_D
  }

  /** The height of the best release; a 3D one counts only when there is no other. */
  fun bestHeight(versions: List<Version>): Int =
    (versions.filterNot(::is3D).ifEmpty { versions }).maxOfOrNull(::height) ?: 0
}
