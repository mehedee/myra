package com.mehedee.myra.tv.core

internal fun version(
  name: String,
  folder: String = "Movies",
  season: Int? = null,
  episode: Int? = null,
  size: Long? = null,
  seconds: Double = 0.0,
  duration: Double = 0.0,
  played: Long? = null,
): Version {
  val root = "http://library.test/"
  val url = MediaUrl.parse(root)!!.resolve("$folder/${name.replace(" ", "%20")}").toString()
  return Version(
    MediaFile("source", "Test", root, DirectoryEntry(name, url, EntryKind.FILE, size), "$folder/$name"),
    progressSeconds = seconds,
    duration = duration,
    lastPlayed = played,
    season = season,
    episode = episode,
  )
}
