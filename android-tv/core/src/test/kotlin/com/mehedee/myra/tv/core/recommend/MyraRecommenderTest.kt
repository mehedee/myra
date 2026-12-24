package com.mehedee.myra.tv.core.recommend

import com.mehedee.myra.tv.core.AppleDate
import com.mehedee.myra.tv.core.EntertainmentPersonalData
import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.core.RecommendationFeedback
import com.mehedee.myra.tv.core.home.TitleRecord
import com.mehedee.myra.tv.core.home.TitleRecordFactory
import com.mehedee.myra.tv.core.home.metadata
import com.mehedee.myra.tv.core.home.title
import com.mehedee.myra.tv.core.home.version
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlin.random.Random

private val utc = ZoneOffset.UTC

/** Wednesday 2026-10-21 at the given UTC hour. */
private fun date(hour: Int, minute: Int = 0, day: Int = 21) =
  ZonedDateTime.of(2026, 10, day, hour, minute, 0, 0, utc).toInstant().toEpochMilli()

private fun context(hour: Int) = MyraViewingContext(now = date(hour), zone = utc)

private val factory = TitleRecordFactory()

private fun record(
  id: String,
  genres: List<String>,
  runtime: Int?,
  rating: Double = 7.0,
  language: String = "en",
  overview: String = "",
  progress: Double = 0.0,
  duration: Double = 0.0,
  played: Long? = null,
): TitleRecord = factory.record(
  title(
    id, id = id, year = "2020",
    versions = listOf(version("$id.mkv", discovered = Long.MIN_VALUE, progress = progress, duration = duration, played = played)),
    metadata = metadata(id, language, genres, rating, runtime = runtime, overview = overview),
  )
)

private val library = listOf(
  record("paddington", listOf("Family", "Comedy"), 95, overview = "A heartwarming bear"),
  record("hereditary", listOf("Horror", "Drama"), 127, 7.3),
  record("arrival", listOf("Science Fiction", "Drama"), 116, 8.2),
  record("oppenheimer", listOf("Drama", "History"), 180, 8.4),
  record("unknown", listOf("Comedy"), null),
  record("amelie", listOf("Comedy", "Romance"), 122, language = "fr"),
)

private fun recommend(context: MyraViewingContext, personal: EntertainmentPersonalData = EntertainmentPersonalData(), limit: Int = 20) =
  MyraRecommender.recommend(library, personal, context, limit)

