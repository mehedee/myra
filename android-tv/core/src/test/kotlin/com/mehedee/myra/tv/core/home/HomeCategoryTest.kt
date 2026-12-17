package com.mehedee.myra.tv.core.home

import com.mehedee.myra.tv.core.EntertainmentPersonalData
import com.mehedee.myra.tv.core.HomeCategoryPreferences
import com.mehedee.myra.tv.core.Kind
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.mehedee.myra.tv.core.home.HomeCategoryKind.*

class HomeCategoryClassifierTest {
  private fun classify(
    name: String,
    kind: Kind = Kind.MOVIE,
    folder: String? = null,
    file: String? = null,
    language: String? = null,
    genres: List<String> = emptyList(),
    omdb: OmdbEvidence? = null,
    source: String = "Library",
  ) = HomeCategoryClassifier.classify(
    title(name, kind, folder, file, language?.let { metadata(name, it, genres) }, source), omdb,
  )

  private fun check(result: HomeCategoryAssignment, primary: HomeCategoryKind?, source: HomeCategorySource?) {
    assertEquals(primary, result.primary)
    assertEquals(source, result.primarySource)
  }

  @Test fun sourceOrder() {
    check(classify("Film", folder = "Hindi", language = "en"), ENGLISH_MOVIES, HomeCategorySource.TMDB)
    check(classify("Dangal", folder = "Bollywood", file = "Dangal.Korean.2016.mkv"), HINDI_MOVIES, HomeCategorySource.FOLDER)
    check(classify("Dangal", folder = "Bollywood"), HINDI_MOVIES, HomeCategorySource.FOLDER)
    check(classify("Movie", file = "Movie.Hindi.2010.1080p.mkv"), HINDI_MOVIES, HomeCategorySource.FILE_NAME)
    check(classify("Dangal", omdb = OmdbEvidence("Hindi, English", "India")), HINDI_MOVIES, HomeCategorySource.OMDB)
    check(classify("Film", language = "hi", omdb = OmdbEvidence("English")), HINDI_MOVIES, HomeCategorySource.TMDB)
    check(classify("Film", folder = "Hindi", language = "ja", genres = listOf("Drama")), OTHER_LANGUAGES, HomeCategorySource.TMDB)
  }

  @Test fun anime() {
    check(classify("Show", Kind.SERIES, language = "ja", genres = listOf("Animation", "Drama")), ANIME, HomeCategorySource.TMDB)
    assertEquals(TV_SERIES, classify("Show", Kind.SERIES, language = "ja", genres = listOf("Drama")).primary)
    check(classify("Show", Kind.SERIES, folder = "Anime", language = "en"), ANIME, HomeCategorySource.FOLDER)
    check(classify("Film", omdb = OmdbEvidence("Japanese", "Japan", "Animation, Fantasy")), ANIME, HomeCategorySource.OMDB)
    assertEquals(ENGLISH_MOVIES, classify("Film", omdb = OmdbEvidence("English", "United States", "Animation")).primary)
    assertEquals(ANIME, classify("Show", Kind.SERIES, source = "Anime").primary)
  }

  @Test fun languageAndTypeShelves() {
    assertEquals(KOREAN_SERIES, classify("Drama", Kind.SERIES, language = "ko", genres = listOf("Drama")).primary)
    assertEquals(OTHER_LANGUAGES, classify("Film", language = "ko", genres = listOf("Drama")).primary)
    assertEquals(KOREAN_SERIES, classify("Show", Kind.SERIES, folder = "K-Drama").primary)
    check(classify("Show", Kind.SERIES), TV_SERIES, HomeCategorySource.TYPE)
    assertEquals(TV_SERIES, classify("Show", Kind.SERIES, folder = "TV Shows").primary)
    check(classify("Mystery"), null, null)
  }

  @Test fun genreShelves() {
    val both = classify("Film", language = "hi", genres = listOf("Documentary", "Family"))
    assertEquals(HINDI_MOVIES, both.primary)
    assertEquals(setOf(DOCUMENTARIES, KIDS_AND_FAMILY), both.genreShelves)
    assertFalse(DOCUMENTARIES in classify("Film", folder = "Documentaries", language = "en", genres = listOf("Drama")).genreShelves)
    assertTrue(DOCUMENTARIES in classify("Film", folder = "Documentaries").genreShelves)
    assertTrue(KIDS_AND_FAMILY in classify("Film", language = "en", genres = listOf("Family", "Comedy")).genreShelves)
    assertFalse(KIDS_AND_FAMILY in classify("Family Guy", Kind.SERIES, folder = "Family Guy (1999)").genreShelves)
  }
}

