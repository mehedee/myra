package com.mehedee.myra.tv.core.home

import com.mehedee.myra.tv.core.Kind
import java.io.DataInput
import java.io.DataOutput

/**
 * Writes [TitleRecord]s compactly. Each distinct text is written once, in full, where it first
 * appears and as a small number after that, so a reader holds one string for every repeat. Only
 * [RecordReader] reads what this writes. Change both with the record; a saved catalogue is tied to the app
 * version, so an older file is never read by a newer codec.
 */
class RecordWriter(private val out: DataOutput) {
  private val texts = HashMap<String, Int>()

  fun int(value: Int) {
    var rest = value.toLong() and 0xFFFFFFFFL
    while (rest >= 0x80) {
      out.writeByte(((rest and 0x7F) or 0x80).toInt())
      rest = rest shr 7
    }
    out.writeByte(rest.toInt())
  }

  fun long(value: Long) = out.writeLong(value)

  fun bool(value: Boolean) = out.writeBoolean(value)

  fun double(value: Double) = out.writeDouble(value)

  /** Zero means a new text, which follows; any other number points at an earlier one. */
  fun text(value: String) {
    val known = texts[value]
    if (known != null) {
      int(known + 1)
      return
    }
    texts[value] = texts.size
    int(0)
    val bytes = value.toByteArray(Charsets.UTF_8)
    int(bytes.size)
    out.write(bytes)
  }

  fun nullableText(value: String?) {
    bool(value != null)
    if (value != null) text(value)
  }

  fun nullableInt(value: Int?) {
    bool(value != null)
    if (value != null) int(value)
  }

  fun nullableLong(value: Long?) {
    bool(value != null)
    if (value != null) long(value)
  }

  fun nullableDouble(value: Double?) {
    bool(value != null)
    if (value != null) double(value)
  }

  fun texts(values: Collection<String>) {
    int(values.size)
    for (value in values) text(value)
  }

  fun record(r: TitleRecord) {
    text(r.id)
    text(r.kind.name)
    text(r.displayName)
    val traits = r.traits
    texts(traits.genres)
    nullableText(traits.language)
    texts(traits.years)
    texts(traits.qualities)
    texts(traits.sources)
    double(traits.rating)
    text(traits.searchText)
    folder(traits.folder)
    nullableText(r.categories.primary?.name)
    nullableText(r.categories.primarySource?.name)
    texts(r.categories.genreShelves.map { it.name })
    texts(r.genres)
    nullableText(r.metadataLanguage)
    nullableDouble(r.metadataRating)
    int(r.voteCount)
    int(r.moodKeywords)
    bool(r.hasPoster)
    nullableText(r.latestReleaseDate)
    long(r.latestDiscovered)
    nullableInt(r.runtimeMinutes)
    nullableInt(r.minutesNeeded)
    nullableLong(r.lastPlayed)
    nullableLong(r.resumePlayed)
    texts(r.libraries)
    int(r.height)
    bool(r.hasBackdrop)
    long(r.firstDiscovered)
    int(r.providerId)
    bool(r.isOnly3D)
    texts(r.languages.audio)
    texts(r.languages.subtitles)
    bool(r.languages.multiUnnamed)
    texts(r.genreNames)
    nullableText(r.releaseDate)
    nullableInt(r.metadataRuntime)
    ids(r.facts.keywords)
    ids(r.facts.cast)
    ids(r.facts.directors)
    ids(r.facts.related)
    nullableLong(r.playedAt)
    bool(r.completed)
    texts(r.resolutions)
    int(r.attention)
  }

  private fun ids(ids: IdSet) {
    int(ids.size)
    for (i in 0 until ids.size) int(ids[i])
  }

  private fun folder(folder: FolderFacts) {
    texts(folder.genres)
    nullableText(folder.language)
    nullableText(folder.year)
    bool(folder.isAnime)
  }
}

/** Reads what [RecordWriter] wrote. Equal lists and folder facts come back as one shared object. */
class RecordReader(private val input: DataInput) {
  private val texts = ArrayList<String>()
  private val lists = HashMap<List<String>, List<String>>()
  private val folders = HashMap<FolderFacts, FolderFacts>()
  private val categories = HashMap<HomeCategoryAssignment, HomeCategoryAssignment>()
  private val kinds = Kind.entries.associateBy { it.name }
  private val categoryKinds = HomeCategoryKind.entries.associateBy { it.name }
  private val sources = HomeCategorySource.entries.associateBy { it.name }

