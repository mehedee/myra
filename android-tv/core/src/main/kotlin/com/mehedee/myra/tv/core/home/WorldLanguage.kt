package com.mehedee.myra.tv.core.home

/**
 * The world-language pages: Hindi, South Indian, Bangla and Korean titles. They have their own
 * page and stay off Home. A title belongs to one when any of its source libraries is that
 * language's library, or when its resolved language (TMDB first, else the corrected folder or file name) is one of that
 * language's codes.
 */
enum class WorldLanguage(val label: String, val library: String, private val codes: Set<String>) {
  HINDI("Hindi", SourceLibraries.HINDI, setOf("hi")),
  SOUTH_INDIAN("South Indian", SourceLibraries.SOUTH_INDIAN, setOf("ta", "te", "ml", "kn")),
  BANGLA("Bangla", SourceLibraries.BANGLA, setOf("bn")),
  KOREAN("Korean", SourceLibraries.KOREAN, setOf("ko"));

  private val bit: Int = 1 shl ordinal

  companion object {
    private val all = entries.toTypedArray()

    /** The library rows that Home no longer has. */
    val libraries: Set<String> = entries.mapTo(LinkedHashSet()) { it.library }

    /** The languages of one title, as bits of [WorldLanguage.bit]. No allocation; 0 for none. */
    fun maskOf(libraries: List<String>, language: String?): Int {
      var mask = 0
      for (world in all) {
        if (libraries.contains(world.library) || (language != null && language.lowercase() in world.codes)) mask = mask or world.bit
      }
      return mask
    }

    fun isWorld(libraries: List<String>, language: String?): Boolean = maskOf(libraries, language) != 0

    fun has(mask: Int, world: WorldLanguage): Boolean = mask and world.bit != 0

    /** The languages in [mask], in tab order. */
    fun fromMask(mask: Int): List<WorldLanguage> = all.filter { has(mask, it) }
  }
}
