package com.mehedee.myra.tv.ui.model

import com.mehedee.myra.tv.core.home.HomeCategoryKind

/** What the category holds, in one plain sentence. How a title joins it is [HomeCategoryKind.rule]. */
val HomeCategoryKind.about: String get() = when (this) {
  HomeCategoryKind.ENGLISH_MOVIES -> "Films in English."
  HomeCategoryKind.HINDI_MOVIES -> "Films in Hindi."
  HomeCategoryKind.ANIME -> "Japanese animation, films and series."
  HomeCategoryKind.OTHER_LANGUAGES -> "Films in every other language."
  HomeCategoryKind.TV_SERIES -> "Series of every kind."
  HomeCategoryKind.KOREAN_SERIES -> "Series from Korea."
  HomeCategoryKind.DOCUMENTARIES -> "True stories, films and series."
  HomeCategoryKind.KIDS_AND_FAMILY -> "For watching together with children."
}
