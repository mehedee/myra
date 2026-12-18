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
 * - Titles that share one TMDB id (two folders, two releases) are one entry: their facts are merged
 *   (every copy's collection, companies and keywords count), watched and progress are the best of the
 *   copies, and every copy gets its links.
 * - Shorts are never entries, also when a collection or the catalogue names them: a part that matches an
 *   on-server short by TMDB id, or that carries a short runtime, is left out of the list and the totals.
 *
 * The work comes in two steps. [membership] decides who belongs where and in which order; it depends on the
 * titles and collections only, so a caller can keep it while nothing of that changed. [FranchiseMembership.apply]
 * adds the personal state: watched, progress, next, last played. It is cheap.
 */
object FranchiseEngine {
  const val MIN_MINUTES = 40
  const val MIN_ON_SERVER = 2

  /** Id of the automatic franchise of a TMDB collection. */
  fun autoId(collectionId: Int) = "c$collectionId"

  fun eligible(title: FranchiseTitle): Boolean =
    title.series || eligibleRuntime(title.runtimeMinutes)

  /** False only for a known runtime under [MIN_MINUTES]. */
  fun eligibleRuntime(minutes: Int?): Boolean = minutes == null || minutes <= 0 || minutes >= MIN_MINUTES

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

  /** One TMDB id on the servers: its merged facts and the ids of every local copy, the first one primary. */
  private class Group(val title: FranchiseTitle, val copies: List<String>)

  private fun merged(titles: List<FranchiseTitle>): List<Group> =
    titles.sortedBy { it.id }.groupBy { it.series to it.providerId }.values.map { copies ->
      val first = copies.first()
      val ids = copies.map { it.id }.distinct()
      if (copies.size == 1) return@map Group(first, ids)
      val collection = copies.firstOrNull { it.collectionId != null }
      Group(
        first.copy(
          collectionId = collection?.collectionId,
          collectionName = collection?.collectionName,
          companyIds = copies.flatMapTo(HashSet()) { it.companyIds },
          keywordIds = copies.flatMapTo(HashSet()) { it.keywordIds },
          releaseDate = copies.firstNotNullOfOrNull { it.releaseDate?.takeIf(String::isNotBlank) },
          runtimeMinutes = copies.firstNotNullOfOrNull { it.runtimeMinutes?.takeIf { m -> m > 0 } } ?: first.runtimeMinutes,
          language = copies.firstNotNullOfOrNull { it.language?.takeIf(String::isNotBlank) },
          title = copies.firstOrNull { it.title != it.id }?.title ?: first.title,
          year = copies.firstNotNullOfOrNull { it.year },
          posterPath = copies.firstNotNullOfOrNull { it.posterPath },
          backdropPath = copies.firstNotNullOfOrNull { it.backdropPath },
        ),
        ids,
      )
    }

  /**
   * The titles whose personal state matters: those a catalogue franchise claims, and those in a
   * collection with two or more titles. Every copy of a TMDB id counts.
   */
  fun relevant(catalogue: FranchiseCatalogue, titles: List<FranchiseTitle>): Set<String> =
    relevantOf(catalogue, merged(titles).filter { eligible(it.title) }).keys

  private fun relevantOf(catalogue: FranchiseCatalogue, usable: List<Group>): Map<String, Boolean> {
    val result = HashMap<String, Boolean>()
    for (group in usable) if (catalogue.franchises.any { claims(it, group.title) }) group.copies.forEach { result[it] = group.title.series }
    usable.filter { !it.title.series && it.title.collectionId != null }.groupBy { it.title.collectionId }
      .forEach { (_, group) -> if (group.size >= MIN_ON_SERVER) group.forEach { g -> g.copies.forEach { result[it] = false } } }
    return result
  }

  /** The collections worth fetching: those with two or more titles, and those of a franchise with a title. */
  fun wantedCollections(catalogue: FranchiseCatalogue, titles: List<FranchiseTitle>): List<Int> =
    wantedOf(catalogue, merged(titles).filter { eligible(it.title) })

  private fun wantedOf(catalogue: FranchiseCatalogue, usable: List<Group>): List<Int> {
    val result = LinkedHashSet<Int>()
    usable.filter { !it.title.series && it.title.collectionId != null }.groupBy { it.title.collectionId!! }
      .forEach { (id, group) -> if (group.size >= MIN_ON_SERVER) result.add(id) }
    for (def in catalogue.franchises) {
      if (def.collections.isNotEmpty() && usable.any { claims(def, it.title) }) result.addAll(def.collections)
    }
    return result.toList()
  }

  /** One entry of a franchise before any personal state. */
  internal class Slot(
    val series: Boolean,
    val tmdb: Int,
    var title: String,
    var date: String?,
    var year: Int?,
    var language: String?,
    val collection: Int?,
    var titleId: String? = null,
    var copies: List<String> = emptyList(),
  ) {
    var storyPosition: Int? = null
    var position: Int = 0
  }

  /** A franchise before any personal state. */
  internal class Frame(
    val id: String,
    val name: String,
    val universe: Boolean,
    val language: String?,
    val overview: String?,
    val hasStoryOrder: Boolean,
    val slots: List<Slot>,
    val posterPath: String?,
    val backdropPath: String?,
    val listed: Boolean,
    /** Every local copy of every title on the servers. */
    val memberIds: List<String>,
  ) {
    val onServer: Int = slots.count { it.titleId != null }
  }

  private fun key(series: Boolean, id: Int) = if (series) -id.toLong() - 1 else id.toLong()

  private fun yearOf(date: String?) = date?.take(4)?.takeIf { it.length == 4 }?.toIntOrNull()

  private fun comparable(text: String) =
    text.lowercase().replace("&", " and ").replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

  /** Membership and order of every franchise, and the links of every title. Pure and independent of personal state. */
  fun membership(
    catalogue: FranchiseCatalogue,
    titles: List<FranchiseTitle>,
    collections: Map<Int, CollectionInfo>,
  ): FranchiseMembership {
    val all = merged(titles)
    val usable = all.filter { eligible(it.title) }
    // TMDB ids of the shorts on the servers: a collection or the catalogue may still name them.
    val shorts = all.filter { !it.title.series && !eligible(it.title) }.mapTo(HashSet()) { it.title.providerId }
    val copiesOf = usable.associate { key(it.title.series, it.title.providerId) to it.copies }
    val built = ArrayList<Frame>()
    for (def in catalogue.franchises) {
      val members = usable.filter { claims(def, it.title) }
      val infos = def.collections.mapNotNull { collections[it] }
      val art = def.artCollection?.let { collections[it] } ?: infos.firstOrNull()
      built.add(build(def.id, def.name, def.isUniverse, def, members, copiesOf, shorts, infos, art))
    }
    val owned = catalogue.franchises.filter { !it.isUniverse }.flatMapTo(HashSet()) { it.collections }
    usable.filter { !it.title.series && it.title.collectionId != null && it.title.collectionId !in owned }
      .groupBy { it.title.collectionId!! }.toSortedMap()
      .forEach { (cid, members) ->
        if (members.size < MIN_ON_SERVER) return@forEach
        val info = collections[cid]
        val name = (info?.name ?: members.firstNotNullOfOrNull { it.title.collectionName } ?: members.first().title.title)
          .removeSuffix(" Collection").trim()
        built.add(build(autoId(cid), name, false, null, members, copiesOf, shorts, listOfNotNull(info), info))
      }
    // A film series held whole by a listed universe is not listed on its own.
    val shown = built.filter { it.universe && it.onServer >= MIN_ON_SERVER }
    val inShownUniverse = shown.flatMapTo(HashSet()) { f -> f.slots.mapNotNull { it.titleId } }
    val frames = built.map { f ->
      val covered = !f.universe && f.slots.mapNotNull { it.titleId }.let { ids -> ids.isNotEmpty() && ids.all { it in inShownUniverse } }
      f.withListed(f.onServer >= MIN_ON_SERVER && !covered)
    }
    return FranchiseMembership(
      frames, links(frames, catalogue), relevantOf(catalogue, usable), wantedOf(catalogue, usable),
    )
  }

  private fun Frame.withListed(listed: Boolean) =
    Frame(id, name, universe, language, overview, hasStoryOrder, slots, posterPath, backdropPath, listed, memberIds)

  /** Personal state laid over a membership. */
  fun derive(
    catalogue: FranchiseCatalogue,
    titles: List<FranchiseTitle>,
    collections: Map<Int, CollectionInfo>,
    states: Map<String, TitleState>,
    today: String,
  ): FranchiseSet = membership(catalogue, titles, collections).apply(states, today)

  private fun links(frames: List<Frame>, catalogue: FranchiseCatalogue): Map<String, List<FranchiseLinkOut>> {
    val order = catalogue.franchises.withIndex().associate { it.value.id to it.index }
    val map = HashMap<String, MutableList<Pair<Frame, Slot>>>()
    for (f in frames) {
      if (f.onServer < MIN_ON_SERVER) continue
      for (e in f.slots) if (e.titleId != null) for (id in e.copies) map.getOrPut(id) { ArrayList() }.add(f to e)
    }
    return map.mapValues { (_, list) ->
      list.sortedWith(
        compareByDescending<Pair<Frame, Slot>> { it.first.universe }
          .thenByDescending { it.first.slots.size }
          .thenBy { order[it.first.id] ?: Int.MAX_VALUE }
          .thenBy { it.first.id },
      ).map { (f, e) -> FranchiseLinkOut(f.id, f.name, e.position, f.slots.size, f.universe) }
    }
  }

  private fun build(
    id: String,
    name: String,
    universe: Boolean,
    def: FranchiseDef?,
    members: List<Group>,
    copiesOf: Map<Long, List<String>>,
    shorts: Set<Int>,
    infos: List<CollectionInfo>,
    art: CollectionInfo?,
  ): Frame {
    val raws = LinkedHashMap<Long, Slot>()
    fun add(raw: Slot) {
      raws.putIfAbsent(key(raw.series, raw.tmdb), raw)
    }
    val exclude = def?.exclude.orEmpty().toSet()
    for (info in infos) for (part in info.parts.orEmpty()) {
      if (part.tmdbId in exclude || part.tmdbId in shorts || !eligibleRuntime(part.runtimeMinutes)) continue
      add(Slot(false, part.tmdbId, part.title, part.releaseDate?.takeIf { it.isNotBlank() }, yearOf(part.releaseDate), part.language, info.id))
    }
    for (ref in def?.films.orEmpty()) {
      if (ref.tmdb in shorts) continue
      add(Slot(false, ref.tmdb, ref.title, ref.releaseDate ?: ref.year?.let { "$it-07-01" }, ref.year, null, null))
    }
    for (ref in def?.series.orEmpty()) add(Slot(true, ref.tmdb, ref.title, ref.releaseDate ?: ref.year?.let { "$it-07-01" }, ref.year, null, null))
    for (g in members) {
      val t = g.title
      val raw = raws[key(t.series, t.providerId)]
        ?: Slot(t.series, t.providerId, t.title, null, null, null, t.collectionId).also { raws[key(t.series, t.providerId)] = it }
      raw.title = t.title.ifBlank { raw.title }
      raw.date = t.releaseDate?.takeIf { it.isNotBlank() } ?: raw.date
      raw.year = yearOf(raw.date) ?: t.year ?: raw.year
      raw.language = t.language?.takeIf { it.isNotBlank() } ?: raw.language
      raw.titleId = t.id
      raw.copies = copiesOf[key(t.series, t.providerId)] ?: g.copies
    }
    // Release order: dated entries by date, undated last; the TMDB id breaks ties.
    val ordered = raws.values.sortedWith(
      compareBy<Slot> { it.date == null }.thenBy { it.date.orEmpty() }.thenBy { it.series }.thenBy { it.tmdb },
    )
    ordered.forEachIndexed { index, slot -> slot.position = index + 1 }
    val story = def?.story.orEmpty()
    var storyPlaced = false
    if (story.isNotEmpty()) {
      var next = 1
      val placed = HashSet<Slot>()
      fun place(raw: Slot) {
        if (placed.add(raw)) raw.storyPosition = next++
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
      storyPlaced = placed.isNotEmpty()
    }
    val language = def?.language ?: ordered.mapNotNull { it.language }.groupingBy { it }.eachCount()
      .entries.maxWithOrNull(compareBy<Map.Entry<String, Int>> { it.value }.thenByDescending { it.key })?.key
    val first = members.firstOrNull()?.title
    return Frame(
      id = id,
      name = name,
      universe = universe,
      language = language,
      overview = def?.overview ?: art?.overview?.takeIf { it.isNotBlank() },
      hasStoryOrder = story.isNotEmpty() && storyPlaced,
      slots = ordered,
      posterPath = art?.posterPath ?: first?.posterPath,
      backdropPath = art?.backdropPath ?: members.firstNotNullOfOrNull { it.title.backdropPath },
      listed = false,
      memberIds = members.flatMap { it.copies },
    )
  }
}

/**
 * Who belongs to which franchise, in which order, and the links of every title. It depends on the titles
 * and collections only. Keep it while those stay the same and call [apply] when only the personal state moved.
 */
class FranchiseMembership internal constructor(
  private val frames: List<FranchiseEngine.Frame>,
  private val links: Map<String, List<FranchiseLinkOut>>,
  /** Titles whose personal state matters, with whether each is a series. */
  val relevant: Map<String, Boolean>,
  /** The collections worth fetching. */
  val wantedCollections: List<Int>,
) {
  /** Adds the personal state: watched, progress, declined, next and last played. [today] is "yyyy-MM-dd". */
  fun apply(states: Map<String, TitleState>, today: String): FranchiseSet =
    FranchiseSet(frames.map { it.state(states, today) }, links)

  private fun FranchiseEngine.Frame.state(states: Map<String, TitleState>, today: String): Franchise {
    val entries = slots.map { slot ->
      val state = if (slot.titleId == null) null else best(slot.copies, states)
      val status = when {
        slot.titleId == null -> if (slot.date == null || slot.date!! > today) EntryStatus.UPCOMING else EntryStatus.NOT_ON_SERVERS
        state!!.watched -> EntryStatus.WATCHED
        (state.progress ?: 0f) > 0f -> EntryStatus.IN_PROGRESS
        else -> EntryStatus.UNWATCHED
      }
      FranchiseEntry(
        position = slot.position,
        storyPosition = slot.storyPosition,
        tmdbId = slot.tmdb,
        series = slot.series,
        titleId = slot.titleId,
        title = slot.title,
        year = slot.year,
        releaseDate = slot.date,
        status = status,
        progress = state?.progress,
        declined = state?.declined == true,
        otherTitleIds = slot.copies.filter { it != slot.titleId },
      )
    }
    val onServer = entries.filter { it.titleId != null }
    val next = onServer.firstOrNull { it.status != EntryStatus.WATCHED && !it.declined }
    val released = entries.filter { it.status != EntryStatus.UPCOMING }.mapNotNull { it.year }
    val years = if (released.isEmpty()) null else
      if (released.min() == released.max()) "${released.min()}" else "${released.min()} \u2013 ${released.max()}"
    return Franchise(
      id = id,
      name = name,
      universe = universe,
      language = language,
      overview = overview,
      years = years,
      hasStoryOrder = hasStoryOrder,
      entries = entries,
      onServer = onServer.size,
      watched = onServer.count { it.status == EntryStatus.WATCHED },
      nextTitleId = next?.titleId,
      nextTitle = next?.title,
      lastPlayed = memberIds.mapNotNull { states[it]?.lastPlayed }.maxOrNull(),
      posterPath = posterPath,
      backdropPath = backdropPath,
      listed = listed,
    )
  }

  /** The best state over the copies of one title: watched or declined on any, the furthest progress, the latest play. */
  private fun best(copies: List<String>, states: Map<String, TitleState>): TitleState {
    val list = copies.mapNotNull { states[it] }
    if (list.isEmpty()) return TitleState()
    if (list.size == 1) return list.single()
    val watched = list.any { it.watched }
    return TitleState(
      watched = watched,
      progress = if (watched) 1f else list.mapNotNull { it.progress }.maxOrNull(),
      declined = list.any { it.declined },
      lastPlayed = list.mapNotNull { it.lastPlayed }.maxOrNull(),
    )
  }
}
