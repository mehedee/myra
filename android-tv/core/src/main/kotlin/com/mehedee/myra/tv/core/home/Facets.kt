package com.mehedee.myra.tv.core.home

import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.core.Title
import com.mehedee.myra.tv.core.asciiInt
import com.mehedee.myra.tv.core.foldName
import java.util.Locale

/** What the folders of a title say. */
data class FolderFacts(
  val genres: List<String> = emptyList(),
  /** A language code, or [SOUTH_INDIAN] / [FOREIGN] when the folder is no more specific. */
  val language: String? = null,
  val year: String? = null,
  /** True under a folder whose words say Anime, such as "Anime-TV Series A — F". */
  val isAnime: Boolean = false,
) {
  val languageIsGeneric: Boolean get() = language == SOUTH_INDIAN || language == FOREIGN

  companion object {
    const val SOUTH_INDIAN = "South Indian"
    const val FOREIGN = "Other foreign"
  }
}

/**
 * What a title is, for filtering. Taken from TMDB metadata when present, and otherwise from the
 * folders and file names the title lives in.
 */
data class TitleTraits(
  val genres: List<String> = emptyList(),
  val language: String? = null,
  /** Every year the title can be found under: file name, release date, a year folder. */
  val years: List<String> = emptyList(),
  val qualities: List<String> = emptyList(),
  val sources: List<String> = emptyList(),
  val rating: Double = 0.0,
  /** Lowercased, accent-free display name for query matching. */
  val searchText: String = "",
  val folder: FolderFacts = FolderFacts(),
)

object TitleFacetDerivation {
  /** Folder words that carry no meaning of their own. */
  private val noise =
    setOf(
      "movies", "movie", "films", "film", "series", "shows", "show", "tv", "collection", "hd", "the",
      "and", "new", "old", "dubbed", "complete", "season", "seasons", "web", "cartoon", "language",
      "languages", "indian", "kolkata", "2160p", "1080p", "720p", "576p", "480p", "4k", "3d", "uhd",
      "bluray",
    )
  private val genreWords =
    mapOf(
      "action" to "Action", "adventure" to "Adventure", "animation" to "Animation",
      "animated" to "Animation", "cartoon" to "Animation", "cartoons" to "Animation",
      "comedy" to "Comedy", "comedies" to "Comedy", "crime" to "Crime",
      "documentary" to "Documentary", "documentaries" to "Documentary", "docs" to "Documentary",
      "drama" to "Drama", "dramas" to "Drama", "family" to "Family", "kids" to "Family",
      "kid" to "Family", "children" to "Family", "fantasy" to "Fantasy", "history" to "History",
      "historical" to "History", "horror" to "Horror", "music" to "Music", "musical" to "Music",
      "musicals" to "Music", "mystery" to "Mystery", "romance" to "Romance",
      "romantic" to "Romance", "scifi" to "Science Fiction", "thriller" to "Thriller",
      "thrillers" to "Thriller", "war" to "War", "western" to "Western", "westerns" to "Western",
    )
  private val languageWords =
    mapOf(
      "english" to "en", "hollywood" to "en", "hindi" to "hi", "bollywood" to "hi",
      "korean" to "ko", "kdrama" to "ko", "kdramas" to "ko", "korea" to "ko", "japanese" to "ja",
      "spanish" to "es", "french" to "fr", "german" to "de", "italian" to "it", "chinese" to "zh",
      "tamil" to "ta", "telugu" to "te", "bengali" to "bn", "bangla" to "bn", "kannada" to "kn",
      "marathi" to "mr", "persian" to "fa", "iranian" to "fa", "indonesian" to "id",
      "vietnamese" to "vi", "swedish" to "sv", "danish" to "da", "norwegian" to "no",
      "polish" to "pl", "dutch" to "nl", "foreign" to FolderFacts.FOREIGN,
      "south" to FolderFacts.SOUTH_INDIAN, "russian" to "ru", "turkish" to "tr", "thai" to "th",
      "portuguese" to "pt", "arabic" to "ar", "urdu" to "ur", "malayalam" to "ml", "punjabi" to "pa",
    )
  /** Languages a file name may announce by itself (distinct enough not to appear in titles). */
  private val fileLanguageWords =
    listOf("hindi" to "hi", "bollywood" to "hi", "korean" to "ko", "kdrama" to "ko", "tamil" to "ta", "telugu" to "te")

