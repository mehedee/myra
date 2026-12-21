package com.mehedee.myra.tv.core.recommend

import com.mehedee.myra.tv.core.home.IdSet
import com.mehedee.myra.tv.core.home.TitleRecord

/** The most similar positive title; null when nothing is similar at all. */
internal data class Closest(val title: TitleRecord?, val similarity: Double)

/**
 * Finds the most similar of [positives] (in id order) without comparing with each of them. The
 * postings of the candidate's keywords, actors and directors give the shared counts of the positives
 * that have any, in one pass. Every other one is as similar as its genres alone, and positives with
 * the same genres are equal there, so one of them stands for all. Not thread-safe.
 */
internal class SimilarityIndex(private val positives: List<TitleRecord>, private val checkCancelled: () -> Unit) {
  private val keywords: Map<Int, IntArray>
  private val cast: Map<Int, IntArray>
  private val directors: Map<Int, IntArray>
  /** By the TMDB id that a positive recommends. */
  private val related: Map<Int, IntArray>
  /** The first two positives of each genre set: the second stands in when the first is the candidate. */
  private val genreSets = HashMap<Set<String>, MutableList<Int>>()

  /** Of the current pass, for the positives in [touched] only. */
  private val seen = IntArray(positives.size)
  private val sharedKeywords = IntArray(positives.size)
  private val sharedCast = IntArray(positives.size)
  private val sharedDirectors = IntArray(positives.size)
  private val recommends = BooleanArray(positives.size)
  private val touched = IntArray(positives.size)
  private var touchedCount = 0
  private var pass = 0
  private var steps = 0

  init {
    val byKeyword = HashMap<Int, MutableList<Int>>()
    val byActor = HashMap<Int, MutableList<Int>>()
    val byDirector = HashMap<Int, MutableList<Int>>()
    val byRelated = HashMap<Int, MutableList<Int>>()
    positives.forEachIndexed { position, record ->
      checkCancelled()
      fun add(map: HashMap<Int, MutableList<Int>>, ids: IdSet) {
        for (i in 0 until ids.size) map.getOrPut(ids[i]) { ArrayList() }.add(position)
      }
      add(byKeyword, record.facts.keywords)
      add(byActor, record.facts.cast)
      add(byDirector, record.facts.directors)
      add(byRelated, record.facts.related)
      if (record.genres.isNotEmpty()) {
        val same = genreSets.getOrPut(record.genres.toHashSet()) { ArrayList(2) }
        if (same.size < 2) same.add(position)
      }
    }
    fun packed(map: Map<Int, List<Int>>) = map.mapValues { it.value.toIntArray() }
    keywords = packed(byKeyword)
    cast = packed(byActor)
    directors = packed(byDirector)
    related = packed(byRelated)
  }

  private fun touch(position: Int) {
    // One title's postings can be long, so cancellation is looked for inside them.
    if (++steps and CHECK_EVERY == 0) checkCancelled()
    if (seen[position] == pass) return
    seen[position] = pass
    sharedKeywords[position] = 0
    sharedCast[position] = 0
    sharedDirectors[position] = 0
    recommends[position] = false
    touched[touchedCount++] = position
  }

  private fun count(map: Map<Int, IntArray>, ids: IdSet, shared: IntArray) {
    for (i in 0 until ids.size) {
      for (position in map[ids[i]] ?: continue) {
        touch(position)
        shared[position]++
      }
    }
  }

  fun closest(candidate: TitleRecord): Closest {
    pass++
    touchedCount = 0
    count(keywords, candidate.facts.keywords, sharedKeywords)
    count(cast, candidate.facts.cast, sharedCast)
    count(directors, candidate.facts.directors, sharedDirectors)
    related[candidate.providerId]?.forEach {
      touch(it)
      recommends[it] = true
    }
    var best = -1
    var score = 0.0
    fun consider(position: Int, keywords: Int, cast: Int, directors: Int, recommended: Boolean) {
      val positive = positives[position]
      if (positive.id == candidate.id) return
      val similar = Discovery.similarity(positive, candidate, keywords, cast, directors, recommended)
      if (similar > score || similar == score && best >= 0 && position < best) {
        best = position
        score = similar
      }
    }
    for (i in 0 until touchedCount) {
      if (i and CHECK_EVERY == CHECK_EVERY) checkCancelled()
      val position = touched[i]
      consider(position, sharedKeywords[position], sharedCast[position], sharedDirectors[position], recommends[position])
    }
    for ((genres, same) in genreSets) {
      if (candidate.genres.none { it in genres }) continue
      val position = if (positives[same[0]].id == candidate.id && same.size > 1) same[1] else same[0]
      if (seen[position] != pass) consider(position, 0, 0, 0, false)
    }
    return Closest(positives.getOrNull(best), score)
  }

  private companion object {
    /** A mask: every 1024th step. */
    const val CHECK_EVERY = 1023
  }
}
