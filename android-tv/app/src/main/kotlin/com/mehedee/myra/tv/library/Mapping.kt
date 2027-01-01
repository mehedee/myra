package com.mehedee.myra.tv.library

import com.mehedee.myra.tv.core.BestVersionPicker
import com.mehedee.myra.tv.core.EntertainmentPersonalData
import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.core.SeriesOutline
import com.mehedee.myra.tv.core.Version
import com.mehedee.myra.tv.core.home.TitleYears
import com.mehedee.myra.tv.data.ContinueWatching
import com.mehedee.myra.tv.data.TitleSummary
import com.mehedee.myra.tv.player.tracks.Languages
import com.mehedee.myra.tv.ui.model.Art
import com.mehedee.myra.tv.ui.model.EpisodeItem
import com.mehedee.myra.tv.ui.model.ResumeInfo
import com.mehedee.myra.tv.ui.model.TitleCard
import com.mehedee.myra.tv.ui.model.TitleKind
import com.mehedee.myra.tv.ui.model.VersionInfo
import com.mehedee.myra.tv.ui.model.artOf
import java.util.Locale
import kotlin.math.ceil

internal fun durationLabel(minutes: Int): String =
  listOfNotNull("${minutes / 60}h".takeIf { minutes >= 60 }, "${minutes % 60}m".takeIf { minutes % 60 > 0 })
    .joinToString(" ")

internal fun qualityLabel(value: String) = if (value == "2160p") "4K" else value

internal fun episodeLabel(season: Int?, episode: Int?): String? =
  episode?.let { "S${season ?: 1} · E$it" }

private fun resume(url: String, seconds: Double, duration: Double, season: Int?, episode: Int?) = ResumeInfo(
  versionId = url,
  progress = if (duration > 0) (seconds / duration).toFloat().coerceIn(0f, 1f) else 0f,
  remainingMinutes = if (duration > seconds) ceil((duration - seconds) / 60).toInt() else 0,
  episodeLabel = episodeLabel(season, episode),
)

internal fun ContinueWatching.resumeInfo() = resume(fileUrl, seconds, duration, season, episode)

internal fun Version.resumeInfo(entry: SeriesOutline.Entry?) =
  resume(id, progressSeconds, duration, entry?.season, entry?.number).copy(episodeTitle = entry?.name)

internal fun card(
  summary: TitleSummary, personal: EntertainmentPersonalData, resume: ResumeInfo? = null, versions: List<Version> = emptyList(), seasons: Int? = null,
): TitleCard {
  val minutes = summary.runtimeMinutes?.takeIf { it > 0 }
  // Without a backdrop the poster stands in, cropped to the picture's place.
  val poster = artOf(summary.name, summary.posterUrl)
  return TitleCard(
    id = summary.id,
    kind = if (summary.kind == Kind.SERIES) TitleKind.Series else TitleKind.Movie,
    title = summary.name,
    poster = poster,
    backdrop = summary.backdropUrl?.let { poster.copy(url = it) } ?: poster,
    year = TitleYears.valid(summary.year)?.toIntOrNull(),
    lengthLabel = seasons?.takeIf { it > 0 }?.let { "$it ${if (it == 1) "season" else "seasons"}" }
      ?: minutes?.takeIf { summary.kind == Kind.MOVIE }?.let(::durationLabel),
    minutes = minutes,
    quality = versions.maxOfOrNull(BestVersionPicker::height)?.takeIf { it > 0 }?.let { qualityLabel("${it}p") },
    watchlisted = summary.id in personal.watchlist,
    watched = summary.id in personal.watched,
    resume = resume,
    language = summary.language.takeIf { it.isNotEmpty() }?.let { Languages.displayName(it, Locale.ENGLISH) },
    genre = summary.genres.firstOrNull(),
    score = summary.rating?.takeIf { it > 0 }?.let { String.format(Locale.US, "%.1f", it) },
  )
}

internal fun sizeLabel(bytes: Long?): String? = bytes?.takeIf { it > 0 }?.let {
  val gigabytes = it / 1_000_000_000.0
  if (gigabytes >= 1) String.format(Locale.US, "%.1f GB", gigabytes)
  else "${(it / 1_000_000).coerceAtLeast(1)} MB"
}

internal fun Version.info(): VersionInfo {
  val tokens = Version.qualityTokens(media.entry.name).map(::qualityLabel).distinct()
  return VersionInfo(
    id = id,
    label = if (tokens.isEmpty()) media.entry.name else tokens.joinToString(" · "),
    detail = listOfNotNull(sizeLabel(media.entry.size), media.sourceName.takeIf { it.isNotEmpty() }).joinToString(" · "),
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
    still = info?.stillUrl?.let { artOf(name, it) } ?: fallbackStill?.takeIf { it.url != null },
    progress = progress?.toFloat() ?: 0f,
    watched = isFinished,
    missing = isMissing,
    versionId = best?.id,
  )
}
