package com.mehedee.myra.tv.core

/** Where one file belongs: the title it joins and the episode it carries. */
data class Placement(
  val key: String,
  val name: String,
  val year: String?,
  val kind: Kind,
  val season: Int?,
  val episode: Int?,
)

object EntertainmentGrouping {
  /** Decides which title one file joins. Pure and independent of every other file. */
  fun placement(fileName: String, url: String, correction: MatchCorrection? = null): Placement {
    val folder = SeriesFolder.read(url) ?: return filePlacement(fileName, url, correction)
    // The folders name the series; the file only says which episode it is.
    val identity = MediaIdentity.parse(fileName)
    var season = identity.season?.let(::asciiInt)
    var episode = identity.episode?.let(::asciiInt)
    if (episode == null) {
      EpisodeNumber.read(fileName)?.let {
        season = it.season
        episode = it.episode
      }
    }
    val name = correction?.title ?: folder.name
    val year = if (correction != null) correction.year else folder.year
    val kind = correction?.kind ?: Kind.SERIES
    return Placement(
      key = "${kind.id}|${normalized(name)}|${year.orEmpty()}",
      name = name,
      year = year,
      kind = kind,
      // A file with no episode number keeps no season, so it lists under Other Files.
      season = if (episode == null) null else season ?: folder.season ?: 1,
      episode = episode,
    )
  }

  fun normalized(name: String): String = foldName(name).trimSpaces()

  /** Placement from the file name alone: the rule for movies, and for every file before 5.0. */
  fun filePlacement(fileName: String, url: String, correction: MatchCorrection? = null): Placement {
    val identity = MediaIdentity.parse(fileName)
    val season = identity.season?.let(::asciiInt)
    val episode = identity.episode?.let(::asciiInt)
    val name = correction?.title ?: identity.title
    val year = correction?.year ?: identity.year
    val kind = correction?.kind ?: if (episode == null) Kind.MOVIE else Kind.SERIES
    val normalized = normalized(name)
    // A year, episode token, or explicit correction is required to merge across files.
    val confident = year != null || episode != null || correction != null
    val key =
      when {
        confident -> "${kind.id}|$normalized|${year.orEmpty()}"
        Version.qualityTokens(fileName).isNotEmpty() -> {
          val parent = MediaUrl.parse(url)?.deletingLastPathComponent()?.toString() ?: url
          "folder|$parent|$normalized"
        }
        else -> "file|$url"
      }
    return Placement(key, name, year, kind, season, episode)
  }

  /** Sort key for title names: case and accents ignored, digit runs compared as numbers. */
  fun sortKey(name: String): String {
    val result = StringBuilder()
    val digits = StringBuilder()
    fun flush() {
      if (digits.isEmpty()) return
      repeat(12 - digits.length) { result.append('0') }
      result.append(digits)
      digits.clear()
    }
    for (character in foldName(name)) {
      if (character in '0'..'9') {
        digits.append(character)
        continue
      }
      flush()
      result.append(character)
    }
    flush()
    return result.toString()
  }

  val versionOrder: Comparator<Version> = Comparator { a, b ->
    var result = (a.season ?: 0).compareTo(b.season ?: 0)
    if (result == 0) result = (a.episode ?: 0).compareTo(b.episode ?: 0)
    if (result == 0) result = swiftCompare(a.media.entry.name, b.media.entry.name)
    if (result == 0) result = swiftCompare(a.id, b.id)
    result
  }

  fun orderVersions(versions: List<Version>): List<Version> = versions.sortedWith(versionOrder)

  /** Groups files into titles, sorted by name. [corrections] is keyed by file URL. */
  fun group(versions: List<Version>, corrections: Map<String, MatchCorrection> = emptyMap()): List<Title> {
    val placements = LinkedHashMap<String, Placement>()
    val members = HashMap<String, MutableList<Version>>()
    for (version in versions) {
      val placement = placement(version.media.entry.name, version.media.entry.url, corrections[version.id])
      placements.getOrPut(placement.key) { placement }
      members.getOrPut(placement.key) { ArrayList() }
        .add(version.copy(season = placement.season, episode = placement.episode))
    }
    return placements.values
      .map { Title(it.key, it.name, it.year, it.kind, orderVersions(members.getValue(it.key))) }
      .map { sortKey(it.name) to it }
      .sortedWith { a, b ->
        val result = swiftCompare(a.first, b.first)
        if (result != 0) result else swiftCompare(a.second.id, b.second.id)
      }
      .map { it.second }
  }
}
