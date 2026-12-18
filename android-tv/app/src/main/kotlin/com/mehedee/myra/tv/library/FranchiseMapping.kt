package com.mehedee.myra.tv.library

import com.mehedee.myra.tv.core.franchise.EntryStatus
import com.mehedee.myra.tv.core.franchise.Franchise
import com.mehedee.myra.tv.core.franchise.FranchiseLinkOut
import com.mehedee.myra.tv.core.franchise.TmdbArt
import com.mehedee.myra.tv.core.home.TitleFacetDerivation
import com.mehedee.myra.tv.ui.model.Art
import com.mehedee.myra.tv.ui.model.FranchiseCard
import com.mehedee.myra.tv.ui.model.FranchiseDetail
import com.mehedee.myra.tv.ui.model.FranchiseEntry
import com.mehedee.myra.tv.ui.model.FranchiseKind
import com.mehedee.myra.tv.ui.model.FranchiseLink
import com.mehedee.myra.tv.ui.model.FranchiseStatus
import com.mehedee.myra.tv.ui.model.TitleCard

/** The personal setting that holds the hidden franchise ids, joined by commas. */
internal const val HIDDEN_FRANCHISES = "franchises.hidden"

internal fun parseHidden(text: String?): Set<String> =
  text.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()

internal fun hiddenText(ids: Set<String>): String? = ids.sorted().joinToString(",").ifEmpty { null }

/** The wide art of a franchise: the backdrop, else the poster, blurred. A franchise without both gets a palette. */
internal fun franchiseArt(franchise: Franchise): Art {
  val backdrop = TmdbArt.url("w1280", franchise.backdropPath)
  if (backdrop != null) return art(franchise.id, backdrop)
  return art(franchise.id, TmdbArt.url("w342", franchise.posterPath)).let { if (it.url != null) it.copy(blurred = true) else it }
}

private fun Franchise.kind() = if (universe) FranchiseKind.UNIVERSE else FranchiseKind.SERIES

internal fun Franchise.card() = FranchiseCard(
  id = id,
  name = name,
  kind = kind(),
  art = franchiseArt(this),
  languageLabel = language?.takeIf { it.isNotBlank() }?.let(TitleFacetDerivation::languageLabel),
  onServer = onServer,
  watched = watched,
  nextTitleId = nextTitleId,
  nextLabel = nextTitle,
  total = total,
  firstYear = entries.mapNotNull { it.year }.minOrNull(),
  lastYear = entries.mapNotNull { it.year }.maxOrNull(),
)

/**
 * The card for the Home row, which shows no World title: null when the franchise's titles on the servers are
 * mostly World titles (more than half), or when none is left after leaving them out. Otherwise the counts, "next"
 * and Play follow the non-World titles only; when all of those are watched, Play starts the first of them again.
 * [isWorld] says whether a title id is a World title.
 */
internal fun Franchise.homeCard(isWorld: (String) -> Boolean): FranchiseCard? {
  val onServers = entries.filter { it.titleId != null }
  val own = onServers.filter { !isWorld(it.titleId!!) }
  if (own.isEmpty() || (onServers.size - own.size) * 2 > onServers.size) return null
  val next = own.firstOrNull { it.status != EntryStatus.WATCHED && !it.declined }
  return card().copy(
    onServer = own.size,
    watched = own.count { it.status == EntryStatus.WATCHED },
    nextTitleId = (next ?: own.first()).titleId,
    nextLabel = next?.title,
  )
}

private fun EntryStatus.ui() = when (this) {
  EntryStatus.WATCHED -> FranchiseStatus.WATCHED
  EntryStatus.IN_PROGRESS -> FranchiseStatus.IN_PROGRESS
  EntryStatus.UNWATCHED -> FranchiseStatus.UNWATCHED
  EntryStatus.NOT_ON_SERVERS -> FranchiseStatus.NOT_ON_SERVERS
  EntryStatus.UPCOMING -> FranchiseStatus.UPCOMING
}

/** [cards] holds the title cards of the entries that are on the servers, by title id. */
internal fun Franchise.detail(cards: Map<String, TitleCard>): FranchiseDetail {
  val card = card()
  return FranchiseDetail(
    id = id,
    name = name,
    kind = card.kind,
    art = card.art,
    languageLabel = card.languageLabel,
    onServer = onServer,
    watched = watched,
    nextTitleId = nextTitleId,
    nextLabel = nextTitle,
    overview = overview,
    years = years,
    hasStoryOrder = hasStoryOrder,
    entries = entries.map { entry ->
      FranchiseEntry(
        position = entry.position,
        storyPosition = entry.storyPosition,
        tmdbId = entry.tmdbId,
        titleId = entry.titleId,
        title = entry.title,
        year = entry.year,
        status = entry.status.ui(),
        progress = entry.progress?.takeIf { entry.status == EntryStatus.IN_PROGRESS },
        isSeries = entry.series,
        card = entry.titleId?.let(cards::get),
        declined = entry.declined,
      )
    },
    total = total,
    firstYear = card.firstYear,
    lastYear = card.lastYear,
  )
}

internal fun FranchiseLinkOut.link() = FranchiseLink(franchiseId, name, position, total)

/** The franchise watched last first, then the one with the most titles on the servers, then by name. */
internal val franchiseOrder: Comparator<Franchise> =
  compareByDescending<Franchise> { it.lastPlayed ?: Long.MIN_VALUE }.thenByDescending { it.onServer }.thenBy { it.name.lowercase() }
