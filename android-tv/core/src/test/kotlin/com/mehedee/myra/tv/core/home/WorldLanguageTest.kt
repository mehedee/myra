package com.mehedee.myra.tv.core.home

import com.mehedee.myra.tv.core.DirectoryEntry
import com.mehedee.myra.tv.core.EntertainmentPersonalData
import com.mehedee.myra.tv.core.EntryKind
import com.mehedee.myra.tv.core.HomeCategoryPreferences
import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.core.MediaFile
import com.mehedee.myra.tv.core.Metadata
import com.mehedee.myra.tv.core.Title
import com.mehedee.myra.tv.core.Version
import com.mehedee.myra.tv.core.recommend.MyraRecommender
import com.mehedee.myra.tv.core.recommend.MyraViewingContext
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class WorldLanguageTest {
  @Test fun theFourLanguagesKeepTheirTabOrderAndLibraries() {
    assertEquals(listOf("Hindi", "South Indian", "Bangla", "Korean"), WorldLanguage.entries.map { it.label })
    assertEquals(
      setOf(SourceLibraries.HINDI, SourceLibraries.SOUTH_INDIAN, SourceLibraries.BANGLA, SourceLibraries.KOREAN),
      WorldLanguage.libraries,
    )
  }

  @Test fun aWorldLibraryDecidesWhateverTheLanguage() {
    assertEquals(listOf(WorldLanguage.HINDI), WorldLanguage.fromMask(WorldLanguage.maskOf(listOf("Hindi"), null)))
    assertEquals(listOf(WorldLanguage.KOREAN), WorldLanguage.fromMask(WorldLanguage.maskOf(listOf("Korean"), "en")))
    assertEquals(listOf(WorldLanguage.BANGLA), WorldLanguage.fromMask(WorldLanguage.maskOf(listOf("English 1080p", "Bangla"), null)))
  }

  @Test fun aTmdbLanguageDecidesInAnEnglishSource() {
    fun languages(code: String?) = WorldLanguage.fromMask(WorldLanguage.maskOf(listOf("English 1080p"), code))
    assertEquals(listOf(WorldLanguage.HINDI), languages("hi"))
    assertEquals(listOf(WorldLanguage.BANGLA), languages("bn"))
    assertEquals(listOf(WorldLanguage.KOREAN), languages("ko"))
    for (code in listOf("ta", "te", "ml", "kn", "TA")) assertEquals(code, listOf(WorldLanguage.SOUTH_INDIAN), languages(code))
  }

  @Test fun anEnglishFilmWithoutLanguageInfoIsNotWorld() {
    assertFalse(WorldLanguage.isWorld(listOf("English 1080p"), null))
    assertFalse(WorldLanguage.isWorld(listOf("English 1080p"), "en"))
    assertFalse(WorldLanguage.isWorld(emptyList(), null))
    assertFalse(WorldLanguage.isWorld(listOf("Foreign Language"), "fr"))
    assertFalse(WorldLanguage.isWorld(listOf("Animation"), "ja"))
  }

  @Test fun aTitleCanBelongToTwoLanguages() {
    val mask = WorldLanguage.maskOf(listOf("Hindi"), "ko")
    assertEquals(listOf(WorldLanguage.HINDI, WorldLanguage.KOREAN), WorldLanguage.fromMask(mask))
  }
}

class WorldHomeTest {
  private val zone = ZoneId.of("UTC")
  private val factory = TitleRecordFactory()
  private val context = MyraViewingContext(Instant.parse("2026-12-18T14:00:00Z").toEpochMilli(), zone)

  private fun file(source: String, name: String) = MediaFile(
    source, source, "http://nas.invalid/$source/", DirectoryEntry(name, "http://nas.invalid/$source/$name", EntryKind.FILE), name,
  )

  private fun record(
    name: String, source: String = "Sam English Movies", language: String? = "en", genres: List<String> = listOf("Drama"),
    kind: Kind = Kind.MOVIE,
  ): TitleRecord = factory.record(
    Title(
      "${kind.id}|${name.lowercase()}|2020", name, "2020", kind,
      listOf(Version(file(source, "$name.2020.1080p.mkv"), firstDiscovered = 5)),
      language?.let {
        Metadata(
          (name.hashCode() and 0x7fffffff) + 1, name, "", rating = 8.2, voteCount = 5000, genres = genres,
          language = it, backdropUrl = "https://image.tmdb.org/t/p/w1280/b.jpg",
        )
      },
    )
  )

  private val english = listOf("Arrival", "Heat", "Alien", "Dune").map { record(it) }
  private val hindiLibrary = record("Lagaan", source = "Hindi Movies", language = "hi")
  private val hindiInEnglishSource = record("Dangal", language = "hi")
  private val tamil = record("Vikram", source = "South Indian", language = "ta")
  private val bangla = record("Hawa", source = "Kolkata Bangla", language = "bn")
  private val korean = record("Parasite", source = "Korean Movies", language = "ko")
  private val koreanSeries = record("Squid Game", source = "Korean TV", language = "ko", kind = Kind.SERIES)
  private val world = listOf(hindiLibrary, hindiInEnglishSource, tamil, bangla, korean, koreanSeries)
  private val all = english + world

