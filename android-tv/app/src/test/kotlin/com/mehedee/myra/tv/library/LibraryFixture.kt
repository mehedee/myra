package com.mehedee.myra.tv.library

import androidx.room.withTransaction
import com.mehedee.myra.tv.core.EntertainmentGrouping
import com.mehedee.myra.tv.data.db.FileEntity
import com.mehedee.myra.tv.data.db.HistoryEntity
import com.mehedee.myra.tv.data.db.MetadataEntity
import com.mehedee.myra.tv.data.db.MyraDatabase
import com.mehedee.myra.tv.data.db.SourceEntity
import com.mehedee.myra.tv.data.db.TitleEntity
import kotlin.random.Random

/**
 * A synthetic library the size of a real one: about 30,000 files in 12 HTTP sources that group into
 * 17,000 titles, with TMDB details (cast, episodes, season counts) on about half of them.
 */
internal object LibraryFixture {
  private val first = listOf(
    "Long", "Quiet", "Silent", "Broken", "Golden", "Last", "Midnight", "Hidden", "Burning", "Frozen",
    "Lost", "Dark", "Crimson", "Electric", "Wild", "Secret", "Final", "Distant", "Rising", "Falling",
  )
  private val second = listOf(
    "Harbour", "Garden", "Empire", "River", "Mirror", "Kingdom", "Station", "Summer", "Road", "City",
    "Letter", "Island", "Promise", "Shadow", "Game", "Voyage", "Echo", "Horizon", "Winter", "Door",
  )
  private val genres = listOf("Drama", "Comedy", "Action", "Thriller", "Science Fiction", "Romance", "Crime", "Family")
  private val roots = listOf("English Movies", "Hindi Movies", "Bangla Movies", "Animation", "TV Series", "Anime", "K-Drama")

  private fun name(i: Int, random: Random) =
    "The ${first[i % first.size]} ${second[(i / first.size) % second.size]} ${i / (first.size * second.size) + 1}"

  /** Seeds [db]; returns the number of titles. */
  suspend fun seed(db: MyraDatabase, titles: Int = 17_000, seed: Int = 7): Int {
    val random = Random(seed)
    val sources = (0 until 12).map { i ->
      SourceEntity("source-$i", "Source $i", "http://nas$i.invalid/media/", i, library = roots[i % roots.size])
    }
    val files = ArrayList<FileEntity>()
    val rows = LinkedHashMap<String, TitleEntity>()
    val series = ArrayList<String>()
    val movies = ArrayList<String>()
    var added = 1_700_000_000_000L
    for (i in 0 until titles) {
      val source = sources[i % sources.size]
      val title = name(i, random)
      val isSeries = i % 4 == 0
      val year = 1980 + random.nextInt(45)
      val episodes = if (isSeries) 2 + random.nextInt(4) else 1 + (if (random.nextInt(25) == 0) 1 else 0)
      for (e in 1..episodes) {
        val path = if (isSeries) "TV Series/$title ($year)/Season 1/$title.S01E${"%02d".format(e)}.1080p.WEB-DL.x264-GRP.mkv"
        else "${roots[i % 3]}/$year/$title.$year.${if (e == 1) "1080p.BluRay" else "720p.WEBRip"}.x264-GRP.mkv"
        val url = source.url + path.replace(" ", "%20")
        val placement = EntertainmentGrouping.placement(path.substringAfterLast('/'), url)
        rows.getOrPut(placement.key) {
          TitleEntity(
            placement.key, placement.name, placement.year, placement.kind.id,
            EntertainmentGrouping.sortKey(placement.name), 0,
          ).also { (if (isSeries) series else movies).add(it.id) }
        }
        files.add(
          FileEntity(
            url, source.id, placement.key, path.substringAfterLast('/'), path, url.substringBeforeLast('/') + "/",
            if (random.nextInt(3) == 0) "$url.jpg" else null, placement.season, placement.episode,
            2_400_000_000, added, added++, 1,
          )
        )
      }
    }
    db.withTransaction {
      sources.forEach { db.sources().insert(it) }
      files.chunked(500).forEach { db.files().put(it) }
      rows.values.chunked(500).forEach { db.titles().insertNew(it) }
      for (chunk in rows.keys.chunked(500)) db.titles().refreshAdded(chunk)
      val ids = rows.keys.toList()
      for ((n, id) in ids.withIndex()) {
        if (n % 2 == 0) db.metadata().put(metadata(id, n, rows.getValue(id).kind == "series", random))
      }
      db.history().put(
        ids.take(300).mapIndexed { n, id ->
          val file = files.first { it.titleId == id }
          HistoryEntity(file.url, 600.0 + n, 7_200.0, 1_700_100_000_000L + n)
        }
      )
    }
    return rows.size
  }

  private fun metadata(id: String, n: Int, series: Boolean, random: Random): MetadataEntity {
    val picked = (0 until 3).map { genres[random.nextInt(genres.size)] }.distinct()
    val cast = (0 until 15).joinToString(",", "[", "]") {
      """{"name":"${first[random.nextInt(20)]} ${second[random.nextInt(20)]}","role":"Character number $it"}"""
    }
    val episodes = if (series) (1..20).joinToString(",", "{", "}") {
      """"1|$it":{"name":"Episode $it of the long story","minutes":42,"still":"/still$it.jpg","airDate":"2020-01-${"%02d".format(it)}"}"""
    } else null
    return MetadataEntity(
      titleId = id, providerId = 1000 + n, title = "Display $id".take(40),
      overview = "A long overview of the story, which runs to several sentences about a quiet harbour, " +
        "a hidden past and a family that must choose between love and duty before the final winter. " +
        "It has a villain, a journey and a surprising end that nobody saw coming. ".repeat(2),
      posterPath = "/poster$n.jpg", backdropPath = "/backdrop$n.jpg", rating = 5.0 + random.nextDouble() * 4,
      voteCount = random.nextInt(5_000), releaseDate = "20${10 + n % 15}-05-01",
      genres = picked.joinToString(",", "[", "]") { "\"$it\"" }, language = "en", runtimeMinutes = 95 + n % 40,
      cast = cast, trailerUrl = "https://www.youtube.com/watch?v=abcdefghijk",
      seasonCounts = if (series) """{"1":20}""" else null, episodes = episodes,
      episodeReleaseDates = if (series) (1..20).joinToString(",", "{", "}") { """"1|$it":"2020-01-${"%02d".format(it)}"""" } else null,
      cacheKey = "tmdb|$id", fetchedAt = 1_700_000_000_000L,
    )
  }
}