  /** Language words that, twice in one name, make it a multi-audio release. */
  private val audioLanguageWords =
    setOf(
      "hindi", "english", "tamil", "telugu", "malayalam", "kannada", "bengali", "bangla", "korean",
      "japanese", "chinese", "spanish", "french", "german", "russian", "punjabi", "marathi",
    )

  /**
   * True when a file or folder name announces several audio tracks: "[Dual Audio]", "Multi Audio",
   * "Hindi+English" or "[Hindi 5.1 & English 5.1]". Its language words then name dubs, not the
   * language of the film.
   */
  fun isMultiAudio(name: String): Boolean {
    val lower = name.lowercase()
    if (lower.contains("dual") || lower.contains("multi")) {
      val tokens = words(lower)
      for (i in tokens.indices) {
        val next = tokens.getOrNull(i + 1)
        if ((tokens[i] == "dual" || tokens[i] == "multi") && (next == "audio" || next == "lang" || next == "language")) return true
        if (tokens[i] == "dualaudio" || tokens[i] == "multiaudio") return true
      }
    }
    return words(lower).filterTo(HashSet()) { it in audioLanguageWords }.size >= 2
  }

  private fun words(text: String): List<String> {
    val result = lettersAndNumbers(text)
    // "sci-fi" and "sci fi" become one word.
    if ("sci" !in result) return result
    val merged = ArrayList<String>(result.size)
    var i = 0
    while (i < result.size) {
      if (result[i] == "sci" && i + 1 < result.size && result[i + 1] == "fi") {
        merged.add("scifi")
        i += 2
      } else {
        merged.add(result[i])
        i++
      }
    }
    return merged
  }

  /** The facts of one folder path, gathered component by component. */
  private class Accumulator {
    val genres = ArrayList<String>()
    var language: String? = null
    var year: String? = null
    var anime = false

    /**
     * A path component names genres, languages or a year only when every word in it does, so
     * "Family Guy" is not a Family folder but "Hindi Action Movies" is Hindi and Action.
     */
    fun add(component: String) {
      val all = words(component)
      // Single letters and digits are shelf marks ("A — F", "0 — 9", "Season 1").
      val kept = all.filter { it !in noise && it.length > 1 && !(it.length < 4 && asciiInt(it) != null) }
      if (kept.isEmpty()) return
      // "South" names a language group only as "South Indian".
      if ("south" in kept && "indian" !in all) return
      if (kept.size == 1 && kept[0].length == 4 && asciiInt(kept[0])?.let { it in 1900..2099 } == true) {
        year = kept[0]
        return
      }
      val found = ArrayList<String>()
      var named: String? = null
      var saysAnime = false
      for (word in kept) {
        val genre = genreWords[word]
        val code = languageWords[word]
        when {
          genre != null -> found.add(genre)
          code != null -> named = named ?: code
          word == "anime" -> {
            found.add("Animation")
            saysAnime = true
          }
          else -> return
        }
      }
      for (genre in found) if (genre !in genres) genres.add(genre)
      if (saysAnime) anime = true
      // The outer folder wins, except that "Foreign Language Movies" yields to "Korean Language".
      val current = language
      if (named != null &&
        (current == null || current == FolderFacts.SOUTH_INDIAN || current == FolderFacts.FOREIGN)
      ) language = named
    }

    fun facts() = FolderFacts(genres.toList(), language, year, anime)
  }

  private fun folderFacts(path: String, source: String): FolderFacts {
    val result = Accumulator()
    result.add(source)
    val parts = path.split('/').filter { it.isNotEmpty() }
    for (i in 0 until parts.size - 1) result.add(parts[i])
    return result.facts()
  }

  private fun qualities(fileName: String): List<String> {
    val lower = fileName.lowercase()
    val result = ArrayList<String>(2)
    if (lower.contains("2160p") || lower.contains("4k") || lower.contains("uhd")) result.add("2160p")
    if (lower.contains("1080p")) result.add("1080p")
    if (lower.contains("720p")) result.add("720p")
    if (lower.contains("480p") || lower.contains("576p") || lower.contains("dvdrip")) result.add("480p")
    return result
  }

