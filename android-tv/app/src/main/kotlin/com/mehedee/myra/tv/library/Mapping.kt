package com.mehedee.myra.tv.library

import com.mehedee.myra.tv.core.EntertainmentPersonalData
import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.core.SeriesOutline
import com.mehedee.myra.tv.core.Version
import com.mehedee.myra.tv.core.home.AudioLanguageParser
import com.mehedee.myra.tv.core.home.AudioLanguages
import com.mehedee.myra.tv.core.home.TitleFacetDerivation
import com.mehedee.myra.tv.core.home.TitleRecord
import com.mehedee.myra.tv.core.home.TitleYears
import com.mehedee.myra.tv.data.ContinueWatching
import com.mehedee.myra.tv.data.TitleSummary
import com.mehedee.myra.tv.data.index.IndexProgress
import com.mehedee.myra.tv.data.index.ScanState
import com.mehedee.myra.tv.ui.model.*
import java.time.DayOfWeek
import java.util.Locale
import kotlin.math.ceil

/** The personal facts that decorate every card. */
data class Marks(
  val personal: EntertainmentPersonalData,
  /** Most recently played first. */
  val resume: Map<String, ResumeInfo>,
)

private val placeholderColors = listOf(
  0xFF1E5F74 to 0xFF0B1F2A, 0xFF8A3B2E to 0xFF231012, 0xFF4B3F8F to 0xFF15122B,
  0xFF2F6B4F to 0xFF0D2118, 0xFF9A6A1F to 0xFF2A1B08, 0xFF7A2F5C to 0xFF230E1C,
  0xFF35557F to 0xFF101A2B, 0xFF1F7A7A to 0xFF0A2222,
)

/** Artwork with a stable fallback palette; without a URL the card shows the typographic poster. */
internal fun art(id: String, url: String?): Art {
  val (start, end) = placeholderColors[Math.floorMod(id.hashCode(), placeholderColors.size)]
  return Art(url = url, startColor = start, endColor = end)
}

internal fun durationLabel(minutes: Int): String =
  listOfNotNull("${minutes / 60}h".takeIf { minutes >= 60 }, "${minutes % 60}m".takeIf { minutes % 60 > 0 })
    .joinToString(" ")

internal fun qualityLabel(value: String) = if (value == "2160p") "4K" else value

internal fun qualityValue(label: String) = if (label == "4K") "2160p" else label

internal fun seasonsLabel(count: Int) = "$count ${if (count == 1) "season" else "seasons"}"

internal fun episodeLabel(season: Int?, episode: Int?): String? =
  episode?.let { "S${season ?: 1} · E$it" }

internal fun ContinueWatching.resumeInfo(): ResumeInfo = ResumeInfo(
  versionId = fileUrl,
  progress = if (duration > 0) (seconds / duration).toFloat().coerceIn(0f, 1f) else 0f,
  remainingMinutes = if (duration > seconds) ceil((duration - seconds) / 60).toInt() else 0,
  episodeLabel = episodeLabel(season, episode),
)

/** The display form of [languages], or null when there is nothing to show. */
internal fun languageInfo(languages: AudioLanguages): LanguageInfo? {
  val badge = AudioLanguageParser.badge(languages, TitleFacetDerivation::languageLabel)
  if (badge == null && languages.audio.isEmpty() && languages.subtitles.isEmpty()) return null
  val plan = AudioLanguageParser.plays(languages)
  val plays = plan.audio?.let { audio ->
    val name = TitleFacetDerivation.languageLabel(audio)
    plan.subtitles?.let { "Plays in $name · ${TitleFacetDerivation.languageLabel(it)} subtitles" } ?: "Plays in $name"
  } ?: plan.subtitles?.let { "Plays with ${TitleFacetDerivation.languageLabel(it)} subtitles" }
  return LanguageInfo(
    badge = badge,
    audio = languages.audio.map(TitleFacetDerivation::languageLabel),
    subtitles = languages.subtitles.map(TitleFacetDerivation::languageLabel),
    plays = plays,
    tag = when {
      languages.audio.size >= 3 -> "Multi audio"
      languages.hasMultipleAudio -> "Dual audio"
      else -> null
    },
  )
}

