package com.mehedee.myra.tv.library

import com.mehedee.myra.tv.ui.model.BrowseFilter
import com.mehedee.myra.tv.ui.model.LibraryUiSource
import com.mehedee.myra.tv.ui.model.TitleKind
import kotlinx.coroutines.flow.map

/** The counts of a grid page alone. */
internal fun LibraryUiSource.browseOptions(kind: TitleKind, filter: BrowseFilter) = browsePage(kind, filter).map { it.options }