  fun int(): Int {
    var result = 0L
    var shift = 0
    while (true) {
      val next = input.readUnsignedByte()
      result = result or ((next and 0x7F).toLong() shl shift)
      if (next < 0x80) break
      shift += 7
      if (shift > 28) throw java.io.IOException("Bad number")
    }
    return result.toInt()
  }

  fun long(): Long = input.readLong()
  fun bool(): Boolean = input.readBoolean()
  fun double(): Double = input.readDouble()

  fun text(): String {
    val at = int()
    if (at > 0) return texts.getOrNull(at - 1) ?: throw java.io.IOException("Bad text reference")
    val size = int()
    if (size < 0 || size > MAXIMUM_TEXT) throw java.io.IOException("Bad text size")
    val bytes = ByteArray(size)
    input.readFully(bytes)
    return String(bytes, Charsets.UTF_8).also(texts::add)
  }

  fun nullableText(): String? = if (bool()) text() else null
  fun nullableInt(): Int? = if (bool()) int() else null
  fun nullableLong(): Long? = if (bool()) long() else null
  fun nullableDouble(): Double? = if (bool()) double() else null

  fun texts(): List<String> {
    val size = int()
    if (size < 0 || size > MAXIMUM_LIST) throw java.io.IOException("Bad list size")
    if (size == 0) return emptyList()
    val list = ArrayList<String>(size)
    repeat(size) { list.add(text()) }
    return lists.getOrPut(list) { list }
  }

  fun record(): TitleRecord {
    val id = text()
    val kind = kinds[text()] ?: throw java.io.IOException("Unknown kind")
    val displayName = text()
    val genres = texts()
    val language = nullableText()
    val years = texts()
    val qualities = texts()
    val sources = texts()
    val rating = double()
    val searchText = text()
    val folder = folder()
    val primary = nullableText()?.let { categoryKinds[it] ?: throw java.io.IOException("Unknown category") }
    val primarySource = nullableText()?.let { this.sources[it] ?: throw java.io.IOException("Unknown source") }
    val shelves = LinkedHashSet<HomeCategoryKind>()
    for (name in texts()) shelves.add(categoryKinds[name] ?: throw java.io.IOException("Unknown shelf"))
    val assignment = HomeCategoryAssignment(primary, primarySource, shelves).let { categories.getOrPut(it) { it } }
    return TitleRecord(
      id = id,
      kind = kind,
      displayName = displayName,
      traits = TitleTraits(genres, language, years, qualities, sources, rating, searchText, folder),
      categories = assignment,
      genres = texts(),
      metadataLanguage = nullableText(),
      metadataRating = nullableDouble(),
      voteCount = int(),
      moodKeywords = int(),
      hasPoster = bool(),
      latestReleaseDate = nullableText(),
      latestDiscovered = long(),
      runtimeMinutes = nullableInt(),
      minutesNeeded = nullableInt(),
      lastPlayed = nullableLong(),
      resumePlayed = nullableLong(),
      libraries = texts(),
      height = int(),
      hasBackdrop = bool(),
      firstDiscovered = long(),
      providerId = int(),
      isOnly3D = bool(),
      languages = AudioLanguages(texts(), texts(), bool()),
      genreNames = texts(),
      releaseDate = nullableText(),
      metadataRuntime = nullableInt(),
      facts = DiscoveryFacts(ids(), ids(), ids(), ids()).let {
        if (it == DiscoveryFacts.NONE) DiscoveryFacts.NONE else it
      },
      playedAt = nullableLong(),
      completed = bool(),
      resolutions = texts(),
      attention = int(),
    )
  }

  private fun ids(): IdSet {
    val size = int()
    if (size < 0 || size > MAXIMUM_LIST) throw java.io.IOException("Bad list size")
    if (size == 0) return IdSet.EMPTY
    return IdSet.of(List(size) { int() })
  }

  private fun folder(): FolderFacts {
    val value = FolderFacts(texts(), nullableText(), nullableText(), bool())
    return folders.getOrPut(value) { value }
  }

  private companion object {
    const val MAXIMUM_TEXT = 1 shl 24
    const val MAXIMUM_LIST = 1 shl 20
  }
}

object RecordCodec {
  /** Counts the fields of [TitleRecord] the codec carries; a test fails when the record grows. */
  const val FIELDS = 32
}
