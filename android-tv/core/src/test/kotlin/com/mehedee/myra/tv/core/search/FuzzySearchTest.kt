package com.mehedee.myra.tv.core.search

import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.core.home.title
import com.mehedee.myra.tv.core.home.version
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

private fun file(name: String, vararg aliases: String) = SearchDocument(name, listOf(name) + aliases, name)

class FuzzySearchTest {
  @Test fun typosReorderedWordsUnicodeAndNumericConstraints() {
    assertNotNull(FuzzySearch.score("intersteller", "Interstellar.2014.1080p.mkv"))
    assertNotNull(FuzzySearch.score("rings lord", "The Lord of the Rings.mkv"))
    assertNotNull(FuzzySearch.score("amelie", "Amélie.2001.mkv"))
    assertNull(FuzzySearch.score("movie 2024", "Movie 2023.mkv"))
    assertNull(FuzzySearch.score("jaws", "Lawrence of Arabia.mkv"))
    assertTrue(FuzzySearch.score("interstellar", "Interstellar.mkv")!! < FuzzySearch.score("interstellar", "Intersteller.mkv")!!)
    assertNotNull(FuzzySearch.score("পথের", "পথের পাঁচালী.mkv"))
    assertEquals(1, FuzzySearch.editDistance("kitten", "mitten", 2))
    assertEquals(3, FuzzySearch.editDistance("kitten", "sitting", 2))
  }

  /** Lengths and edits count Swift `Character`s; the expected sizes come from Swift 6. */
  @Test fun spellingRulesCountGraphemeClusters() {
    fun sizes(text: String): List<Int> {
      val starts = IntArray(text.length + 1)
      val count = Graphemes.starts(text, 0, text.length, starts)
      return (0 until count).map { starts[it + 1] - starts[it] }
    }
    assertEquals(listOf(1, 2, 1), sizes("পথের"))
    assertEquals(listOf(3, 2), sizes("ক্ষমা"))
    assertEquals(listOf(6), sizes("স্ত্রী"))
    assertEquals(listOf(3, 4, 1), sizes("क्षत्रिय"))
    assertEquals(listOf(2, 1), sizes("ಕ್ಷ"))
    assertEquals(listOf(3), sizes("ค่ำ"))
    assertEquals(listOf(2, 2, 1, 1), sizes("မြန်မာ"))
    assertEquals(listOf(3), sizes("\u1112\u1161\u11AB"))
    // One wrong cluster is one edit, however many code points it holds.
    assertEquals(1, FuzzySearch.editDistance("পাঁচালী", "পাচালী", 2))
    assertEquals(1, FuzzySearch.editDistance("ক্ষমতা", "কমতা", 1))
    assertNotNull(FuzzySearch.score("ক্ষমতাবান", "কমতাবান.mkv"))
    assertEquals(listOf("a"), FuzzySearchIndex(listOf(SearchDocument("a", listOf("কমতাবান")))).search("ক্ষমতাবান").ids)
    // Three clusters are too short for tolerance, although they are seven code points.
    assertNull(FuzzySearch.score("পাঁচালী", "পাঁচালা.mkv"))
  }

  @Test fun everyEpisodeFileNameIsSearchableUpToTheCap() {
    val versions = (1..250).map { version("Show/Show.S01E$it.Chapter$it.mkv") }
    val show = title("Show", Kind.SERIES, versions = versions + versions.first())
    val document = SearchDocument.of(show)
    assertEquals(SearchDocument.MAXIMUM_FILE_NAMES, document.names.count { it.endsWith(".mkv") })
    assertEquals(listOf(show.id), FuzzySearchIndex(listOf(document)).search("chapter199").ids)
  }

  @Test fun boundedSafeCandidateExpression() {
    val expression = FuzzySearch.matchExpression("abcdef ".repeat(1000))!!
    assertTrue(expression.split(" OR ").size <= 64)
    assertNull(FuzzySearch.matchExpression("a b"))
    assertFalse(FuzzySearch.matchExpression("abc OR DELETE")!!.contains("DELETE"))
    assertEquals("abc bcd", FuzzySearch.indexGrams("Abcd ab"))
  }

  @Test fun typoSearchAndStablePagination() {
    val names = listOf("Interstellar.2014.mkv", "Intersteller.2015.mkv", "The.Lord.of.the.Rings.mkv", "Unrelated.mkv")
    val index = FuzzySearchIndex(names.reversed().map { file(it) })
    val all = index.search("interstellar")
    assertEquals(names.take(2), all.ids)
    assertEquals(listOf(names[1]), index.search("interstellar", limit = 1, offset = 1).ids)
    assertEquals(2, index.search("interstellar", limit = 1, offset = 1).total)
    assertEquals(2, index.search("intersteller").ids.size)
    assertEquals(names[2], index.search("rings lord").ids.first())
  }

