package com.mehedee.myra.tv.core.home

import com.mehedee.myra.tv.core.EntertainmentPersonalData
import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.core.SmartCollection
import com.mehedee.myra.tv.core.SmartField
import com.mehedee.myra.tv.core.SmartOperator
import com.mehedee.myra.tv.core.SmartRule
import com.mehedee.myra.tv.core.Title
import com.mehedee.myra.tv.core.collectionName
import com.mehedee.myra.tv.core.creatingCollection
import com.mehedee.myra.tv.core.deletingCollection
import com.mehedee.myra.tv.core.deletingSmartCollection
import com.mehedee.myra.tv.core.newCollectionId
import com.mehedee.myra.tv.core.pinningSmartCollection
import com.mehedee.myra.tv.core.renamingCollection
import com.mehedee.myra.tv.core.savingSmartCollection
import com.mehedee.myra.tv.core.settingInCollection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The smart collection cases of the Mac's LibraryQualityTests, then each operator of each field. */
class SmartCollectionsTest {
  private val now = 1_750_000_000_000
  private val day = 86_400_000L

  private val sintel = title("Sintel", file = "Sintel.2160p.mkv", metadata = metadata("Sintel", genres = listOf("Animation"), runtime = 15))
  private val heist = title("Heist", file = "Heist.1080p.mkv", metadata = metadata("Heist", genres = listOf("Thriller"), runtime = 110))
  private val show = title(
    "Show", Kind.SERIES, file = "Show.S01E01.720p.mkv", metadata = metadata("Show", language = "ko", runtime = 45, rating = 8.4),
  )
  private val all = listOf(sintel, heist, show)

  private fun found(titles: List<Title>, watched: Set<String>, vararg rules: SmartRule): List<String> {
    val factory = TitleRecordFactory()
    return SmartCollections.matching(rules.toList(), titles.map(factory::record), watched, now).map { it.displayName }
  }

  private fun found(field: SmartField, op: SmartOperator, value: String, watched: Set<String> = emptySet()) =
    found(all, watched, SmartRule(field, op, value))

  private fun rule(field: SmartField, value: String) = SmartCollections.rule(field, value)

  @Test
  fun aRuleNeedsAnOperatorOfItsFieldAndANumber() {
    assertTrue(rule(SmartField.QUALITY, "2160p").isValid)
    assertFalse(SmartRule(SmartField.WATCHED, SmartOperator.AT_LEAST, "yes").isValid)
    assertFalse(SmartRule(SmartField.RUNTIME, SmartOperator.UNDER, "long").isValid)
    assertFalse(rule(SmartField.GENRE, "  ").isValid)
  }

  @Test
  fun type() {
    assertEquals(listOf("Show"), found(SmartField.KIND, SmartOperator.IS, "series"))
    assertEquals(listOf("Sintel", "Heist"), found(SmartField.KIND, SmartOperator.IS, "Movie"))
    assertEquals(listOf("Sintel", "Heist"), found(SmartField.KIND, SmartOperator.IS_NOT, "series"))
  }

  @Test
  fun quality() {
    assertEquals(listOf("Sintel"), found(SmartField.QUALITY, SmartOperator.IS, "2160p"))
    assertEquals(listOf("Sintel"), found(SmartField.QUALITY, SmartOperator.IS, "4K"))
    assertEquals(listOf("Heist", "Show"), found(SmartField.QUALITY, SmartOperator.IS_NOT, "2160p"))
    assertEquals(listOf("Film"), found(listOf(title("Film", file = "Film.4K.mkv")), emptySet(), rule(SmartField.QUALITY, "2160p")))
    // Only what the Mac reads: "UHD" in a name is no resolution, so both apps list the same titles.
    assertEquals(emptyList<String>(), found(listOf(title("Film", file = "Film.UHD.mkv")), emptySet(), rule(SmartField.QUALITY, "2160p")))
  }

  @Test
  fun aTitleHasTheResolutionsOfAllItsFiles() {
    val both = title("Film", versions = listOf(version("Film.720p.mkv"), version("Film.2160p.mkv")))
    assertEquals(listOf("2160p", "720p"), TitleRecordFactory().record(both).resolutions)
  }

  @Test
  fun watched() {
    assertEquals(listOf("Heist"), found(SmartField.WATCHED, SmartOperator.IS, "yes", setOf(heist.id)))
    assertEquals(listOf("Sintel", "Show"), found(SmartField.WATCHED, SmartOperator.IS, "no", setOf(heist.id)))
  }

  @Test
  fun language() {
    assertEquals(listOf("Show"), found(SmartField.LANGUAGE, SmartOperator.IS, "KO"))
    assertEquals(listOf("Sintel", "Heist"), found(SmartField.LANGUAGE, SmartOperator.IS_NOT, "ko"))
    // Without details the language is unknown, which is not Korean.
    val bare = listOf(title("Bare"))
    assertEquals(emptyList<String>(), found(bare, emptySet(), rule(SmartField.LANGUAGE, "ko")))
    assertEquals(listOf("Bare"), found(bare, emptySet(), SmartRule(SmartField.LANGUAGE, SmartOperator.IS_NOT, "ko")))
  }

  @Test
  fun genre() {
    assertEquals(listOf("Sintel"), found(SmartField.GENRE, SmartOperator.IS, "animation"))
    assertEquals(listOf("Heist", "Show"), found(SmartField.GENRE, SmartOperator.IS_NOT, "Animation"))
  }

