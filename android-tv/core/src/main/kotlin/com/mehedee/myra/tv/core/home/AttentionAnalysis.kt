package com.mehedee.myra.tv.core.home

import com.mehedee.myra.tv.core.BestVersionPicker
import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.core.Title
import com.mehedee.myra.tv.core.Version

/** Why a title needs a decision, in the order of the page. */
enum class AttentionKind(val title: String) {
  UNMATCHED("Unmatched"),
  WRONG_MATCH("Wrong match"),
  MISSING_POSTER("Missing poster"),
  DUPLICATE("Duplicates");

  internal val bit = 1 shl ordinal
}

/** One title that needs a decision. Nothing here changes the library. */
data class AttentionItem(val titleId: String, val kind: AttentionKind, val name: String, val files: List<String>, val note: String)

/**
 * Finds titles that need a decision, with the rules of the Mac's `AttentionAnalysis`. A record keeps
 * only which kinds apply ([mask]); the words are made for the titles on screen.
 */
object AttentionAnalysis {
  /** The kinds that apply to [title], as bits; read them with [has]. */
  fun mask(title: Title): Int {
    var result = 0
    val metadata = title.metadata
    if (metadata == null) result = result or AttentionKind.UNMATCHED.bit
    else {
      val released = releaseYear(metadata.releaseDate)
      if (released != null && title.year != null && released != title.year) result = result or AttentionKind.WRONG_MATCH.bit
      if (metadata.posterUrl == null && title.posterUrl == null) result = result or AttentionKind.MISSING_POSTER.bit
    }
    if (hasDuplicates(title.versions)) result = result or AttentionKind.DUPLICATE.bit
    return result
  }

  fun has(mask: Int, kind: AttentionKind) = mask and kind.bit != 0

  /** The item of [kind]; null when it no longer applies to [title]. */
  fun item(title: Title, kind: AttentionKind): AttentionItem? {
    if (!has(mask(title), kind)) return null
    val note = when (kind) {
      AttentionKind.UNMATCHED ->
        if (title.year == null) "No year in the file name, so the title could not be matched."
        else "TMDB has no sure match for this name and year."
      AttentionKind.WRONG_MATCH ->
        "Matched to ${title.metadata!!.title} (${releaseYear(title.metadata.releaseDate)}), but the file says ${title.year}."
      AttentionKind.MISSING_POSTER -> "No poster is saved for this title."
      AttentionKind.DUPLICATE -> duplicateNote(title)
    }
    return AttentionItem(title.id, kind, title.displayName, title.versions.map { it.media.entry.name }, note)
  }

  fun releaseYear(date: String?): String? = date?.take(4)?.takeIf { it.length == 4 && it.toIntOrNull() != null }

  /** Two or more files for the same movie, or the same episode of a series. */
  fun hasDuplicates(versions: List<Version>): Boolean {
    val seen = HashSet<Pair<Int, Int>>()
    return versions.any { !seen.add((it.season ?: -1) to (it.episode ?: -1)) }
  }

  private fun duplicateNote(title: Title): String {
    val repeated = title.versions.groupBy { (it.season ?: -1) to (it.episode ?: -1) }.values.filter { it.size > 1 }
    if (title.kind == Kind.SERIES) {
      return "${repeated.size} ${if (repeated.size == 1) "episode is" else "episodes are"} saved more than once. No file is deleted."
    }
    val sizes = title.versions.map { version -> BestVersionPicker.height(version).let { if (it == 0) "untagged" else "${it}p" } }
    return "Saved ${sizes.size} times: ${sizes.joinToString(" and ")}. Choose the one to play first. No file is deleted."
  }
}
