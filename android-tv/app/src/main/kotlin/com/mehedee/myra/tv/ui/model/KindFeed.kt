package com.mehedee.myra.tv.ui.model

import androidx.compose.runtime.Immutable

/**
 * The Movies or Series page. [picks] are the suggestions of the hero, the best first, each with its match and
 * reason. Both are empty when the library has no title of that kind.
 */
@Immutable
data class KindFeed(val picks: List<TitleCard>, val rows: List<HomeRow>)
