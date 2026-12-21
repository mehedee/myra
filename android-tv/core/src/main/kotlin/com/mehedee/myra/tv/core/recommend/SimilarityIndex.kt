package com.mehedee.myra.tv.core.recommend

import com.mehedee.myra.tv.core.home.IdSet
import com.mehedee.myra.tv.core.home.TitleRecord

/** The most similar positive title; null when nothing is similar at all. */
internal data class Closest(val title: TitleRecord?, val similarity: Double)

/**
 * Finds the most similar of [positives] (in id order) without comparing with each of them. Only a
 * positive that shares a keyword, an actor or a director, or that TMDB relates to the candidate,
 * is compared in full. Every other one is as similar as its genres alone, and positives with the
 * same genres are equal there, so one of them stands for all. Not thread-safe.
 */
internal class SimilarityIndex(private val positives: List<TitleRecord>, private val checkCancelled: () -> Unit) {
  private val keywords = HashMap<Int, MutableList<Int>>()
  private val cast = HashMap<Int, MutableList<Int>>()
  private val directors = HashMap<Int, MutableList<Int>>()
  /** By the TMDB id that a positive recommends. */
  private val related = HashMap<Int, MutableList<Int>>()
  /** The first two positives of each genre set: the second stands in when the first is the candidate. */
  private val genreSets = HashMap<Set<String>, MutableList<Int>>()
  private val compared = IntArray(positives.size)
  private var pass = 0

  init {
    positives.forEachIndexed { position, record ->
      checkCancelled()
      fun add(map: HashMap<Int, MutableList<Int>>, ids: IdSet) {
        for (i in 0 until ids.size) map.getOrPut(ids[i]) { ArrayList() }.add(position)
      }
      add(keywords, record.facts.keywords)
      add(cast, record.facts.cast)
      add(directors, record.facts.directors)
      add(related, record.facts.related)
      if (record.genres.isNotEmpty()) {
        val same = genreSets.getOrPut(record.genres.toHashSet()) { ArrayList(2) }
        if (same.size < 2) same.add(position)
      }
    }
  }

  fun closest(candidate: TitleRecord): Closest {
    pass++
    var best = -1
    var score = 0.0
    fun consider(position: Int) {
      if (compared[position] == pass) return
      compared[position] = pass
      val positive = positives[position]
      if (positive.id == candidate.id) return
      val similar = Discovery.similarity(positive, candidate)
      if (similar > score || similar == score && best >= 0 && position < best) {
        best = position
        score = similar
      }
    }
    fun compare(map: HashMap<Int, MutableList<Int>>, ids: IdSet) {
      for (i in 0 until ids.size) map[ids[i]]?.forEach(::consider)
    }
    compare(keywords, candidate.facts.keywords)
    compare(cast, candidate.facts.cast)
    compare(directors, candidate.facts.directors)
    if (candidate.providerId > 0) related[candidate.providerId]?.forEach(::consider)
    for ((genres, same) in genreSets) {
      if (candidate.genres.none { it in genres }) continue
      consider(if (positives[same[0]].id == candidate.id && same.size > 1) same[1] else same[0])
    }
    return Closest(positives.getOrNull(best), score)
  }
}
