package com.mehedee.myra.tv.library

import com.mehedee.myra.tv.core.HomeCategoryPreferences
import com.mehedee.myra.tv.core.home.HomeFilters
import com.mehedee.myra.tv.ui.model.RowStyle
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/** Which titles Home showed last, so the next launch can draw it before the index exists. */
internal data class HomeSnapshot(
  val hero: String?,
  val eyebrow: String,
  val rows: List<Row>,
  /** [stamp] of the Home choices these rows follow. */
  val choices: String = "",
  /** The evening the hero was picked for. */
  val evening: String = "",
) {
  data class Row(
    val id: String, val title: String, val style: RowStyle, val ids: List<String>,
    /** Match and reason of the titles of a Discovery row. */
    val notes: Map<String, Pair<Int, String>> = emptyMap(),
    /** The categories of the Browse row and their sizes. [ids] holds the title that leads each. */
    val tiles: List<Pair<String, Int>> = emptyList(),
  )

  val titleIds: List<String> get() = (listOfNotNull(hero) + rows.flatMap { it.ids }).distinct()

  fun write(file: File) {
    val json = JSONObject().put("hero", hero).put("eyebrow", eyebrow).put("choices", choices).put("evening", evening).put("rows", JSONArray(rows.map {
      JSONObject().put("id", it.id).put("title", it.title).put("style", it.style.name).put("ids", JSONArray(it.ids))
        .put("notes", JSONObject().apply { it.notes.forEach { (id, note) -> put(id, JSONArray().put(note.first).put(note.second)) } })
        .put("tiles", JSONArray(it.tiles.map { (id, count) -> JSONArray().put(id).put(count) }))
    }))
    val temporary = File(file.path + ".tmp")
    temporary.writeText(json.toString())
    temporary.renameTo(file)
  }

  companion object {
    const val TONIGHT_ROW = "tonight"

    /** Changes when any Home choice does, also after an import. */
    fun stamp(preferences: HomeCategoryPreferences?, filters: HomeFilters = HomeFilters()): String {
      val value = preferences ?: HomeCategoryPreferences()
      return listOf(
        value.order.joinToString(), value.hidden.sorted().joinToString(), value.pinned.sorted().joinToString(),
        value.hiddenSections.orEmpty().sorted().joinToString(), value.sectionOrder.orEmpty().joinToString(),
        filters.hideBelow720p.toString(), filters.hideBefore2000.toString(), filters.favourites.sorted().joinToString(),
        // Home shows categories in place of server libraries. A snapshot saved before that is stale.
        "categories1",
      ).joinToString("|")
    }

    /** Null when there is no readable snapshot; it is only a cache. */
    fun read(file: File): HomeSnapshot? = runCatching {
      val json = JSONObject(file.readText())
      val rows = json.getJSONArray("rows")
      HomeSnapshot(
        json.optString("hero").ifEmpty { null },
        json.getString("eyebrow"),
        (0 until rows.length()).map { i ->
          val row = rows.getJSONObject(i)
          val ids = row.getJSONArray("ids")
          // Up to 0.5.0 mood chips stood where the Tonight line is now.
          if (row.getString("style") == "Moods") Row(TONIGHT_ROW, "Tonight", RowStyle.Tonight, emptyList())
          else Row(row.getString("id"), row.getString("title"), RowStyle.valueOf(row.getString("style")),
            (0 until ids.length()).map(ids::getString),
            row.optJSONObject("notes")?.let { notes ->
              notes.keys().asSequence().associateWith { notes.getJSONArray(it).let { note -> note.getInt(0) to note.getString(1) } }
            }.orEmpty(),
            row.optJSONArray("tiles")?.let { tiles ->
              (0 until tiles.length()).map { tiles.getJSONArray(it).let { tile -> tile.getString(0) to tile.getInt(1) } }
            }.orEmpty())
        },
        json.optString("choices"),
        json.optString("evening"),
      )
    }.getOrNull()
  }
}
