package com.mehedee.myra.tv.core.franchise

/**
 * Turns the catalogue, the titles on the servers and the fetched collections into franchises.
 * Pure: no database, no clock (the caller passes today), no network. Rules:
 *
 * - A title joins every franchise that claims it, so one film can be in several.
 * - Films shorter than [MIN_MINUTES] (shorts, TV specials) are not entries and not counted.
 * - A series is an entry only when a catalogue franchise lists its TMDB id. No name matching.
 * - Every TMDB collection with two or more titles on the servers is a franchise of its own
 *   ("c" + collection id), unless a catalogue series franchise already owns that collection.
 * - A franchise is listed with two or more titles on the servers. A film series that a listed
 *   universe already holds whole is not listed (it stays reachable by id and as an "also in" link).
 * - Position is the place in release order over the full list, so it does not move with the library.
 */
object FranchiseEngine {
  const val MIN_MINUTES = 40
  const val MIN_ON_SERVER = 2

  /** Id of the automatic franchise of a TMDB collection. */
  fun autoId(collectionId: Int) = "c$collectionId"

  fun eligible(title: FranchiseTitle): Boolean =
    title.series || title.runtimeMinutes == null || title.runtimeMinutes <= 0 || title.runtimeMinutes >= MIN_MINUTES

  /** Whether [def] claims [title]. */
  fun claims(def: FranchiseDef, title: FranchiseTitle): Boolean {
    if (title.series) return def.series.any { it.tmdb == title.providerId }
    if (title.providerId in def.exclude) return false
    if (def.films.any { it.tmdb == title.providerId }) return true
    if (title.collectionId != null && title.collectionId in def.collections) return true
    if (def.keywords.isNotEmpty() && title.keywordIds.any { it in def.keywords }) {
      if (def.keywordAlone) return true
      if (def.companies.isNotEmpty() && title.companyIds.any { it in def.companies }) return true
    }
    return false
  }

  /** The TMDB ids that the catalogue names, so a lookup can read the titles they match. */
  fun explicitIds(catalogue: FranchiseCatalogue): Pair<Set<Int>, Set<Int>> =
    catalogue.franchises.flatMapTo(HashSet()) { d -> d.films.map { it.tmdb } } to
      catalogue.franchises.flatMapTo(HashSet()) { d -> d.series.map { it.tmdb } }

  /**
   * The titles whose personal state matters: those a catalogue franchise claims, and those in a
   * collection with two or more titles.
   */
  fun relevant(catalogue: FranchiseCatalogue, titles: List<FranchiseTitle>): Set<String> {
    val usable = titles.filter(::eligible)
    val result = HashSet<String>()
    for (title in usable) if (catalogue.franchises.any { claims(it, title) }) result.add(title.id)
    usable.filter { !it.series && it.collectionId != null }.groupBy { it.collectionId }
      .forEach { (_, group) -> if (group.size >= MIN_ON_SERVER) group.mapTo(result) { it.id } }
    return result
  }

  /** The collections worth fetching: those with two or more titles, and those of a franchise with a title. */
  fun wantedCollections(catalogue: FranchiseCatalogue, titles: List<FranchiseTitle>): List<Int> {
    val usable = titles.filter(::eligible)
    val result = LinkedHashSet<Int>()
    usable.filter { !it.series && it.collectionId != null }.groupBy { it.collectionId!! }
      .forEach { (id, group) -> if (group.size >= MIN_ON_SERVER) result.add(id) }
    for (def in catalogue.franchises) {
      if (def.collections.isNotEmpty() && usable.any { claims(def, it) }) result.addAll(def.collections)
    }
    return result.toList()
  }

  private class Raw(
    val series: Boolean,
    val tmdb: Int,
    var title: String,
    var date: String?,
    var year: Int?,
    var language: String?,
    val collection: Int?,
    var titleId: String? = null,
    var state: TitleState? = null,
  )

  private fun key(series: Boolean, id: Int) = if (series) -id.toLong() - 1 else id.toLong()

  private fun yearOf(date: String?) = date?.take(4)?.takeIf { it.length == 4 }?.toIntOrNull()

  private fun comparable(text: String) =
    text.lowercase().replace("&", " and ").replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

