package com.mehedee.myra.tv.core.home

import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.core.MediaFile
import com.mehedee.myra.tv.core.Title
import com.mehedee.myra.tv.core.Version
import com.mehedee.myra.tv.core.recommend.MyraMood
import com.mehedee.myra.tv.core.swiftCompare
import kotlin.math.ceil

/**
 * Everything Home, the filters and the recommender need from one title, without its files. The
 * data layer can page titles from the database, turn each into a record and drop the title.
 * A record holds playback state as it was when built: rebuild it when the title's history changes.
 */
data class TitleRecord(
  val id: String,
  val kind: Kind,
  val displayName: String,
  val traits: TitleTraits,
  val categories: HomeCategoryAssignment,
  /** TMDB genres only, lowercased. */
  val genres: List<String>,
  /** TMDB language as stored. */
  val metadataLanguage: String?,
  /** Null without metadata. */
  val metadataRating: Double?,
  val voteCount: Int,
  /** Which mood keywords the overview contains; see [MyraMood.keywordBits]. */
  val moodKeywords: Int,
  val hasPoster: Boolean,
  val latestReleaseDate: String?,
  val latestDiscovered: Long,
  /** Minutes of the file that would play, else the TMDB runtime. Used by the recommender. */
  val runtimeMinutes: Int?,
  /** Minutes left of an unfinished file, else the TMDB runtime. Used by the Tonight line. */
  val minutesNeeded: Int?,
  /** The last time any file of the title was played. */
  val lastPlayed: Long?,
  /** When the resumable file was played; null when there is nothing to resume. */
  val resumePlayed: Long?,
  /** The library rows of its sources. */
  val libraries: List<String> = emptyList(),
  /** Height of the best release; 0 when unknown. */
  val height: Int = 0,
  val hasBackdrop: Boolean = false,
  /** When the first file of the title was found. */
  val firstDiscovered: Long = latestDiscovered,
  /** The TMDB id; 0 without a match. */
  val providerId: Int = 0,
  /** Every release is 3D, by its name or its library. */
  val isOnly3D: Boolean = false,
  /** Audio and subtitle languages of the release that plays, the original language first. */
  val languages: AudioLanguages = AudioLanguages.NONE,
) {
  /** The release year. */
  val year: Int? get() = traits.years.firstOrNull()?.toIntOrNull()
  val isResumable: Boolean get() = resumePlayed != null
  /**
   * Bits of [WorldLanguage]; 0 when Home may show the title. Cheap, so callers keep the result. It
   * uses the resolved [TitleTraits.language], the one that the Language filter shows: TMDB first,
   * else the corrected folder or file name. A World library still makes the title World.
   */
  val worldMask: Int get() = WorldLanguage.maskOf(libraries, traits.language)
  /** Hindi, South Indian, Bangla or Korean, by library or resolved language. Kept off Home. */
  val isWorld: Boolean get() = worldMask != 0
  /** TMDB rating only when TMDB knows the title, else 0, as shelves sort it. */
  val shelfRating: Double get() = metadataRating ?: 0.0

  companion object {
    /** Longer running times are corrupt. This still exceeds every time budget. */
    const val MAXIMUM_MINUTES = 100_000
  }
}

/** Whole minutes, rounded up and kept within 1 to [TitleRecord.MAXIMUM_MINUTES]. */
private fun minutes(seconds: Double): Int = ceil(seconds / 60).toInt().coerceIn(1, TitleRecord.MAXIMUM_MINUTES)

/** Builds records and shares equal lists and folder facts between them. Not thread-safe. */
class TitleRecordFactory(private val libraryOf: (MediaFile) -> String = SourceLibraries::of) {
  /** The real tracks of a release once it has played, from part 2; null falls back to its names. */
  var tracksOf: (Version) -> ReleaseTracks? = { null }

  private val folders = HashMap<String, FolderFacts>()
  private val shared = HashMap<Any, Any>()
  private val folderKeys = HashMap<String, List<String>>()

  @Suppress("UNCHECKED_CAST")
  private fun <T : Any> share(value: T): T = shared.getOrPut(value) { value } as T

  fun record(title: Title, movie: OmdbEvidence? = null): TitleRecord {
    val metadata = title.metadata
    val traits = TitleFacetDerivation.traits(title, folders)
    val categories = HomeCategoryClassifier.classify(title, movie, traits.folder, folderKeys)
    val resume = title.resumeVersion
    val planned =
      resume ?: title.versions.minWithOrNull { a, b ->
        var result = (a.season ?: 0).compareTo(b.season ?: 0)
        if (result == 0) result = (a.episode ?: 0).compareTo(b.episode ?: 0)
        if (result == 0) result = swiftCompare(a.id, b.id)
        result
      }
    val known = metadata?.runtimeMinutes?.takeIf { it > 0 }?.coerceAtMost(TitleRecord.MAXIMUM_MINUTES)
    val runtime = planned?.duration?.takeIf { it > 0 }?.let(::minutes) ?: known
    val needed =
      if (resume != null && resume.duration > 0) {
        minutes(resume.duration - resume.progressSeconds)
      } else {
        known
      }
    return TitleRecord(
      id = title.id,
      kind = title.kind,
      displayName = title.displayName,
      traits = traits.copy(
        genres = share(traits.genres),
        years = share(traits.years),
        qualities = share(traits.qualities),
        sources = share(traits.sources),
        folder = share(traits.folder),
      ),
      categories = share(categories),
      genres = share(metadata?.genres.orEmpty().map { it.lowercase() }.distinct()),
      metadataLanguage = metadata?.language?.let { share(it) },
      metadataRating = metadata?.rating,
      voteCount = metadata?.voteCount ?: 0,
      moodKeywords = MyraMood.keywordBits(metadata?.overview.orEmpty()),
      hasPoster = title.posterUrl != null,
      latestReleaseDate = title.latestReleaseDate,
      latestDiscovered = title.latestDiscovered,
      runtimeMinutes = runtime,
      minutesNeeded = needed,
      lastPlayed = title.versions.mapNotNull { it.lastPlayed }.maxOrNull(),
      resumePlayed = resume?.lastPlayed,
      libraries = share(title.versions.map { libraryOf(it.media) }.distinct()),
      height = ReleaseFacts.bestHeight(title.versions),
      hasBackdrop = metadata?.backdropUrl != null,
      firstDiscovered = title.firstDiscovered,
      providerId = metadata?.providerId ?: 0,
      isOnly3D = title.versions.isNotEmpty() &&
        title.versions.all { ReleaseFacts.is3D(it) || libraryOf(it.media) == SourceLibraries.THREE_D },
      languages = share(AudioLanguageParser.forTitle(title, traits.language, tracksOf)),
    )
  }
}
