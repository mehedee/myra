package com.mehedee.myra.tv.core.recommend

import com.mehedee.myra.tv.core.EntertainmentPersonalData
import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.core.home.TitleRecord
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.TextStyle
import java.util.Locale
import java.util.PriorityQueue

/** Mood presets. Each maps to deterministic genre and runtime rules. */
enum class MyraMood(
  val id: String,
  val title: String,
  val preferredGenres: Set<String>,
  val avoidedGenres: Set<String>,
  val keywords: List<String>,
  val maximumMinutes: Int? = null,
) {
  COSY("cosy", "Cosy", setOf("family", "animation", "romance", "comedy"), setOf("horror", "war", "thriller"),
    listOf("heartwarming", "gentle", "charming", "friendship", "holiday")),
  THRILLING("thrilling", "Thrilling", setOf("thriller", "action", "crime", "horror", "adventure"), emptySet(),
    listOf("chase", "heist", "survival", "suspense", "escape")),
  FUNNY("funny", "Funny", setOf("comedy", "animation"), setOf("horror", "war"),
    listOf("comedy", "hilarious", "satire", "quirky")),
  MIND_BENDING("mindBending", "Mind-bending", setOf("science fiction", "mystery", "thriller", "fantasy"), emptySet(),
    listOf("time", "reality", "memory", "twist", "dimension")),
  FEEL_GOOD("feelGood", "Feel-good", setOf("comedy", "family", "romance", "music", "adventure"),
    setOf("horror", "war", "thriller"), listOf("uplifting", "joy", "dream", "family", "friendship")),
  SHORT("short", "Something short", emptySet(), emptySet(), emptyList(), 95),
  BACKGROUND("background", "Background", setOf("comedy", "documentary", "reality", "animation"),
    setOf("mystery", "thriller"), emptyList()),
  LEARN("learn", "Learn something", setOf("documentary", "history"), emptySet(),
    listOf("true story", "history", "nature", "science", "biography"));

  companion object {
    private val vocabulary by lazy { entries.flatMap { it.keywords }.distinct() }
    private val masks by lazy {
      entries.associateWith { mood -> mood.keywords.fold(0) { mask, word -> mask or (1 shl vocabulary.indexOf(word)) } }
    }

    /** One bit per mood keyword found in an overview, so records need not keep the text. */
    fun keywordBits(overview: String): Int {
      if (overview.isEmpty()) return 0
      val text = overview.lowercase()
      var bits = 0
      vocabulary.forEachIndexed { index, word -> if (text.contains(word)) bits = bits or (1 shl index) }
      return bits
    }

    /** The bits of TMDB keyword names that equal a mood keyword. */
    fun nameBits(names: List<String>): Int {
      var bits = 0
      for (name in names) {
        val index = vocabulary.indexOf(name.lowercase())
        if (index >= 0) bits = bits or (1 shl index)
      }
      return bits
    }

    fun matchesKeywords(mood: MyraMood, bits: Int): Boolean = masks.getValue(mood) and bits != 0

    fun fromId(id: String): MyraMood? = entries.firstOrNull { it.id == id }
  }
}

enum class MyraDayPart(val title: String) {
  MORNING("morning"), AFTERNOON("afternoon"), EVENING("evening"), LATE_NIGHT("late night");

  companion object {
    fun ofHour(hour: Int): MyraDayPart =
      when (hour) {
        in 5..11 -> MORNING
        in 12..16 -> AFTERNOON
        in 17..21 -> EVENING
        else -> LATE_NIGHT
      }
  }
}

data class TimeBudget(val minutes: Int, val explicit: Boolean)

