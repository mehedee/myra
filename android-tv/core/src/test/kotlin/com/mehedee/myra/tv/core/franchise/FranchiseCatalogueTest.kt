package com.mehedee.myra.tv.core.franchise

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class FranchiseCatalogueTest {
  private val catalogue = FranchiseCatalogue.bundled()

  @Test
  fun theBundledCatalogueParsesAndHasAVersion() {
    assertEquals(1, catalogue.version)
    assertEquals(75, catalogue.franchises.size)
    assertEquals(15, catalogue.franchises.count { it.isUniverse })
    // Every id is unique and no franchise is empty.
    assertEquals(catalogue.franchises.size, catalogue.franchises.map { it.id }.toSet().size)
    for (def in catalogue.franchises) {
      assertTrue(def.id, def.collections.isNotEmpty() || def.films.isNotEmpty() || def.series.isNotEmpty() || def.keywords.isNotEmpty())
      assertTrue(def.id, def.collections.all { it > 0 })
    }
  }

  @Test
  fun dcIsFourShelvesAndNotOne() {
    val ids = catalogue.franchises.map { it.id }
    assertTrue(listOf("dceu", "dcu", "dark-knight", "the-batman").all { it in ids })
    assertTrue(catalogue.get("dark-knight")!!.collections == listOf(263))
    assertTrue(catalogue.get("the-batman")!!.collections == listOf(948485))
    assertFalse(catalogue.get("dceu")!!.keywordAlone)
  }

  @Test
  fun theApprovedSeriesAreListedByTheirTmdbIds() {
    fun series(id: String) = catalogue.get(id)!!.series.associate { it.tmdb to it.title }
    assertEquals(mapOf(84958 to "Loki", 85271 to "WandaVision"), series("mcu"))
    assertEquals(mapOf(82856 to "The Mandalorian", 83867 to "Andor"), series("starwars"))
    assertEquals(mapOf(110492 to "Peacemaker"), series("dcu"))
    assertEquals(mapOf(202411 to "Monarch: Legacy of Monsters"), series("monsterverse"))
    // No other series is in any franchise: The Boys stands alone.
    assertEquals(6, catalogue.franchises.sumOf { it.series.size })
  }

  @Test
  fun banglaFranchisesAreIn() {
    assertEquals(listOf(245198), catalogue.get("feluda")!!.collections)
    assertEquals(listOf(1320767, 1320769), catalogue.get("byomkesh")!!.collections)
  }

  @Test
  fun deadpoolIsItsOwnSeriesAndNotACollectionOfTheMcu() {
    assertTrue(448150 !in catalogue.get("mcu")!!.collections)
    assertEquals(listOf(448150), catalogue.get("deadpool")!!.collections)
  }

  @Test
  fun storyOrderExistsOnlyWhereTheSpecSaysSo() {
    val withStory = catalogue.franchises.filter { it.story.isNotEmpty() }.map { it.id }.toSet()
    assertEquals(setOf("mcu", "starwars", "middleearth"), withStory)
  }

  @Test
  fun parsingAcceptsUnknownKeysAndRejectsBadFiles() {
    val one = FranchiseCatalogue.parse("""{"version":3,"extra":1,"franchises":[{"id":"a","name":"A","kind":"universe","collections":[1],"note":"x"}]}""")
    assertEquals(3, one.version)
    assertTrue(one.get("a")!!.isUniverse)
    assertNull(one.get("b"))
    assertNotNull(one.get("a")!!.collections)
    for (bad in listOf(
      """{"version":0,"franchises":[]}""",
      """{"version":1,"franchises":[{"id":"a","name":"A"},{"id":"a","name":"B"}]}""",
      """{"version":1,"franchises":[{"id":"c12","name":"A"}]}""",
    )) {
      try {
        FranchiseCatalogue.parse(bad)
        fail(bad)
      } catch (_: IllegalArgumentException) {
      }
    }
  }
}