  @Test fun aliasesExactModeAndShortQueries() {
    val index = FuzzySearchIndex(listOf(file("Le.Fabuleux.Destin.2001.mkv", "Le Fabuleux Destin", "Amélie")))
    val id = "Le.Fabuleux.Destin.2001.mkv"
    for (query in listOf("amelie", "ameli", "fabuleu destn")) assertEquals(query, listOf(id), index.search(query).ids)
    assertTrue(index.search("fabuleu destn", fuzzy = false).ids.isEmpty())
    assertTrue(index.search("---").ids.isEmpty())
    assertTrue(index.search("am").ids.isEmpty())
    assertTrue(index.search("amelie", isCancelled = { true }).ids.isEmpty())
  }

  /** The character filters must never reject a name the scorer accepts. */
  @Test fun prefilterAgreesWithScoring() {
    val random = Random(7)
    val units = listOf("a", "b", "c", "d", "e", "1", "ক", "ষ", "ক্ষ", "কা")
    fun word() = List(random.nextInt(1, 10)) { units[random.nextInt(units.size)] }.joinToString("")
    val names = List(400) { List(random.nextInt(1, 4)) { word() }.joinToString(" ") }.distinct()
    val index = FuzzySearchIndex(names.map { file(it) })
    repeat(1500) {
      val query = if (random.nextBoolean()) word() else "${word()} ${word()}"
      if (query.length < 3) return@repeat
      val expected = names.filter { name ->
        if (query.split(' ').any { Graphemes.starts(it, 0, it.length, IntArray(it.length + 1)) >= 3 }) FuzzySearch.score(query, name) != null else name.contains(query)
      }.toSet()
      assertEquals(query, expected, index.search(query, limit = 500).ids.toSet())
    }
  }
}

class FuzzySearchBenchmarkTest {
  private fun heap(): Long {
    repeat(3) { System.gc() }
    return Runtime.getRuntime().run { totalMemory() - freeMemory() }
  }

  @Test fun hundredEpisodeSeries() {
    val documents = List(1_000) { show ->
      val versions = (1..100).map { version("The.Long.Show.$show.S01E$it.Episode.Name.1080p.WEB-DL.x264.mkv") }
      SearchDocument.of(title("The Long Show $show", Kind.SERIES, versions = versions))
    }
    val before = heap()
    val index = FuzzySearchIndex(documents)
    println("Fuzzy index, 100-episode series: about ${(heap() - before) / 1_000} bytes per title")
    assertEquals(1_000, documents.size)
    assertEquals(1_000, index.size)
  }

  @Test fun hundredThousandTitles() {
    val random = Random(1)
    val syllables = listOf("in", "ter", "stel", "lar", "ma", "tri", "ko", "ra", "shan", "dur", "bel", "ova", "nex", "qui", "pol", "ya")
    val vocabulary = List(20_000) { List(random.nextInt(1, 5)) { syllables[random.nextInt(syllables.size)] }.joinToString("") }
    fun word() = vocabulary[random.nextInt(vocabulary.size)]
    val documents = List(100_000) { number ->
      val name = if (number == 99_999) "Interstellar" else List(random.nextInt(1, 5)) { word() }.joinToString(" ")
      val year = 1950 + number % 75
      SearchDocument("movie|${name.lowercase()}|$year|$number", listOf(name, "$name $year", "${name.replace(' ', '.')}.$year.1080p.mkv"), name)
    }
    val before = heap()
    var start = System.nanoTime()
    val index = FuzzySearchIndex(documents)
    val build = (System.nanoTime() - start) / 1_000_000
    println("Fuzzy index 100k: build $build ms, about ${(heap() - before) / 100_000} bytes per title")
    assertEquals(100_000, documents.size) // keeps the input alive through the measurement
    val queries = listOf(
      "interstellar", "intersteller", "intrstellar", "inter", "stellar 1970", "matrikora", "shandur belova",
      "nexqui", "pol ya", "korashan", "movie 2024", "1080p", "terstel", "ovanex quipol", "mkv", "zzzzzz",
      "dur", "larma trikora", "interstellar 2024", "in ma",
    )
    repeat(3) { for (query in queries) index.search(query) }
    var total = 0L
    for (query in queries) {
      start = System.nanoTime()
      val page = index.search(query)
      val micros = (System.nanoTime() - start) / 1000
      total += micros
      println("Fuzzy query '%s': %.2f ms, %d matches".format(query, micros / 1000.0, page.total))
    }
    println("Fuzzy mean query: %.2f ms".format(total / 1000.0 / queries.size))
    assertTrue(index.search("intersteller").ids.any { it.startsWith("movie|interstellar|") })
  }
}