internal fun card(summary: TitleSummary, record: TitleRecord?, marks: Marks, seasons: Int?): TitleCard {
  val series = summary.kind == Kind.SERIES
  val resume = marks.resume[summary.id]
  val length = if (series) seasons?.takeIf { it > 0 }?.let(::seasonsLabel)
  else (record?.runtimeMinutes ?: summary.runtimeMinutes)?.takeIf { it > 0 }?.let(::durationLabel)
  val language = summary.language.ifEmpty { record?.traits?.language.orEmpty() }
  // Without a backdrop the poster, blurred, is better than an empty gradient.
  val backdrop = art(summary.id, summary.backdropUrl ?: summary.posterUrl)
    .let { if (summary.backdropUrl == null && summary.posterUrl != null) it.copy(blurred = true) else it }
  return TitleCard(
    id = summary.id,
    kind = if (series) TitleKind.Series else TitleKind.Movie,
    title = summary.name,
    poster = art(summary.id, summary.posterUrl),
    backdrop = backdrop,
    // The record's year already skips a number that belongs to the title ("Blade Runner 2049").
    year = record?.year ?: TitleYears.valid(summary.year)?.toIntOrNull(),
    lengthLabel = resume?.episodeLabel ?: length,
    // The best release, which is also the one that plays.
    quality = record?.height?.takeIf { it > 0 }?.let { qualityLabel("${it}p") }
      ?: record?.traits?.qualities?.firstOrNull()?.let(::qualityLabel),
    synopsis = summary.overview,
    watchlisted = summary.id in marks.personal.watchlist,
    watched = summary.id in marks.personal.watched,
    resume = resume,
    language = language.takeIf { it.isNotEmpty() }?.let(TitleFacetDerivation::languageLabel),
    genre = summary.genres.firstOrNull() ?: record?.traits?.genres?.firstOrNull(),
    score = summary.rating?.takeIf { it > 0 }?.let { String.format(Locale.US, "%.1f", it) },
    // Folder art is the only picture of an unmatched title, so shelves use it too.
    tile = if (summary.backdropUrl == null) art(summary.id, summary.posterUrl) else backdrop,
    languages = record?.languages?.let(::languageInfo),
  )
}

internal fun sizeLabel(bytes: Long?): String? = bytes?.takeIf { it > 0 }?.let {
  val gigabytes = it / 1_000_000_000.0
  if (gigabytes >= 1) String.format(Locale.US, "%.1f GB", gigabytes)
  else "${(it / 1_000_000).coerceAtLeast(1)} MB"
}

internal fun Version.info(): VersionInfo {
  // A release that names two or more audio languages says so in the Versions list.
  val languages = AudioLanguageParser.forRelease(this, null).let { found ->
    AudioLanguageParser.badge(found, TitleFacetDerivation::languageLabel)
  }
  val tokens = Version.qualityTokens(media.entry.name).map(::qualityLabel).distinct()
  return VersionInfo(
    id = id,
    label = if (tokens.isEmpty()) media.entry.name else tokens.joinToString(" · "),
    detail = listOfNotNull(languages, sizeLabel(media.entry.size), media.sourceName.takeIf { it.isNotEmpty() }).joinToString(" · "),
  )
}

internal fun SeriesOutline.allSeasons(): List<SeriesOutline.Season> = seasons + listOfNotNull(specials)

internal fun SeriesOutline.Entry.item(fallbackStill: Art?, best: Version? = versions.firstOrNull()): EpisodeItem {
  val seconds = played?.duration?.takeIf { it > 0 }
  return EpisodeItem(
    id = id,
    season = season,
    number = number,
    title = name,
    runtimeMinutes = if (isMissing) null else info?.minutes ?: seconds?.let { ceil(it / 60).toInt() },
    still = info?.stillUrl?.let { art("$season|$number", it) } ?: fallbackStill?.takeIf { it.url != null },
    progress = progress?.toFloat() ?: 0f,
    watched = isFinished,
    missing = isMissing,
    versionId = best?.id,
  )
}

/** "Indexing 1,240 files" while any source is queued or scanning, else null. */
internal fun indexingLabel(progress: IndexProgress): String? {
  if (!progress.isRunning) return null
  val files = progress.sources.values
    .filter { it.state == ScanState.QUEUED || it.state == ScanState.SCANNING }
    .sumOf { it.files }
  return if (files == 0) "Indexing…" else "Indexing ${String.format(Locale.US, "%,d", files)} files"
}

/** Weekend days from `Calendar.WeekData`, whose days count from 1 (Sunday) to 7 (Saturday). */
internal fun weekendDays(onset: Int, cease: Int): Set<DayOfWeek> =
  generateSequence(onset) { if (it == cease) null else it % 7 + 1 }.take(7)
    .mapTo(LinkedHashSet()) { DayOfWeek.of((it + 5) % 7 + 1) }

internal fun deviceWeekend(): Set<DayOfWeek> =
  android.icu.util.Calendar.getInstance().weekData.let { weekendDays(it.weekendOnset, it.weekendCease) }
