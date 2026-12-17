package com.mehedee.myra.tv.core

import java.time.LocalDate
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * A whole series laid out for browsing: numbered seasons with their gaps, then Specials, then
 * files that carry no episode number.
 */
class SeriesOutline(
  versions: List<Version>,
  metadata: Metadata?,
  today: String = LocalDate.now().toString(),
) {
  constructor(title: Title, today: String = LocalDate.now().toString()) :
    this(title.versions, title.metadata, today)

  /** One episode, in the library or known to be missing from it. */
  data class Entry(
    val season: Int,
    val number: Int,
    /** Every release, best first. Empty when the episode is not in the library. */
    val versions: List<Version>,
    val info: EpisodeInfo?,
    /** Position counted from the first episode of the series, when known for certain. */
    val overall: Int?,
  ) {
    val id: String get() = "$season|$number"
    val isMissing: Boolean get() = versions.isEmpty()
    val name: String get() = info?.name?.takeIf { it.isNotEmpty() } ?: "Episode $number"
    val numberedName: String get() = if (name == "Episode $number") name else "$number. $name"
    val code: String get() = "S$season E$number"
    /** The release with playback progress that was used last. */
    val played: Version? get() = versions.filter { it.lastPlayed != null }.maxByOrNull { it.lastPlayed!! }
    val isFinished: Boolean get() = played?.let(::isFinished) ?: false
    /** 0 to 1 while the episode is part way through, otherwise null. */
    val progress: Double?
      get() {
        val p = played ?: return null
        if (isFinished(p) || p.progressSeconds < 5 || p.duration <= 0) return null
        return min(1.0, p.progressSeconds / p.duration)
      }
    val minutesLeft: Int?
      get() {
        val p = played ?: return null
        if (progress == null) return null
        return max(1, ((p.duration - p.progressSeconds) / 60).roundToInt())
      }
  }

  /** [number] is the TMDB season number; 0 is Specials. */
  data class Season(val number: Int, val entries: List<Entry>) {
    val title: String get() = if (number == 0) "Specials" else "Season $number"
    val available: Int get() = entries.count { !it.isMissing }
    val missing: Int get() = entries.size - available
    val isMissing: Boolean get() = available == 0
    fun watched(all: Boolean): Int = if (all) available else entries.count { it.isFinished }
  }

  data class Range(val index: Int, val first: Int, val last: Int) {
    val title: String get() = if (first == last) "$first" else "$first–$last"
  }

  val seasons: List<Season>
  val specials: Season?
  val otherFiles: List<Version>

  init {
    val files = HashMap<Int, HashMap<Int, MutableList<Version>>>()
    val other = ArrayList<Version>()
    for (version in versions) {
      val episode = version.episode
      if (episode == null) {
        other.add(version)
        continue
      }
      files.getOrPut(version.season ?: 1) { HashMap() }.getOrPut(episode) { ArrayList() }.add(version)
    }
    otherFiles = other

    fun info(season: Int, episode: Int) = metadata?.episodes?.get("$season|$episode")
    fun entry(season: Int, number: Int, overall: Int?) =
      Entry(season, number, BestVersionPicker.ranked(files[season]?.get(number).orEmpty()), info(season, number), overall)
    // Episodes that have not aired yet are not missing.
    fun aired(season: Int, number: Int): Boolean {
      val date = info(season, number)?.airDate
      return date.isNullOrEmpty() || date <= today
    }

    val result = ArrayList<Season>()
    var countedBefore: Int? = 0
    var previousMaximum = 0
    val last = files.keys.filter { it > 0 }.maxOrNull()
    if (last != null && last <= 200) {
      for (season in 1..last) {
        val present = files[season]?.keys?.toSet().orEmpty()
        val known = metadata?.seasonCounts?.get("$season")
        val numbers = present.toSortedSet()
        var absolute = false
        val low = present.minOrNull()
        val high = present.maxOrNull()
        if (low != null && high != null) {
          // Files numbered through the whole run ("0958") continue from the previous season.
          absolute = season > 1 && low > max(previousMaximum, 1) && low > (known ?: 0)
          val first = if (absolute) low else min(low, 1)
          val end = if (absolute) high else max(high, known ?: high)
          if (end - first < MAXIMUM_GAP || end - first < present.size * 2) {
            numbers.addAll((first..end).filter { aired(season, it) })
          }
          previousMaximum = max(previousMaximum, high)
        } else if (known != null && known > 0 && known <= MAXIMUM_GAP) {
          numbers.clear()
          numbers.addAll((1..known).filter { aired(season, it) })
        }
        val offset = countedBefore
        result.add(
          Season(
            season,
            numbers.map { number ->
              val overall =
                if (absolute) number else if (last > 1) offset?.let { it + number } else null
              entry(season, number, overall)
            },
          )
        )
        // Overall numbers stay certain only while every earlier season's length is known.
        countedBefore = if (absolute) null else known?.let { count -> countedBefore?.plus(count) }
      }
    }
    seasons = result
    specials = files[0]?.let { episodes -> Season(0, episodes.keys.sorted().map { entry(0, it, null) }) }
  }

  val isEmpty: Boolean get() = seasons.isEmpty() && specials == null && otherFiles.isEmpty()

  /** Numbered episodes in the library, in order across seasons. */
  val playable: List<Entry> get() = seasons.flatMap { s -> s.entries.filter { !it.isMissing } }

  fun season(number: Int): Season? = if (number == 0) specials else seasons.firstOrNull { it.number == number }

  private fun Entry.holds(versionId: String) = versions.any { it.id == versionId }

  fun entryContaining(versionId: String): Entry? =
    (seasons + listOfNotNull(specials)).firstNotNullOfOrNull { s -> s.entries.firstOrNull { it.holds(versionId) } }

  /** The next or previous episode in the library. Specials never lead into the numbered run. */
  fun neighbour(versionId: String, offset: Int): Entry? {
    val list = specials?.entries?.takeIf { entries -> entries.any { it.holds(versionId) } } ?: playable
    val index = list.indexOfFirst { it.holds(versionId) }
    return if (index < 0) null else list.getOrNull(index + offset)
  }

  /** The unfinished episode watched last, else the one after the last finished, else the first. */
  val nextUp: Entry?
    get() {
      val list = playable
      val latest = list.withIndex().filter { it.value.played != null }.maxByOrNull { it.value.played!!.lastPlayed!! }
      if (latest != null) {
        if (!latest.value.isFinished) return latest.value
        return list.getOrNull(latest.index + 1) ?: latest.value
      }
      return list.firstOrNull() ?: specials?.entries?.firstOrNull { !it.isMissing }
    }

  /**
   * Finds an episode from "S14E3", "14x3" or a bare number. A bare number matches the count from
   * the start of the series when known, otherwise an episode number in the current season.
   */
  fun find(text: String, currentSeason: Int): Entry? {
    val query = text.trim().lowercase()
    episodeQuery.matchEntire(query)?.let { match ->
      val season = asciiInt(match.groupValues[1])
      val number = asciiInt(match.groupValues[2])
      if (season != null && number != null) {
        return season(season)?.entries?.firstOrNull { it.number == number }
      }
    }
    val number = query.toIntOrNull()?.takeIf { it > 0 } ?: return null
    val current = season(currentSeason)?.entries?.firstOrNull { it.number == number }
    if (current != null && (number <= RANGE_THRESHOLD || seasons.size == 1)) return current
    val all = seasons.flatMap { it.entries }
    return all.firstOrNull { it.overall == number }
      ?: current
      ?: all.filter { it.number == number }.singleOrNull()
  }

  companion object {
    /** Seasons longer than this are split into ranges. */
    const val RANGE_THRESHOLD = 30
    const val RANGE_SIZE = 25
    /** Gaps are only filled while they stay believable. */
    const val MAXIMUM_GAP = 400

    private val episodeQuery =
      Regex("s?\\s*([0-9]{1,3})\\s*(?:e|x|ep|episode)\\s*([0-9]{1,4})")

    fun isFinished(version: Version): Boolean =
      version.duration > 0 && version.progressSeconds >= version.duration - 10

    /** Ranges of 25 for a long season; empty when the season is short enough to list whole. */
    fun ranges(season: Season): List<Range> {
      if (season.entries.size <= RANGE_THRESHOLD) return emptyList()
      return season.entries.chunked(RANGE_SIZE).mapIndexed { index, chunk ->
        Range(index, chunk.first().number, chunk.last().number)
      }
    }

    fun entries(season: Season, range: Int): List<Entry> {
      if (season.entries.size <= RANGE_THRESHOLD) return season.entries
      val start = min(max(0, range), (season.entries.size - 1) / RANGE_SIZE) * RANGE_SIZE
      return season.entries.subList(start, min(season.entries.size, start + RANGE_SIZE))
    }

    fun rangeIndex(number: Int, season: Season): Int {
      if (season.entries.size <= RANGE_THRESHOLD) return 0
      val offset = season.entries.indexOfFirst { it.number == number }
      return if (offset < 0) 0 else offset / RANGE_SIZE
    }
  }
}