  private fun shelves(personal: EntertainmentPersonalData = EntertainmentPersonalData(), records: List<TitleRecord> = all) =
    HomeShelves(records, personal, HomeFilters(), 2026)

  private val worldIds = world.map { it.id }.toSet()

  @Test fun theRecordsAreWorldAsDefined() {
    assertTrue(world.all { it.isWorld })
    assertTrue(english.none { it.isWorld })
  }

  @Test fun noRowTypeHoldsAWorldTitle() {
    val shelves = shelves()
    assertTrue(shelves.newOnServers().isNotEmpty())
    val rows = buildMap<String, List<String>> {
      put("new", shelves.newOnServers(Int.MAX_VALUE))
      put("top", shelves.topRated(Int.MAX_VALUE))
      put("suggestible", shelves.suggestible.map { it.id })
      put("recommended", MyraRecommender.recommend(shelves.suggestible, EntertainmentPersonalData(), context, 50).map { it.id })
      put("hero", listOfNotNull(shelves.hero(context)))
      put("heroWithoutDetails", listOfNotNull(shelves.heroWithoutDetails(context)))
      put("details", shelves.needingDetails(emptyList(), 100))
      put("visible", shelves.visibleOf(all.map { it.id }))
      for (library in SourceLibraries.known + "Sam English Movies") put("library:$library", shelves.library(library))
      for (genre in HomeGenre.entries) put("genre:${genre.label}", shelves.genre(genre))
    }
    for ((row, ids) in rows) assertTrue("$row: ${ids.filter { it in worldIds }}", ids.none { it in worldIds })
    assertTrue(rows.getValue("new").size == english.size)
  }

  @Test fun worldLibrariesHaveNoHomeRow() {
    val shelves = shelves()
    assertEquals(listOf("English 1080p"), shelves.libraries)
    assertTrue(HomeLayout.defaults(SourceLibraries.known).none { it.title in WorldLanguage.libraries })
    assertEquals(listOf("English 1080p", "Animation", "IMDb Top 250"), HomeLayout.defaults(SourceLibraries.known).filter { it.id.startsWith("lib-") }.map { it.title })
  }

  @Test fun theHeroIsNeverAWorldTitleEvenWhenOnlyWorldTitlesExist() {
    val onlyWorld = shelves(records = world)
    assertNull(onlyWorld.hero(context))
    assertNull(onlyWorld.heroWithoutDetails(context))
    assertTrue(onlyWorld.suggestible.isEmpty())
    assertFalse(onlyWorld.stillSuitsHero(korean.id, context, needsDetails = false))
  }

  @Test fun anEarlierWorldHeroNoLongerSuits() {
    val shelves = shelves()
    assertFalse(shelves.stillSuitsHero(hindiInEnglishSource.id, context, needsDetails = true))
    assertTrue(shelves.stillSuitsHero(english.first().id, context, needsDetails = true))
  }

  @Test fun aWorldDuplicateOfAnEnglishFilmKeepsItOffHome() {
    // The same TMDB film in an English and a Hindi library is one title, and a World one.
    val tmdb = 4242
    fun copy(source: String, name: String) = factory.record(
      Title("movie|$name", name, "2020", Kind.MOVIE, listOf(Version(file(source, "$name.1080p.mkv"))),
        Metadata(tmdb, name, "", rating = 8.0, voteCount = 900, language = "en")),
    )
    val shelves = shelves(records = english + copy("Sam English Movies", "Bahubali") + copy("Hindi Movies", "Bahubali 2015"))
    assertTrue(shelves.newOnServers(Int.MAX_VALUE).none { it.startsWith("movie|bahubali") })
    assertEquals(listOf("English 1080p"), shelves.libraries)
  }

  @Test fun savedChoicesThatMentionRemovedRowsStillArrange() {
    val old = HomeCategoryPreferences(
      order = listOf("lib-hindi", HomeLayout.NEW, "lib-korean", "lib-english-1080p"),
      hidden = setOf("lib-bangla"), pinned = setOf("lib-south-indian"),
    )
    val rows = HomeLayout.arrange(HomeLayout.defaults(listOf("English 1080p", "Hindi", "Korean")), old)
    val ids = rows.map { it.id }
    assertTrue(ids.none { it == "lib-hindi" || it == "lib-korean" || it == "lib-south-indian" || it == "lib-bangla" })
    assertTrue("lib-english-1080p" in ids)
    assertEquals(ids.distinct(), ids)
    // A stored order that names them stays valid when moving what is left.
    val moved = HomeLayout.moving(old, HomeLayout.NEW, 0, ids)
    assertTrue(HomeLayout.NEW in moved.order)
  }
}