  @Test
  fun runtime() {
    assertEquals(listOf("Sintel"), found(SmartField.RUNTIME, SmartOperator.UNDER, "30"))
    assertEquals(listOf("Heist"), found(SmartField.RUNTIME, SmartOperator.AT_LEAST, "110"))
    assertEquals(emptyList<String>(), found(SmartField.RUNTIME, SmartOperator.UNDER, "15"))
    assertEquals("no runtime is not short", emptyList<String>(), found(listOf(title("Bare")), emptySet(), rule(SmartField.RUNTIME, "30")))
    assertEquals("the Mac takes whole minutes only", emptyList<String>(), found(SmartField.RUNTIME, SmartOperator.UNDER, "30.5"))
  }

  @Test
  fun rating() {
    assertEquals(listOf("Show"), found(SmartField.RATING, SmartOperator.AT_LEAST, "7.5"))
    assertEquals(listOf("Sintel", "Heist", "Show"), found(SmartField.RATING, SmartOperator.AT_LEAST, "7"))
    assertEquals(emptyList<String>(), found(listOf(title("Bare")), emptySet(), rule(SmartField.RATING, "0")))
  }

  @Test
  fun added() {
    fun at(name: String, days: Int) = title(name, versions = listOf(version("$name.mkv", discovered = now - days * day)))
    val titles = listOf(at("New", 3), at("Edge", 7), at("Old", 90))
    assertEquals(listOf("New", "Edge"), found(titles, emptySet(), rule(SmartField.ADDED, "7")))
    // A new copy of an old title does not make it new.
    val again = title("Again", versions = listOf(version("a.mkv", discovered = now - 90 * day), version("b.mkv", discovered = now)))
    assertEquals(emptyList<String>(), found(listOf(again), emptySet(), rule(SmartField.ADDED, "7")))
  }

  @Test
  fun everyRuleMustMatchAndNoRuleMatchesNothing() {
    val rules = arrayOf(rule(SmartField.QUALITY, "2160p"), rule(SmartField.WATCHED, "no"))
    assertEquals(listOf("Sintel"), found(all, emptySet(), *rules))
    assertEquals(emptyList<String>(), found(all, setOf(sintel.id), *rules))
    assertEquals(emptyList<String>(), found(all, emptySet()))
  }

  @Test
  fun theDefaultsAreThoseOfTheMac() {
    val defaults = SmartCollections.defaults
    assertEquals(listOf("Unwatched 4K", "Under 30 minutes"), defaults.filter { it.pinnedToHome }.map { it.name })
    assertTrue(defaults.all { it.isValid })
    assertEquals(4, defaults.map { it.id }.toSet().size)
    assertEquals(SmartRule(SmartField.RUNTIME, SmartOperator.UNDER, "30"), defaults[1].rules.single())
    for (field in SmartField.entries) assertTrue(field.fixedValues.all { rule(field, it).isValid })
  }

  @Test
  fun collectionsAreMadeRenamedFilledAndDeleted() {
    val id = newCollectionId()
    assertEquals(id, java.util.UUID.fromString(id).toString().uppercase())
    var data = EntertainmentPersonalData().creatingCollection(id, "  Rainy days ", "movie|dune|2021")
    assertEquals("Rainy days", data.collections.single().name)
    assertEquals(setOf("movie|dune|2021"), data.collections.single().titleIDs)
    assertEquals(data, data.creatingCollection(newCollectionId(), "   "))
    assertEquals(data, data.renamingCollection(id, " "))
    data = data.settingInCollection(id, "movie|heat|1995", true).settingInCollection(id, "movie|dune|2021", false)
    assertEquals(setOf("movie|heat|1995"), data.collections.single().titleIDs)
    assertEquals("Sundays", data.renamingCollection(id, "Sundays").collections.single().name)
    assertEquals(emptyList<Any>(), data.deletingCollection(id).collections)
    assertEquals(200, collectionName("x".repeat(300)).length)
  }

  @Test
  fun theDefaultsAreWrittenOnTheFirstChange() {
    val empty = EntertainmentPersonalData()
    assertNull(empty.smartCollections)
    val unpinned = empty.pinningSmartCollection(SmartCollections.defaults[0].id, false)
    assertEquals(listOf(false, true, false, false), unpinned.smartCollections!!.map { it.pinnedToHome })
    assertEquals(3, empty.deletingSmartCollection(SmartCollections.defaults[0].id).smartCollections!!.size)
    val mine = SmartCollection(newCollectionId(), " Mine ", listOf(rule(SmartField.GENRE, " Drama ")), false)
    val saved = empty.savingSmartCollection(mine)
    assertEquals("Mine", saved.smartCollections!!.last().name)
    assertEquals("Drama", saved.smartCollections!!.last().rules.single().value)
    assertEquals(5, saved.savingSmartCollection(mine.copy(name = "Renamed")).smartCollections!!.size)
    assertEquals("an incomplete one is not saved", empty, empty.savingSmartCollection(mine.copy(rules = emptyList())))
    assertEquals(
      "deleting all of them does not bring the defaults back", emptyList<SmartCollection>(),
      SmartCollections.of(SmartCollections.defaults.fold(empty) { data, it -> data.deletingSmartCollection(it.id) }),
    )
  }
}
