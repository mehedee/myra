package com.mehedee.myra.tv.core.home

import com.mehedee.myra.tv.core.EntertainmentPersonalData
import com.mehedee.myra.tv.core.SmartCollection
import com.mehedee.myra.tv.core.SmartField
import com.mehedee.myra.tv.core.SmartOperator
import com.mehedee.myra.tv.core.SmartRule
import com.mehedee.myra.tv.core.Version
import com.mehedee.myra.tv.core.trimSpaces

val SmartField.title: String
  get() = when (this) {
    SmartField.KIND -> "Type"
    SmartField.QUALITY -> "Quality"
    SmartField.WATCHED -> "Watched"
    SmartField.LANGUAGE -> "Language"
    SmartField.GENRE -> "Genre"
    SmartField.RUNTIME -> "Runtime"
    SmartField.RATING -> "Rating"
    SmartField.ADDED -> "Added"
  }

/** The values the editor offers. Empty for a field whose values come from the library. */
val SmartField.fixedValues: List<String>
  get() = when (this) {
    SmartField.KIND -> listOf("movie", "series")
    SmartField.QUALITY -> listOf("2160p", "1080p", "720p")
    SmartField.WATCHED -> listOf("yes", "no")
    SmartField.RUNTIME -> listOf("30", "60", "90", "120")
    SmartField.RATING -> listOf("6", "7", "7.5", "8")
    SmartField.ADDED -> listOf("7", "30", "90", "365")
    SmartField.LANGUAGE, SmartField.GENRE -> emptyList()
  }

val SmartOperator.title: String
  get() = when (this) {
    SmartOperator.IS -> "is"
    SmartOperator.IS_NOT -> "is not"
    SmartOperator.UNDER -> "is under"
    SmartOperator.AT_LEAST -> "is at least"
    SmartOperator.WITHIN -> "was added in the last (days)"
  }

/** Rule evaluation and the built-in collections. Port of `SmartCollectionRules`. */
object SmartCollections {
  const val MAXIMUM_RULES = 10
  const val MAXIMUM_COLLECTIONS = 200
  private const val DAY = 86_400_000.0

  /** What a profile has until the viewer changes one of them. The Mac uses the same ids. */
  val defaults: List<SmartCollection> = listOf(
    SmartCollection(
      "5A1B0000-0000-4000-8000-000000000001", "Unwatched 4K",
      listOf(rule(SmartField.QUALITY, "2160p"), rule(SmartField.WATCHED, "no")), pinnedToHome = true,
    ),
    SmartCollection(
      "5A1B0000-0000-4000-8000-000000000002", "Under 30 minutes",
      listOf(rule(SmartField.RUNTIME, "30")), pinnedToHome = true,
    ),
    SmartCollection(
      "5A1B0000-0000-4000-8000-000000000003", "Added this week",
      listOf(rule(SmartField.ADDED, "7")), pinnedToHome = false,
    ),
    SmartCollection(
      "5A1B0000-0000-4000-8000-000000000004", "Series to start",
      listOf(rule(SmartField.KIND, "series"), rule(SmartField.WATCHED, "no")), pinnedToHome = false,
    ),
  )

  fun of(personal: EntertainmentPersonalData): List<SmartCollection> = personal.smartCollections ?: defaults

  /** A rule with the first operator of its field. */
  fun rule(field: SmartField, value: String) = SmartRule(field, field.operators.first(), value)

  /** Maps a file-name quality token to a resolution label; null for tokens that are not one. */
  fun resolution(token: String): String? = when (token.lowercase()) {
    "2160p", "4k" -> "2160p"
    "1080p" -> "1080p"
    "720p" -> "720p"
    "480p" -> "480p"
    else -> null
  }

  /** The resolutions named in the files of a title, highest first. */
  fun resolutions(versions: List<Version>): List<String> {
    val found = HashSet<String>()
    for (version in versions) Version.qualityTokens(version.media.entry.name).mapNotNullTo(found, ::resolution)
    return LABELS.filter { it in found }
  }

  /** A test for the titles that match every rule. Without rules nothing matches. */
  fun matcher(rules: List<SmartRule>, watched: Set<String>, now: Long): (TitleRecord) -> Boolean {
    if (rules.isEmpty()) return { false }
    val tests = rules.map { test(it, watched, now) }
    return { record -> tests.all { it(record) } }
  }

  fun matching(rules: List<SmartRule>, records: List<TitleRecord>, watched: Set<String>, now: Long): List<TitleRecord> =
    records.filter(matcher(rules, watched, now))

  /** Reads the rule once, so that a large library compares ready values. */
  private fun test(rule: SmartRule, watched: Set<String>, now: Long): (TitleRecord) -> Boolean {
    val value = rule.value.trimSpaces()
    val lowered = value.lowercase()
    val wanted = rule.op != SmartOperator.IS_NOT
    return when (rule.field) {
      SmartField.KIND -> check { r -> (r.kind.id == lowered) == wanted }
      SmartField.QUALITY -> {
        val label = resolution(lowered) ?: lowered
        check { r -> (label in r.resolutions) == wanted }
      }
      SmartField.WATCHED -> check { r -> (r.id in watched) == (lowered == "yes") }
      SmartField.LANGUAGE -> check { r -> (r.metadataLanguage?.lowercase() == lowered) == wanted }
      SmartField.GENRE -> check { r -> (lowered in r.genres) == wanted }
      SmartField.RUNTIME -> {
        val limit = value.toIntOrNull()
        val under = rule.op == SmartOperator.UNDER
        check { r ->
          val minutes = r.metadataRuntime
          limit != null && minutes != null && (if (under) minutes < limit else minutes >= limit)
        }
      }
      SmartField.RATING -> {
        val minimum = value.toDoubleOrNull()
        check { r -> minimum != null && r.metadataRating != null && r.metadataRating >= minimum }
      }
      SmartField.ADDED -> {
        val days = value.toIntOrNull()
        check { r -> days != null && now.toDouble() - r.firstDiscovered.toDouble() <= days * DAY }
      }
    }
  }

  private fun check(test: (TitleRecord) -> Boolean) = test

  private val LABELS = listOf("2160p", "1080p", "720p", "480p")
}
