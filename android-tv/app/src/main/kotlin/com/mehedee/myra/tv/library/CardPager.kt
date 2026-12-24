@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.mehedee.myra.tv.library

import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.PagingSource
import androidx.paging.PagingState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest

/** Pages over a list of ids that is already in memory; [load] reads what one page shows. */
internal fun <T : Any> pagedIds(ids: List<String>, page: Int = 24, load: suspend (List<String>) -> List<T>): Flow<PagingData<T>> =
  Pager(PagingConfig(pageSize = page, initialLoadSize = page * 2, enablePlaceholders = false, maxSize = page * 6)) {
    object : PagingSource<Int, T>() {
      override fun getRefreshKey(state: PagingState<Int, T>) = state.anchorPosition
      override suspend fun load(params: LoadParams<Int>): LoadResult<Int, T> {
        val offset = (params.key ?: 0).coerceIn(0, ids.size)
        val start = if (params is LoadParams.Prepend) (offset - params.loadSize).coerceAtLeast(0) else offset
        val end = if (params is LoadParams.Prepend) offset else (start + params.loadSize).coerceAtMost(ids.size)
        return try {
          LoadResult.Page(load(ids.subList(start, end)), start.takeIf { it > 0 }, end.takeIf { it < ids.size })
        } catch (error: CancellationException) {
          throw error
        } catch (error: Exception) {
          LoadResult.Error(error)
        }
      }
    }
  }.flow

/** Runs this flow only while [visible], so that a page under another one costs nothing. It starts again after. */
internal fun <T> Flow<T>.whileVisible(visible: Flow<Boolean>): Flow<T> =
  visible.distinctUntilChanged().flatMapLatest { if (it) this else emptyFlow() }
