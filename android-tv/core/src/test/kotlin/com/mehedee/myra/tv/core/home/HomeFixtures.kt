package com.mehedee.myra.tv.core.home

import com.mehedee.myra.tv.core.DirectoryEntry
import com.mehedee.myra.tv.core.EntryKind
import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.core.MediaFile
import com.mehedee.myra.tv.core.Metadata
import com.mehedee.myra.tv.core.Title
import com.mehedee.myra.tv.core.Version

fun version(
  path: String,
  source: String = "Library",
  discovered: Long = 0,
  progress: Double = 0.0,
  duration: Double = 0.0,
  played: Long? = null,
  season: Int? = null,
  episode: Int? = null,
) = Version(
  MediaFile(
    "s", source, "http://library.test/",
    DirectoryEntry(path.substringAfterLast('/'), "http://library.test/$path", EntryKind.FILE),
    path,
  ),
  discovered, progress, duration, played, season, episode,
)

fun title(
  name: String,
  kind: Kind = Kind.MOVIE,
  folder: String? = null,
  file: String? = null,
  metadata: Metadata? = null,
  source: String = "Library",
  year: String? = null,
  id: String = "${kind.id}|$name",
  versions: List<Version>? = null,
): Title {
  val fileName = file ?: "$name.mkv"
  return Title(
    id, name, year, kind,
    versions ?: listOf(version(folder?.let { "$it/$fileName" } ?: fileName, source)),
    metadata,
  )
}

fun metadata(
  name: String,
  language: String = "en",
  genres: List<String> = emptyList(),
  rating: Double = 7.0,
  votes: Int = 100,
  runtime: Int? = null,
  overview: String = "",
  release: String? = null,
  poster: String? = null,
) = Metadata(1, name, overview, poster, rating, votes, release, genres, language, runtime)
