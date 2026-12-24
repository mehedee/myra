package com.mehedee.myra.tv.playback

import com.mehedee.myra.tv.core.EntertainmentPersonalData
import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.core.SeriesOutline
import com.mehedee.myra.tv.core.MarkerKeys
import com.mehedee.myra.tv.core.SkipMarkers
import com.mehedee.myra.tv.core.Title
import com.mehedee.myra.tv.core.Version
import com.mehedee.myra.tv.library.sizeLabel
import com.mehedee.myra.tv.player.NextUp
import com.mehedee.myra.tv.player.PlaybackRequest
import com.mehedee.myra.tv.player.VersionOption

/** Turns a stored title into the player's request. Pure. */
internal class PlaybackPlanner(
  private val title: Title,
  private val personal: EntertainmentPersonalData,
  /** Intro and credits times, set here or on the Mac; [MarkerKeys] finds those of a file. */
  private val markers: Map<String, SkipMarkers> = emptyMap(),
  private val today: String,
  /** A resolution picked in the player, kept for the following episodes. */
  private val sessionQuality: String? = null,
  /** The language of the subtitles that VLC may be given, from the preferences. Null gives it none. */
  private val subtitleLanguage: String? = null,
) {
  private val outline = if (title.kind == Kind.SERIES) SeriesOutline(title, today) else null

  private fun chosen(versions: List<Version>): Version? = Releases.choose(
    versions, sessionQuality ?: personal.titleQualities?.get(title.id), personal.preferences.preferredQuality,
  )

  /** The release that was last used while part way through, else the preferred one. */
  private fun start(entry: SeriesOutline.Entry): Version? =
    entry.played?.takeIf(Releases::resumable) ?: chosen(entry.versions)

  /**
   * With [versionId] that file plays; without it, the film or the next unfinished episode. Null
   * when there is no such file. [positionMs] overrides the saved position.
   */
  fun plan(versionId: String? = null, positionMs: Long? = null): PlaybackRequest? {
    val file = versionId?.let { id -> title.versions.firstOrNull { it.id == id } ?: return null }
    if (outline == null) {
      val version = file ?: title.resumeVersion?.takeIf(Releases::resumable) ?: chosen(title.versions) ?: return null
      return request(version, null, title.versions, positionMs)
    }
    val entry = if (file != null) outline.entryContaining(file.id) else outline.continueWith()
    val version = file ?: entry?.let(::start) ?: title.resumeVersion ?: outline.otherFiles.firstOrNull() ?: return null
    if (entry == null) return request(version, null, listOf(version), positionMs)

    val following = ArrayList<SeriesOutline.Entry>()
    var last: SeriesOutline.Entry = entry
    while (following.size < CHAIN) {
      last = outline.nextInSeason(last) ?: break
      following.add(last)
    }
    var next: NextUp? = null
    for (episode in following.asReversed()) {
      val request = request(start(episode) ?: break, episode, episode.versions, null, next)
      next = NextUp(listOfNotNull(title.displayName, request.subtitle).joinToString(" · "), request)
    }
    return request(version, entry, entry.versions, positionMs, next)
  }

  private fun request(
    version: Version,
    entry: SeriesOutline.Entry?,
    releases: List<Version>,
    positionMs: Long?,
    next: NextUp? = null,
  ): PlaybackRequest {
    val marks = MarkerKeys.find(markers, version.media.entry.name, version.id)
    return PlaybackRequest(
      url = version.id,
      title = title.displayName,
      subtitle = entry?.let { episodeLine(it) } ?: title.year,
      startPositionMs = positionMs
        ?: if (Releases.resumable(version)) (version.progressSeconds * 1000).toLong() else 0,
      durationHintMs = version.duration.takeIf { it > 0 }?.let { (it * 1000).toLong() },
      introRange = marks?.intro?.let { (it.start * 1000).toLong()..(it.end * 1000).toLong() },
      creditsStartMs = marks?.outro?.let { (it.start * 1000).toLong() },
      chapterMarks = sceneMarks(marks, version),
      nextUp = next,
      originalLanguage = title.metadata?.language?.takeIf { it.isNotBlank() },
      preferredSubtitleLanguage = subtitleLanguage,
      versions = Releases.offered(releases, title.id, personal).map { VersionOption(it.id, label(it), it.id) },
    )
  }

  /**
   * Media3 1.5.1 reads no chapters from Matroska, so the stored outro is the only marker source: an
   * outro that ends before the film does says that a scene follows the credits, and that scene
   * starts where the outro ends. An outro that runs to the end marks no scene.
   */
  private fun sceneMarks(marks: SkipMarkers?, version: Version): List<Long> {
    val outro = marks?.outro ?: return emptyList()
    val sceneMs = (outro.end * 1000).toLong()
    val durationMs = version.duration.takeIf { it > 0 }?.let { (it * 1000).toLong() }
    if (outro.end <= outro.start || (durationMs != null && sceneMs >= durationMs)) return emptyList()
    return listOf(sceneMs)
  }

  private fun episodeLine(entry: SeriesOutline.Entry) =
    listOfNotNull("S${entry.season} · E${entry.number}", entry.name.takeIf { it != "Episode ${entry.number}" })
      .joinToString(" · ")

  companion object {
    /** Episodes that can play one after another without going back to the library. */
    const val CHAIN = 30

    /** "2160p · HDR · 14.2 GB", or the file name when it carries no tags. */
    fun label(version: Version): String {
      val tags = Version.qualityTokens(version.media.entry.name)
      return (tags.ifEmpty { listOf(version.media.entry.name) } + listOfNotNull(sizeLabel(version.media.entry.size)))
        .joinToString(" · ")
    }
  }
}