class HomeCategoryBuilderTest {
  private fun hindi(count: Int) = (0 until count).map { title("Film $it", folder = "Hindi") }

  @Test fun shelfAppearsOnlyAtThreshold() {
    assertEquals(8, HomeCategoryRules.MINIMUM_TITLE_COUNT)
    assertTrue(HomeCategoryBuilder.categoriesOf(hindi(7)).isEmpty())
    val categories = HomeCategoryBuilder.categoriesOf(hindi(8))
    assertEquals(listOf(HINDI_MOVIES), categories.map { it.kind })
    assertEquals(8, categories.first().count)
  }

  @Test fun thresholdAppliesPerShelf() {
    val english = (0 until 3).map { title("English $it", metadata = metadata("English $it")) }
    assertEquals(listOf(HINDI_MOVIES), HomeCategoryBuilder.categoriesOf(hindi(8) + english).map { it.kind })
  }

  @Test fun categoryIdsAreStable() {
    assertEquals(
      listOf("english-movies", "hindi-movies", "anime", "other-languages", "tv-series", "korean-series",
        "documentaries", "kids-and-family"),
      HomeCategoryKind.entries.map { it.id },
    )
    assertTrue(HomeCategoryKind.entries.all { it.rule.isNotEmpty() })
  }

  @Test fun buildIsDeterministicAcrossInputOrder() {
    val titles = (0 until 40).map {
      title("Film ${it % 5}", folder = "Hindi", metadata = metadata("Film", "hi", rating = (it % 3).toDouble()))
    }
    assertEquals(HomeCategoryBuilder.categoriesOf(titles), HomeCategoryBuilder.categoriesOf(titles.reversed()))
  }

  @Test fun titlesSortByRatingThenNameThenId() {
    val rated = listOf("Beta" to 6.0, "alpha" to 6.0, "Gamma" to 9.0)
      .map { title(it.first, folder = "Hindi", metadata = metadata(it.first, "hi", rating = it.second)) }
    val bare = listOf("Delta", "Echo", "Foxtrot", "Golf", "Hotel").map { title(it, folder = "Hindi") }
    assertEquals(
      listOf("Gamma", "alpha", "Beta", "Delta", "Echo", "Foxtrot", "Golf", "Hotel").map { "movie|$it" },
      HomeCategoryBuilder.categoriesOf(rated + bare).first().titleIds,
    )
  }

  @Test fun arrangedAppliesPreferences() {
    val titles = hindi(8) + (0 until 8).map { title("Show $it", Kind.SERIES, folder = "Anime") }
    val preferences = HomeCategoryPreferences().settingHidden("hindi-movies", true).settingPinned("anime", true)
    val arranged = preferences.arrange(HomeCategoryBuilder.categoriesOf(titles))
    assertEquals(listOf("anime", "hindi-movies"), arranged.map { it.id })
    assertEquals(listOf(true, false), arranged.map { it.isPinned })
    assertEquals(listOf(false, true), arranged.map { it.isHidden })
  }

  @Test fun largeLibraryClassifies() {
    val folders = listOf("Hindi", "Anime", "K-Drama", "Documentaries", "Kids", "Movies", "TV Shows")
    val titles = (0 until 100_000).map {
      title(
        "Title $it", if (it % 3 == 0) Kind.SERIES else Kind.MOVIE, folders[it % folders.size],
        "Title.$it.S01E01.mkv",
        if (it % 2 == 0) {
          metadata("T$it", if (it % 4 == 0) "en" else "hi", listOf(if (it % 5 == 0) "Documentary" else "Drama"), (it % 10).toDouble())
        } else null,
      )
    }
    var start = System.nanoTime()
    val categories = HomeCategoryBuilder.categoriesOf(titles)
    println("HomeCategory 100k classify+build: ${(System.nanoTime() - start) / 1_000_000} ms")
    assertFalse(categories.isEmpty())
    fun heap(): Long {
      repeat(3) { System.gc() }
      return Runtime.getRuntime().run { totalMemory() - freeMemory() }
    }
    val before = heap()
    start = System.nanoTime()
    val index = HomeCatalogueIndex.of(titles.asSequence())
    println("Home index 100k records: ${(System.nanoTime() - start) / 1_000_000} ms")
    println("Home index heap: about ${(heap() - before) / 100_000} bytes per title, ids excluded")
    assertEquals(100_000, titles.size) // keeps the input alive through the measurement
    start = System.nanoTime()
    val projection = index.project(EntertainmentPersonalData())
    println("Home first projection 100k: ${(System.nanoTime() - start) / 1_000_000} ms")
    start = System.nanoTime()
    index.project(EntertainmentPersonalData(), HomeFilter(selection = LibraryFilterSelection(kind = LibraryKind.MOVIES)))
    println("Home filtered projection 100k: ${(System.nanoTime() - start) / 1_000_000} ms")
    assertEquals(100_000, projection.filtered.size)
  }
}