class MyraRecommenderTest {
  @Test fun fridayNightFollowsTheDevicesWeekend() {
    val friday = date(23, day = 23)
    val bangladesh = setOf(DayOfWeek.FRIDAY, DayOfWeek.SATURDAY)
    val personal = EntertainmentPersonalData()
    assertEquals(TimeBudget(110, false), MyraViewingContext.of(personal, friday, utc).effectiveMinutes)
    assertEquals(TimeBudget(160, false), MyraViewingContext.of(personal, friday, utc, weekend = bangladesh).effectiveMinutes)
    // "hereditary" runs 127 minutes: too long for a weeknight, fine on a weekend.
    fun picks(weekend: Set<DayOfWeek>) =
      PickSession.begin(library, personal, "x", friday, utc, random = Random(1), weekend = weekend).picks.map { it.id }
    assertFalse("hereditary" in picks(setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)))
    assertTrue("hereditary" in picks(bangladesh))
    assertFalse("hereditary" in TonightPlanner.rank(library, personal, friday, utc).recommended.map { it.id })
    assertTrue("hereditary" in TonightPlanner.rank(library, personal, friday, utc, weekend = bangladesh).recommended.map { it.id })
  }

  @Test fun corruptDurationsNeverFitTheBudget() {
    val huge = record("huge", listOf("Drama"), null, duration = 1e300, progress = 30.0, played = date(12))
    val endless = record("endless", listOf("Drama"), Int.MAX_VALUE)
    assertEquals(TitleRecord.MAXIMUM_MINUTES, huge.runtimeMinutes)
    assertEquals(TitleRecord.MAXIMUM_MINUTES, huge.minutesNeeded)
    assertEquals(TitleRecord.MAXIMUM_MINUTES, endless.minutesNeeded)
    // A record built elsewhere can still hold any Int.
    val corrupt = endless.copy(id = "corrupt", minutesNeeded = Int.MAX_VALUE)
    val short = record("short", listOf("Drama"), 30)
    val now = date(20)
    val ranked = listOf(short, corrupt, huge, endless).map { MyraRecommendation(it, 1.0, emptyList()) }
    val plan = TonightPlanner.plan(null, ranked, now, null)
    assertEquals(listOf("short"), plan.blocks.map { it.titleId })
    assertEquals(30, plan.endMinute)
  }

  @Test fun excludesWatchedDislikedAndDismissed() {
    val results = recommend(
      context(15).copy(disliked = setOf("hereditary"), dismissed = setOf("amelie")),
      EntertainmentPersonalData(watched = setOf("arrival")),
    )
    assertEquals(setOf("paddington", "oppenheimer", "unknown"), results.map { it.id }.toSet())
  }

  @Test fun explicitBudgetIsNeverExceededAndUnknownRuntimesCountAsTheirEstimate() {
    val results = recommend(context(15).copy(availableMinutes = 120))
    assertFalse(results.isEmpty())
    for (result in results) assertTrue(Discovery.effectiveRuntime(result.record) <= 120)
    assertTrue("unknown" in results.map { it.id })
    // A film of unknown runtime counts as 110 minutes.
    assertFalse("unknown" in recommend(context(15).copy(availableMinutes = 100)).map { it.id })
  }

  @Test fun weeknightLateNightInfersShortBudget() {
    val late = context(23)
    assertEquals(MyraDayPart.LATE_NIGHT, late.dayPart)
    assertEquals(TimeBudget(110, false), late.effectiveMinutes)
    val ids = recommend(late).map { it.id }
    assertFalse("oppenheimer" in ids)
    assertTrue("Inferred budgets keep titles with unknown runtime", "unknown" in ids)
    assertEquals(TimeBudget(160, false), context(19).effectiveMinutes)
    assertNull(context(15).effectiveMinutes)
    assertEquals(TimeBudget(160, false), late.copy(weekend = setOf(DayOfWeek.WEDNESDAY)).effectiveMinutes)
  }

  @Test fun cosyMoodRanksFamilyComedyAboveHorror() {
    val results = recommend(context(19).copy(mood = MyraMood.COSY))
    assertEquals("paddington", results.first().id)
    assertEquals("Fits cosy", results.first().reasons.first())
  }

  @Test fun avoidedGenresAndLanguageAreHardConstraints() {
    for (result in recommend(context(19).copy(avoidGenres = setOf("Drama"), languages = setOf("en")))) {
      assertFalse("drama" in result.record.genres)
      assertEquals("en", result.record.metadataLanguage)
    }
  }

  @Test fun seedIsDeterministic() {
    val context = context(19).copy(seed = 42)
    assertEquals(recommend(context).map { it.id }, recommend(context).map { it.id })
  }

  @Test fun limitKeepsTheBestOfTheFullRanking() {
    val context = context(19).copy(seed = 3)
    assertEquals(recommend(context).take(3).map { it.id }, recommend(context, limit = 3).map { it.id })
  }

  @Test fun tasteAndReasons() {
    val personal = EntertainmentPersonalData(watched = setOf("arrival", "oppenheimer"))
    assertEquals(1.0, Discovery(library, personal, context(15).now).genreAffinity("drama"), 0.0)
    val hereditary = recommend(context(15), personal).first { it.id == "hereditary" }
    // Two dramas are not "often".
    assertEquals(listOf("Unwatched in your library", "Rated 7.3"), hereditary.reasons)
    assertEquals("Wednesday evening · about 2h 40m free", MyraRecommender.headline(context(19), java.util.Locale.US))
    assertEquals("45m", MyraRecommender.duration(45))
  }

  @Test fun largeLibraryRanks() {
    val records = (0 until 100_000).map {
      record("t$it", listOf(listOf("Comedy", "Drama", "Horror")[it % 3]), 80 + it % 90)
    }
    val start = System.nanoTime()
    val results = MyraRecommender.recommend(records, EntertainmentPersonalData(), context(19).copy(mood = MyraMood.FUNNY))
    println("Recommend 100k: ${(System.nanoTime() - start) / 1_000_000} ms")
    assertEquals(8, results.size)
  }

  @Test fun dismissalsExpireAfterOneEvening() {
    val now = date(21)
    val feedback = RecommendationFeedback(
      dismissed = mapOf("recent" to AppleDate.ofEpochMillis(now - 3_600_000), "old" to AppleDate.ofEpochMillis(now - 86_400_000))
    )
    assertEquals(setOf("recent"), feedback.activeDismissals(now))
  }

  @Test fun reactionsToggle() {
    val now = date(21)
    var personal = EntertainmentPersonalData()
      .reacting(RecommendationReaction.LIKE, "a", now)
      .reacting(RecommendationReaction.DISLIKE, "a", now)
      .reacting(RecommendationReaction.LIKE, "b", now)
      .reacting(RecommendationReaction.NOT_TONIGHT, "c", now)
    val feedback = personal.recommendationFeedback!!
    assertEquals(setOf("b"), feedback.liked)
    assertEquals("Like and dislike are mutually exclusive", setOf("a"), feedback.disliked)
    assertEquals(now, feedback.dismissed["c"]!!.epochMillis)
    personal = personal.reacting(RecommendationReaction.LIKE, "b", now)
    assertTrue(personal.recommendationFeedback!!.liked.isEmpty())
    assertTrue(personal.clearingNotTonight().recommendationFeedback!!.dismissed.isEmpty())
  }
}