  /** Lowercased and accent-free. */
  fun fold(text: String): String =
    if (text.all { it.code < 0x80 }) text.lowercase() else foldName(text)

  /** The folder facts of one title, merged over its files. */
  fun folderFacts(title: Title): FolderFacts = traits(title).folder

  /** [cache] may be shared across titles to read each folder once. */
  fun traits(title: Title, cache: MutableMap<String, FolderFacts> = HashMap()): TitleTraits {
    val genres = ArrayList<String>()
    var language: String? = null
    // The folder language after the dual-audio rule, which is judged for each release.
    var releaseLanguage: String? = null
    val multiAudio = BooleanArray(title.versions.size)
    var year: String? = null
    var anime = false
    val qualities = ArrayList<String>()
    val sources = ArrayList<String>()
    for ((index, version) in title.versions.withIndex()) {
      val media = version.media
      val path = media.relativePath
      val slash = path.lastIndexOf('/')
      val key = media.sourceName + "\u0001" + if (slash < 0) "" else path.substring(0, slash)
      val found = cache.getOrPut(key) { folderFacts(path, media.sourceName) }
      for (genre in found.genres) if (genre !in genres) genres.add(genre)
      if (language == null || language == FolderFacts.SOUTH_INDIAN || language == FolderFacts.FOREIGN) {
        language = found.language ?: language ?: if (anime) "ja" else null
      }
      // A "Hindi" in a dual-audio name is a dub, but only in that release: another release of the
      // title, in a plain Hindi folder, keeps its language.
      multiAudio[index] = path.split('/').any { isMultiAudio(it) } || isMultiAudio(media.entry.name)
      if (releaseLanguage == null || releaseLanguage == FolderFacts.SOUTH_INDIAN || releaseLanguage == FolderFacts.FOREIGN) {
        val own = found.language?.takeIf { !multiAudio[index] || it == "en" }
        releaseLanguage = own ?: releaseLanguage ?: if (anime) "ja" else null
      }
      anime = anime || found.isAnime
      year = year ?: found.year
      for (quality in qualities(media.entry.name)) if (quality !in qualities) qualities.add(quality)
      if (media.sourceName !in sources) sources.add(media.sourceName)
    }
    val folder = FolderFacts(genres, language, year, anime)
    val metadata = title.metadata
    val metadataLanguage = metadata?.language?.trim()?.lowercase()
    var resolved = metadataLanguage?.takeIf { it.isNotEmpty() } ?: releaseLanguage
    if (resolved == null) {
      // Last resort: a language tag in a file name ("Movie.2019.Hindi.1080p.mkv"). Dual-audio releases are skipped.
      outer@ for ((index, version) in title.versions.withIndex()) {
        if (multiAudio[index]) continue
        val lower = version.media.entry.name.lowercase()
        for ((word, code) in fileLanguageWords) {
          if (lower.contains(word) && word in words(lower)) {
            resolved = code
            break@outer
          }
        }
      }
    }
    val years = ArrayList<String>(2)
    val release = TitleYears.valid(metadata?.releaseDate?.take(4))
    val named = TitleYears.fromNames(title, folder.year)
    // A movie's TMDB date and its bracketed year beat a number inside the title ("Blade Runner 2049").
    // A series keeps its own year first.
    val ordered =
      if (title.kind == Kind.MOVIE) listOf(release, named, TitleYears.valid(title.year), TitleYears.valid(folder.year))
      else listOf(TitleYears.valid(title.year), release, TitleYears.valid(folder.year), named)
    for (candidate in ordered) {
      if (candidate != null && candidate !in years) years.add(candidate)
    }
    return TitleTraits(
      genres = metadata?.genres?.takeIf { it.isNotEmpty() } ?: folder.genres,
      language = resolved,
      years = years,
      qualities = qualities,
      sources = sources,
      rating = metadata?.rating ?: 0.0,
      searchText = fold(title.displayName),
      folder = folder,
    )
  }

  /** Display name for a filter value: language codes become names, "" is "Language unknown". */
  fun languageLabel(code: String): String {
    if (code.isEmpty()) return "Language unknown"
    if (code.length > 3) return code
    val name = Locale.forLanguageTag(code).getDisplayLanguage(Locale.ENGLISH)
    return if (name.isEmpty() || name == code) code else name.replaceFirstChar { it.uppercase() }
  }
}