  fun derive(
    catalogue: FranchiseCatalogue,
    titles: List<FranchiseTitle>,
    collections: Map<Int, CollectionInfo>,
    states: Map<String, TitleState>,
    today: String,
  ): FranchiseSet {
    // One title per TMDB id: duplicates of the same film (two folders) count once.
    val usable = titles.filter(::eligible).sortedBy { it.id }
      .distinctBy { it.series to it.providerId }
    val built = ArrayList<Franchise>()
    val definitions = ArrayList<Boolean>()
    for (def in catalogue.franchises) {
      val members = usable.filter { claims(def, it) }
      val cids = def.collections
      val infos = cids.mapNotNull { collections[it] }
      val art = def.artCollection?.let { collections[it] } ?: infos.firstOrNull()
      built.add(build(def.id, def.name, def.isUniverse, def, members, infos, art, states, today))
      definitions.add(true)
    }
    val owned = catalogue.franchises.filter { !it.isUniverse }.flatMapTo(HashSet()) { it.collections }
    usable.filter { !it.series && it.collectionId != null && it.collectionId !in owned }
      .groupBy { it.collectionId!! }.toSortedMap()
      .forEach { (cid, members) ->
        if (members.size < MIN_ON_SERVER) return@forEach
        val info = collections[cid]
        val name = (info?.name ?: members.firstNotNullOfOrNull { it.collectionName } ?: members.first().title)
          .removeSuffix(" Collection").trim()
        built.add(build(autoId(cid), name, false, null, members, listOfNotNull(info), info, states, today, cid))
      }
    // A film series held whole by a listed universe is not listed on its own.
    val shown = built.filter { it.universe && it.hasTwoOnServer }
    val inShownUniverse = shown.flatMapTo(HashSet()) { f -> f.entries.mapNotNull { it.titleId } }
    val result = built.map { f ->
      val covered = !f.universe && f.entries.mapNotNull { it.titleId }.let { ids -> ids.isNotEmpty() && ids.all { it in inShownUniverse } }
      f.copy(listed = f.hasTwoOnServer && !covered)
    }
    return FranchiseSet(result, links(result, catalogue))
  }

  private fun links(franchises: List<Franchise>, catalogue: FranchiseCatalogue): Map<String, List<FranchiseLinkOut>> {
    val order = catalogue.franchises.withIndex().associate { it.value.id to it.index }
    val map = HashMap<String, MutableList<Pair<Franchise, FranchiseEntry>>>()
    for (f in franchises) {
      if (!f.hasTwoOnServer) continue
      for (e in f.entries) e.titleId?.let { map.getOrPut(it) { ArrayList() }.add(f to e) }
    }
    return map.mapValues { (_, list) ->
      list.sortedWith(
        compareByDescending<Pair<Franchise, FranchiseEntry>> { it.first.universe }
          .thenByDescending { it.first.total }
          .thenBy { order[it.first.id] ?: Int.MAX_VALUE }
          .thenBy { it.first.id },
      ).map { (f, e) -> FranchiseLinkOut(f.id, f.name, e.position, f.total, f.universe) }
    }
  }