class TonightAndPickTest {
  private fun timed(name: String, minutes: Int?, resume: Pair<Double, Double>? = null) = record(
    name, emptyList(), minutes,
    progress = resume?.first ?: 0.0, duration = resume?.second ?: 0.0, played = resume?.let { date(12) },
  )
  private fun ranked(records: List<TitleRecord>) = records.map { MyraRecommendation(it, 1.0, emptyList()) }

  @Test fun resumeComesFirstAndUsesOnlyWhatIsLeft() {
    val now = date(20)
    val resume = timed("Resume", 120, 3600.0 to 7200.0)
    val plan = TonightPlanner.plan(resume, ranked(listOf(resume, timed("A", 90), timed("B", 100))), now, null)
    assertEquals(listOf("Resume", "A"), plan.blocks.map { it.titleId })
    assertEquals(listOf(60, 90), plan.blocks.map { it.minutes })
    assertEquals(now + 150 * 60_000L, plan.ends)
  }

  @Test fun finishTimeIsNeverExceededAndUnknownRuntimesAreCounted() {
    val now = date(20)
    val plan = TonightPlanner.plan(null, ranked(listOf(timed("Long", 130), timed("?", null), timed("Short", 45))), now, now + 3_600_000)
    assertEquals(listOf("Short"), plan.blocks.map { it.titleId })
    assertEquals(1, plan.unknownRuntime)
  }

  @Test fun nothingFitsNamesTheShortestTitle() {
    val now = date(20)
    val plan = TonightPlanner.plan(null, ranked(listOf(timed("Long", 130), timed("Less", 80))), now, now + 1_800_000)
    assertTrue(plan.blocks.isEmpty())
    assertEquals("Less", plan.blocked?.titleId)
  }

