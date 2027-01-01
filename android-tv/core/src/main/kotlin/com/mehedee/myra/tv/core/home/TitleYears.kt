package com.mehedee.myra.tv.core.home

import java.time.Year

/** Release years for display. A number such as 2049 in "Blade Runner 2049" is part of the name, not a year. */
object TitleYears {
  /** [year] when it is a four-digit year no later than next year, for films announced early. */
  fun valid(year: String?, now: Int = Year.now().value): String? =
    year?.takeIf { it.length == 4 && (it.toIntOrNull() ?: 0) in 1880..now + 1 }
}