  private fun build(
    id: String,
    name: String,
    universe: Boolean,
    def: FranchiseDef?,
    members: List<FranchiseTitle>,
    infos: List<CollectionInfo>,
    art: CollectionInfo?,
    states: Map<String, TitleState>,
    today: String,
    autoCollection: Int? = null,
  ): Franchise {
    val raws = LinkedHashMap<Long, Raw>()
    fun add(raw: Raw) {
      raws.putIfAbsent(key(raw.series, raw.tmdb), raw)
    }
    val exclude = def?.exclude.orEmpty().toSet()
    for (info in infos) for (part in info.parts.orEmpty()) {
      if (part.tmdbId in exclude) continue
      add(Raw(false, part.tmdbId, part.title, part.releaseDate?.takeIf { it.isNotBlank() }, yearOf(part.releaseDate), part.language, info.id))
    }
    for (ref in def?.films.orEmpty()) add(Raw(false, ref.tmdb, ref.title, ref.releaseDate ?: ref.year?.let { "$it-07-01" }, ref.year, null, null))
    for (ref in def?.series.orEmpty()) add(Raw(true, ref.tmdb, ref.title, ref.releaseDate ?: ref.year?.let { "$it-07-01" }, ref.year, null, null))
    for (t in members) {
      val raw = raws[key(t.series, t.providerId)]
        ?: Raw(t.series, t.providerId, t.title, null, null, null, t.collectionId).also { raws[key(t.series, t.providerId)] = it }
      raw.title = t.title.ifBlank { raw.title }
      raw.date = t.releaseDate?.takeIf { it.isNotBlank() } ?: raw.date
      raw.year = yearOf(raw.date) ?: t.year ?: raw.year
      raw.language = t.language?.takeIf { it.isNotBlank() } ?: raw.language
      raw.titleId = t.id
      raw.state = states[t.id] ?: TitleState()
    }
    // Release order: dated entries by date, undated last; the TMDB id breaks ties.
    val ordered = raws.values.sortedWith(
      compareBy<Raw> { it.date == null }.thenBy { it.date.orEmpty() }.thenBy { it.series }.thenBy { it.tmdb },
    )
    val story = def?.story.orEmpty()
    val storyPositions = HashMap<Raw, Int>()
    if (story.isNotEmpty()) {
      var next = 1
      fun place(raw: Raw) {
        if (raw !in storyPositions) storyPositions[raw] = next++
      }
      for (ref in story) {
        when {
          ref.collection != null -> ordered.filter { it.collection == ref.collection }.forEach(::place)
          ref.tmdb != null -> ordered.firstOrNull { it.tmdb == ref.tmdb }?.let(::place)
          ref.title != null -> {
            val wanted = comparable(ref.title)
            ordered.firstOrNull { comparable(it.title) == wanted && (ref.year == null || it.year == ref.year) }?.let(::place)
          }
        }
      }
      ordered.forEach(::place)
    }
    val entries = ordered.mapIndexed { index, raw ->
      val state = raw.state
      val status = when {
        raw.titleId == null -> if (raw.date == null || raw.date!! > today) EntryStatus.UPCOMING else EntryStatus.NOT_ON_SERVERS
        state!!.watched -> EntryStatus.WATCHED
        (state.progress ?: 0f) > 0f -> EntryStatus.IN_PROGRESS
        else -> EntryStatus.UNWATCHED
      }
      FranchiseEntry(
        position = index + 1,
        storyPosition = storyPositions[raw],
        tmdbId = raw.tmdb,
        series = raw.series,
        titleId = raw.titleId,
        title = raw.title,
        year = raw.year,
        releaseDate = raw.date,
        status = status,
        progress = state?.progress,
        declined = state?.declined == true,
      )
    }
    val onServer = entries.filter { it.titleId != null }
    val next = onServer.firstOrNull { it.status != EntryStatus.WATCHED && !it.declined }
    val language = def?.language ?: ordered.mapNotNull { it.language }.groupingBy { it }.eachCount()
      .entries.maxWithOrNull(compareBy<Map.Entry<String, Int>> { it.value }.thenByDescending { it.key })?.key
    val released = entries.filter { it.status != EntryStatus.UPCOMING }.mapNotNull { it.year }
    val years = if (released.isEmpty()) null else
      if (released.min() == released.max()) "${released.min()}" else "${released.min()} \u2013 ${released.max()}"
    val first = members.firstOrNull()
    return Franchise(
      id = id,
      name = name,
      universe = universe,
      language = language,
      overview = def?.overview ?: art?.overview?.takeIf { it.isNotBlank() },
      years = years,
      hasStoryOrder = story.isNotEmpty() && storyPositions.isNotEmpty(),
      entries = entries,
      onServer = onServer.size,
      watched = onServer.count { it.status == EntryStatus.WATCHED },
      nextTitleId = next?.titleId,
      nextTitle = next?.title,
      lastPlayed = members.mapNotNull { states[it.id]?.lastPlayed }.maxOrNull(),
      posterPath = art?.posterPath ?: first?.posterPath,
      backdropPath = art?.backdropPath ?: members.firstNotNullOfOrNull { it.backdropPath },
      listed = false,
    )
  }
}