  @Test fun rankFallsBackToTheWholeLineAndKeepsGeneralPicks() {
    val now = date(20)
    val ranking = TonightPlanner.rank(library, EntertainmentPersonalData(), now, utc, finishBy = now + 60_000)
    assertFalse(ranking.tonight.isEmpty())
    assertEquals(1, ranking.unknownRuntime)
    assertFalse(ranking.recommended.isEmpty())
  }

  @Test fun theLineHoldsFourTitlesAndFourHours() {
    val now = date(20)
    fun lengths(vararg minutes: Int) =
      TonightPlanner.plan(null, ranked(minutes.mapIndexed { i, it -> timed("T$i", it) }), now, null).blocks.map { it.minutes }
    assertEquals(listOf(20, 30, 40, 50), lengths(20, 30, 40, 50, 60))
    assertEquals(listOf(130, 110), lengths(130, 120, 110, 20))
    assertEquals(listOf(240), lengths(240, 1))
  }

  @Test fun fittingKeepsToWhatIsEligible() {
    val now = date(20)
    fun names(finishBy: Long?) =
      TonightPlanner.fitting(library, EntertainmentPersonalData(), context(20), finishBy) { it.minutesNeeded != null && it.id != "arrival" }
        .map { it.id }.toSet()
    assertEquals(setOf("paddington", "hereditary", "oppenheimer", "amelie"), names(null))
    assertEquals(setOf("paddington"), names(now + 100 * 60_000))
    // Nothing is that short: the whole line is ranked, so that it can say what would fit.
    assertEquals(4, names(now + 30 * 60_000).size)
  }

  @Test fun clockRounding() {
    assertEquals(date(23, 15), TonightPlanner.quarter(date(23, 9), utc))
    assertEquals(date(23, 30), TonightPlanner.halfHour(date(23, 9), utc))
    val times = TonightPlanner.finishTimes(date(20, 9), utc)
    assertEquals(date(20, 45), times.first())
    assertTrue(times.all { it - date(20, 9) <= 240 * 60_000L })
  }

  @Test fun suggestAnotherShowsEveryMatchBeforeRepeating() {
    var session = PickSession("your library", ranked((1..5).map { timed("$it", 90) }))
    val seen = mutableListOf(session.current!!.id)
    repeat(4) {
      session = session.suggestAnother()
      seen.add(session.current!!.id)
    }
    assertEquals(5, seen.toSet().size)
    assertFalse(session.hasWrapped)
    session = session.suggestAnother()
    assertTrue(session.hasWrapped)
    assertEquals(seen[0], session.current?.id)
  }

  @Test fun notTonightRemovesTheCurrentPick() {
    var session = PickSession("x", ranked(listOf(timed("A", 1), timed("B", 1))))
    session = session.dismissCurrent()
    assertEquals("B", session.current?.id)
    session = session.dismissCurrent()
    assertNull(session.current)
    assertFalse(session.canSuggestAnother)
  }

  @Test fun beginIsDeterministicForASeededRandom() {
    fun begin() = PickSession.begin(library, EntertainmentPersonalData(), "your library", date(15), utc, random = Random(5))
    assertEquals(begin().picks.map { it.id }, begin().picks.map { it.id })
    assertEquals(library.size, begin().picks.size)
  }

  /** A page that is left gives up in the middle of the ranking, not after it. */
  @Test
  fun rankingStopsInsideItsLoop() {
    val many = List(2_000) { record("film$it", listOf("Drama"), 100) }
    var looked = 0
    var left = false
    val error = runCatching {
      MyraRecommender.recommend(many, EntertainmentPersonalData(), context(20), checkCancelled = { check(!left) { "left" } }) {
        if (++looked == 10) left = true
        true
      }
    }.exceptionOrNull()
    assertEquals("left", error?.message)
    assertEquals(10, looked)
    left = false
    looked = 0
    assertTrue(runCatching {
      TonightPlanner.fitting(many, EntertainmentPersonalData(), context(20), null, { check(!left) }) {
        if (++looked == 10) left = true
        true
      }
    }.isFailure)
    assertEquals(10, looked)
  }
}