/** Everything the recommender knows about the moment. All values are local. */
data class MyraViewingContext(
  /** Epoch milliseconds. */
  val now: Long,
  val zone: ZoneId = ZoneId.systemDefault(),
  /** Pass the device locale's weekend where it differs. */
  val weekend: Set<DayOfWeek> = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY),
  val mood: MyraMood? = null,
  /** Explicit minutes the viewer has. When null, a budget is inferred from the time of day. */
  val availableMinutes: Int? = null,
  val avoidGenres: Set<String> = emptySet(),
  val languages: Set<String> = emptySet(),
  val kind: Kind? = null,
  val disliked: Set<String> = emptySet(),
  /** "Not tonight" titles that have not expired. */
  val dismissed: Set<String> = emptySet(),
  /** Interpretive mood tags per title id, lowercased. */
  val moodTags: Map<String, List<String>> = emptyMap(),
  /** Varies the novelty jitter, so results can rotate deterministically. */
  val seed: Long = 0,
  /** Off leaves the novelty term at zero. */
  val jitter: Boolean = true,
  /** Genres that come first while no mood is chosen. */
  val favourites: Set<String> = emptySet(),
) {
  val local: ZonedDateTime get() = Instant.ofEpochMilli(now).atZone(zone)
  val dayPart: MyraDayPart get() = MyraDayPart.ofHour(local.hour)
  val isWeekend: Boolean get() = local.dayOfWeek in weekend

  /** The explicit budget, else a conservative guess: weeknight late nights are short. */
  val effectiveMinutes: TimeBudget?
    get() {
      if (availableMinutes != null && availableMinutes > 0) return TimeBudget(availableMinutes, true)
      mood?.maximumMinutes?.let { return TimeBudget(it, true) }
      val part = dayPart
      return when {
        part == MyraDayPart.LATE_NIGHT && !isWeekend -> TimeBudget(110, false)
        part == MyraDayPart.LATE_NIGHT || (part == MyraDayPart.EVENING && !isWeekend) -> TimeBudget(160, false)
        else -> null
      }
    }

  companion object {
    /** A context carrying the viewer's feedback as it stands at [now]. */
    fun of(
      personal: EntertainmentPersonalData,
      now: Long,
      zone: ZoneId = ZoneId.systemDefault(),
      mood: MyraMood? = null,
      seed: Long = 0,
      weekend: Set<DayOfWeek> = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY),
    ): MyraViewingContext {
      val feedback = personal.recommendationFeedback
      return MyraViewingContext(
        now = now,
        zone = zone,
        weekend = weekend,
        mood = mood,
        disliked = personal.effectiveThumbs().filterValues { it == Thumb.DOWN }.keys,
        dismissed = feedback?.activeDismissals(now, zone).orEmpty(),
        seed = seed,
      )
    }
  }
}

data class MyraRecommendation(val record: TitleRecord, val score: Double, val reasons: List<String>) {
  val id: String get() = record.id
}

object MyraRecommender {
  private val heavy = listOf("horror", "war", "drama", "thriller")
  private val light = listOf("comedy", "animation", "family", "documentary")
  private const val DAY = 86_400_000L

  private class Scored(val record: TitleRecord, val score: Double, val favourite: Boolean)

  /**
   * The best [limit] unwatched titles for the moment, by the six-term mood score. Watched, completed,
   * thumbed down and dismissed titles are never returned, and a time budget is never exceeded; an
   * unknown runtime counts as its estimate. [records] also teaches the taste profile.
   */
  fun recommend(
    records: Iterable<TitleRecord>,
    personal: EntertainmentPersonalData,
    context: MyraViewingContext,
    limit: Int = 8,
    /** Called inside the long loops; throws to give up, as `Job.ensureActive` does. */
    checkCancelled: () -> Unit = {},
    /** Narrows what may be suggested; taste still comes from all [records]. */
    eligible: (TitleRecord) -> Boolean = { true },
  ): List<MyraRecommendation> {
    if (limit <= 0) return emptyList()
    val discovery = Discovery(
      records, personal, context.now, zone = context.zone, favourites = context.favourites, checkCancelled = checkCancelled,
    )
    val budget = context.effectiveMinutes
    val part = context.dayPart
    val avoided = (context.avoidGenres + context.mood?.avoidedGenres.orEmpty()).map { it.lowercase() }.toSet()
    val excluded = context.avoidGenres.map { it.lowercase() }.toSet()
    val recentCutoff = context.now - 3 * DAY
    // Worst first: a favourite genre is best, then the score, then the standard tie-break, all reversed.
    val worstFirst = Comparator<Scored> { a, b ->
      if (a.favourite != b.favourite) a.favourite.compareTo(b.favourite) else if (a.score != b.score) a.score.compareTo(b.score) else discovery.standardOrder.compare(b.record, a.record)
    }
    val best = PriorityQueue(worstFirst)
    for (record in discovery.records) {
      checkCancelled()
      // Hard constraints are never traded for score.
      if (discovery.isExcluded(record) || record.id in context.disliked || record.id in context.dismissed) continue
      if (context.kind != null && record.kind != context.kind) continue
      if (!eligible(record)) continue
      if (context.languages.isNotEmpty() && record.metadataLanguage.orEmpty() !in context.languages) continue
      val genres = record.genres
      if (excluded.isNotEmpty() && genres.any { it in excluded }) continue
      val runtime = discovery.effectiveRuntime(record)
      if (budget != null && runtime > budget.minutes) continue
      val tasteScore = discovery.taste(record).coerceIn(0.0, 1.0)
      val timeFit =
        if (budget == null) 0.7
        else 1 - (budget.minutes - runtime).toDouble() / maxOf(budget.minutes, 1) * 0.6
      val novelty = if (context.jitter) Discovery.jitter(record.id, context.seed) / 1000.0 else 0.0
      var score =
        0.35 * moodScore(record, context) + 0.2 * tasteScore + 0.15 * timeFit +
          0.1 * dayPartScore(genres, runtime, part) + 0.1 * rating(record) + 0.1 * novelty
      if (genres.any { it in avoided }) score -= 0.5
      val played = record.playedAt
      if (played != null && played > recentCutoff && record.completed) score -= 0.2
      val candidate = Scored(record, score, context.mood == null && discovery.favouriteOf(record) != null)
      if (best.size < limit) {
        best.add(candidate)
      } else if (worstFirst.compare(candidate, best.peek()) > 0) {
        best.poll()
        best.add(candidate)
      }
    }
    return best.sortedWith(worstFirst.reversed())
      .map { MyraRecommendation(it.record, it.score, reasons(it.record, discovery, budget, context)) }
  }