class HomeCategoryPreferencesTest {
  private fun category(kind: HomeCategoryKind) = HomeCategory(kind, (0 until 8).map { "${kind.id}-$it" })
  private val json = Json { ignoreUnknownKeys = true }
  private fun decode(text: String) = json.decodeFromString(HomeCategoryPreferences.serializer(), text)

  @Test fun roundTripPreservesChoices() {
    val preferences = HomeCategoryPreferences().settingHidden("anime", true)
      .settingPinned("korean-series", true).withOrder(listOf("tv-series", "anime"))
    val decoded = decode(json.encodeToString(HomeCategoryPreferences.serializer(), preferences))
    assertEquals(preferences, decoded)
    assertEquals(1, decoded.version)
  }

  @Test fun missingAndCorruptFieldsFallBack() {
    assertEquals(HomeCategoryPreferences(), decode("{}"))
    val partial = decode("""{"version":1,"hidden":["anime"]}""")
    assertEquals(setOf("anime"), partial.hidden)
    assertEquals(emptyList<String>(), partial.order)
    val corrupt = decode("""{"version":"x","order":42,"pinned":["anime"]}""")
    assertEquals(1, corrupt.version)
    assertEquals(emptyList<String>(), corrupt.order)
    assertEquals(setOf("anime"), corrupt.pinned)
    assertNull(EntertainmentPersonalData().homeCategories)
  }

  @Test fun arrangePutsPinnedFirstThenOrderThenDefault() {
    val preferences = HomeCategoryPreferences().withOrder(listOf("tv-series", "anime")).settingPinned("hindi-movies", true)
    val arranged = preferences.arrange(listOf(ENGLISH_MOVIES, HINDI_MOVIES, ANIME, TV_SERIES).map(::category))
    assertEquals(listOf("hindi-movies", "tv-series", "anime", "english-movies"), arranged.map { it.id })
  }

  @Test fun arrangeKeepsHiddenAndIgnoresUnknownIds() {
    val categories = listOf(category(ENGLISH_MOVIES), category(ANIME))
    val hidden = HomeCategoryPreferences().settingHidden("anime", true)
    assertEquals(listOf(false, true), hidden.arrange(categories).map { it.isHidden })
    assertEquals(listOf(false, false), hidden.settingHidden("anime", false).arrange(categories).map { it.isHidden })
    val ordered = HomeCategoryPreferences().withOrder(listOf("gone", "anime", "anime"))
    assertEquals(listOf("gone", "anime"), ordered.order)
    assertEquals(listOf("anime", "english-movies"), ordered.arrange(categories).map { it.id })
  }

  @Test fun moveReordersWithinCurrentArrangement() {
    var preferences = HomeCategoryPreferences().moving("anime", 0, listOf("english-movies", "hindi-movies", "anime"))
    assertEquals(listOf("anime", "english-movies", "hindi-movies"), preferences.order)
    preferences = preferences.moving("english-movies", 99, preferences.order)
    assertEquals(listOf("anime", "hindi-movies", "english-movies"), preferences.order)
  }

  @Test fun sectionsMoveAndHide() {
    val preferences = HomeCategoryPreferences().movingSection(HomeSection.BROWSE, -1)
    assertEquals(HomeSection.BROWSE, preferences.arrangedSections().first())
    assertFalse(preferences.settingSectionHidden(HomeSection.RECENT, true).isShown(HomeSection.RECENT))
    assertNull(preferences.settingSectionHidden(HomeSection.RECENT, false).hiddenSections)
  }
}

class HomeCategoryOrderTest {
  /** Swift orders by scalar value; UTF-16 order would put the surrogate pair first. */
  @Test fun equalRatingsSortAsSwiftStrings() {
    val assignment = HomeCategoryAssignment(HomeCategoryKind.ENGLISH_MOVIES, HomeCategorySource.TMDB, emptySet())
    val candidates = listOf("\uD835\uDC1A", "\uFF41").map { CategoryCandidate(it, it, 7.0, assignment) }
    assertEquals(listOf("\uFF41", "\uD835\uDC1A"), HomeCategoryBuilder.categories(candidates, 1).single().titleIds)
  }
}