  private fun rating(record: TitleRecord) = ((record.metadataRating ?: 5.0) / 10).coerceIn(0.0, 1.0)

  private fun reasons(
    record: TitleRecord,
    discovery: Discovery,
    budget: TimeBudget?,
    context: MyraViewingContext,
  ): List<String> {
    val reasons = ArrayList<String>()
    val name = context.mood?.title
    if (name != null && moodScore(record, context) >= 0.3) reasons.add("Fits ${name.lowercase()}")
    val favourite = discovery.favouriteOf(record)
    val often = record.genres.filter(discovery::isOftenWatched).maxByOrNull(discovery::genreAffinity)
    if (favourite != null) reasons.add(Discovery.favouriteReason(favourite))
    else if (often != null) reasons.add("You often watch $often")
    // Only a real runtime is named, never the estimate.
    val runtime = record.metadataRuntime ?: record.runtimeMinutes
    if (runtime != null && budget != null) reasons.add("${duration(runtime)} · fits your time")
    val rating = rating(record)
    fun rated() = "Rated " + String.format(Locale.US, "%.1f", rating * 10)
    if (rating >= 0.8) reasons.add(rated())
    if (record.isResumable) reasons.add(0, "Continue where you left off")
    if (reasons.isEmpty()) {
      reasons.add(
        if (record.latestDiscovered > context.now - 14 * DAY) "New in your library" else "Unwatched in your library"
      )
      if (rating > 0.6) reasons.add(rated())
    }
    return reasons.take(3)
  }

  /** A short line for Home, such as "Friday evening · about 2h 40m free". */
  fun headline(context: MyraViewingContext, locale: Locale = Locale.getDefault()): String {
    val day = context.local.dayOfWeek.getDisplayName(TextStyle.FULL, locale)
    val start = "$day ${context.dayPart.title}"
    val budget = context.effectiveMinutes ?: return start
    return "$start · about ${duration(budget.minutes)} free"
  }

  fun duration(minutes: Int): String = if (minutes >= 60) "${minutes / 60}h ${minutes % 60}m" else "${minutes}m"

  private fun moodScore(record: TitleRecord, context: MyraViewingContext): Double {
    val mood = context.mood ?: return 0.5
    if (mood == MyraMood.SHORT) return 0.7
    val genreMatch = minOf(record.genres.count { it in mood.preferredGenres }, 2) / 2.0
    val tags = context.moodTags[record.id]
    val tagMatch = tags != null && tags.any { it == mood.id.lowercase() || it == mood.title.lowercase() }
    val keywordMatch = MyraMood.matchesKeywords(mood, record.moodKeywords)
    return minOf(0.6 * genreMatch + (if (tagMatch) 0.3 else 0.0) + (if (keywordMatch) 0.2 else 0.0), 1.0)
  }

  private fun dayPartScore(genres: List<String>, runtime: Int, part: MyraDayPart): Double =
    when (part) {
      MyraDayPart.MORNING, MyraDayPart.AFTERNOON ->
        if (genres.any { it in light }) 0.9 else if (genres.any { it in heavy }) 0.3 else 0.5
      MyraDayPart.EVENING -> 0.7
      MyraDayPart.LATE_NIGHT -> {
        val score = if (genres.any { it in heavy }) 0.8 else 0.6
        if (runtime > 130) score - 0.3 else score
      }
    }
}
