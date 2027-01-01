package com.mehedee.myra.tv.library

import androidx.paging.InvalidatingPagingSourceFactory
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.PagingSource
import androidx.paging.PagingState
import com.mehedee.myra.tv.core.EntertainmentPersonalData
import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.core.PlayerPersonalState
import com.mehedee.myra.tv.core.SeriesOutline
import com.mehedee.myra.tv.core.Title
import com.mehedee.myra.tv.data.MyraLibrary
import com.mehedee.myra.tv.data.SavedTrackChoice
import com.mehedee.myra.tv.data.TitleSummary
import com.mehedee.myra.tv.data.check.serverOf
import com.mehedee.myra.tv.data.library.TitleOrder
import com.mehedee.myra.tv.data.receive.PairedMac
import com.mehedee.myra.tv.data.receive.ReceiverState
import com.mehedee.myra.tv.data.receive.TvReceiver
import com.mehedee.myra.tv.player.PlayerEngine
import com.mehedee.myra.tv.player.PlayerPreferences
import com.mehedee.myra.tv.player.subtitles.SubtitleStyle
import com.mehedee.myra.tv.player.subtitles.SystemCaptions
import com.mehedee.myra.tv.player.tracks.Languages
import com.mehedee.myra.tv.player.tracks.PreferredLanguages
import com.mehedee.myra.tv.playback.Releases
import com.mehedee.myra.tv.playback.continueWith
import com.mehedee.myra.tv.ui.model.ChannelItem
import com.mehedee.myra.tv.ui.model.HomeFeed
import com.mehedee.myra.tv.ui.model.TitleCard
import com.mehedee.myra.tv.ui.model.TitleDetail
import com.mehedee.myra.tv.ui.model.SeasonInfo
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** What the screens do with the receiver. */
class Receiving(
  val state: StateFlow<ReceiverState>, val startPairing: () -> Unit, val stopPairing: () -> Unit,
  val forget: (PairedMac) -> Unit, val seen: () -> Unit,
) {
  constructor(receiver: TvReceiver) :
    this(receiver.state, receiver::startPairing, receiver::stopPairing, receiver::forget, receiver::transferSeen)
}

/** The library as the screens show it. Every list is read from disk when a page asks for it. */
class TvLibrary(
  val data: MyraLibrary,
  val receiving: Receiving,
  private val systemCaptions: () -> SystemCaptions? = { null },
  private val today: () -> String = { LocalDate.now().toString() },
) : PlaybackData {
  override val personal: Flow<EntertainmentPersonalData> get() = data.personalData

  private fun <T> watching(read: suspend () -> T): Flow<T> =
    data.changes.conflate().map { read() }.distinctUntilChanged().flowOn(Dispatchers.IO)

  private fun List<TitleSummary>.cards(personal: EntertainmentPersonalData) = map { card(it, personal) }

  fun home(): Flow<HomeFeed> = combine(watching {
    val personal = data.personalData.first()
    val watching = data.continueWatching(ROW).map { card(it.title, personal, it.resumeInfo()) }
    val saved = data.summaries(personal.watchlist.toList()).sortedByDescending { it.latestAdded }.take(ROW)
    HomeFeed(watching, emptyList(), saved.cards(personal), data.newest(ROW).cards(personal))
  }, channels()) { feed, channels -> feed.copy(channels = channels) }

  fun channels(): Flow<List<ChannelItem>> = combine(watching { data.channels() }, data.servers) { channels, servers ->
    val down = servers.filterNot { it.up }.mapTo(HashSet()) { it.server }
    channels.map { ChannelItem(it.id, it.name, it.titles, down = serverOf(it.root) in down) }
  }.distinctUntilChanged()

  /** One channel, [PAGE] titles at a time with at most three pages in memory. It is read again only while [visible]. */
  fun pages(channel: Long, order: TitleOrder, visible: Flow<Boolean>): Flow<PagingData<TitleCard>> = channelFlow {
    val sources = InvalidatingPagingSourceFactory { ChannelPages(channel, order) }
    launch {
      combine(data.store.state.map { it.generation }, data.personalData.map { it.watched to it.watchlist }, ::Pair)
        .distinctUntilChanged().drop(1).conflate().collect {
          visible.first { it }
          sources.invalidate()
        }
    }
    Pager(
      PagingConfig(PAGE, prefetchDistance = PAGE / 2, enablePlaceholders = false, initialLoadSize = PAGE, maxSize = 3 * PAGE),
      pagingSourceFactory = sources,
    ).flow.collect { send(it) }
  }

  private inner class ChannelPages(val channel: Long, val order: TitleOrder) : PagingSource<Int, TitleCard>() {
    private val generation = data.store.state.value.generation

    override fun getRefreshKey(state: PagingState<Int, TitleCard>): Int? =
      state.anchorPosition?.let(state::closestPageToPosition)?.let { it.prevKey?.plus(PAGE) ?: it.nextKey?.minus(PAGE) }

    override suspend fun load(params: LoadParams<Int>): LoadResult<Int, TitleCard> {
      val from = params.key ?: 0
      try {
        val titles = data.channelPage(channel, order, null, from, PAGE)
        // Pages of two different libraries could name a title twice, which a grid refuses.
        if (data.store.state.value.generation != generation) return LoadResult.Invalid()
        return LoadResult.Page(titles.cards(data.personalData.first()), (from - PAGE).takeIf { it >= 0 }, (from + PAGE).takeIf { titles.size == PAGE })
      } catch (error: android.database.SQLException) {
        return LoadResult.Error(error)
      }
    }
  }

  /** The newest titles while nothing is typed. */
  fun search(text: String): Flow<List<TitleCard>> = watching {
    (if (text.isBlank()) data.newest(ROW) else data.search(text)).cards(data.personalData.first())
  }

  fun detail(key: String): Flow<TitleDetail?> = watching { data.title(key)?.let { detail(it, data.personalData.first()) } }

  private suspend fun detail(title: Title, personal: EntertainmentPersonalData): TitleDetail? {
    val outline = if (title.kind == Kind.SERIES) SeriesOutline(title, today()) else null
    val next = outline?.continueWith()
    val started = (next?.versions ?: title.versions).filter { it.lastPlayed != null && Releases.resumable(it) }.maxByOrNull { it.lastPlayed!! }
    val summary = data.summaries(listOf(title.id)).firstOrNull() ?: return null
    val card = card(summary, personal, started?.resumeInfo(next), title.versions, outline?.seasons?.size)
    val channel = data.store.read { library ->
      library.foldersOf(title.id).firstOrNull()?.let { folder -> library.channels().firstOrNull { it.id == folder.channel } }
    }
    val seasons = outline?.allSeasons().orEmpty()
    return TitleDetail(
      card = card,
      description = summary.overview,
      genres = summary.genres,
      cast = title.metadata?.credits.orEmpty().filter { it.role != "Director" }.map { it.name }.take(4),
      channel = channel?.name,
      versions = if (outline == null) Releases.offered(title.versions, title.id, personal).map { it.info() } else emptyList(),
      more = if (outline != null || channel == null) emptyList()
      else data.channelPage(channel.id, TitleOrder.NEWEST, null, 0, MORE + 1).filter { it.id != title.id }.take(MORE).cards(personal),
      seasons = seasons.map { season -> SeasonInfo(season.number, season.entries.size, season.entries.count { it.isFinished }) },
      episodes = seasons.associate { season ->
        season.number to season.entries.map { entry ->
          entry.item(null, entry.played?.takeIf(Releases::resumable) ?: Releases.choose(entry.versions, title.id, personal))
        }
      },
      otherFiles = outline?.otherFiles.orEmpty().map { it.info().copy(label = it.media.entry.name) },
      nextEpisode = next?.item(null),
    )
  }

  /** Marks every release of one episode. */
  suspend fun setEpisodeWatched(key: String, episodeId: String, watched: Boolean) {
    val title = data.title(key) ?: return
    val entry = SeriesOutline(title, today()).allSeasons().flatMap { it.entries }.firstOrNull { it.id == episodeId } ?: return
    val files = if (watched) entry.versions.take(1) else entry.versions.filter { it.lastPlayed != null }
    files.forEach { data.setFileWatched(it.id, watched) }
  }

  // Playback

  override suspend fun title(titleId: String): Title? = data.title(titleId)
  override suspend fun recordPlayback(
    titleId: String, fileUrl: String, session: Long, ended: Boolean, next: (Pair<Double, Double>?) -> Pair<Double, Double>?,
  ) = data.recordPlayback(titleId, fileUrl, session, ended, next)
  override suspend fun continueClearedAt(titleId: String) = data.continueClearedAt(titleId)
  override suspend fun skipMarkers() = data.playerState().markers
  override suspend fun updatePlayerState(edit: (PlayerPersonalState) -> PlayerPersonalState) = data.updatePlayerState(edit)
  override suspend fun trackChoices(titleId: String) = data.trackChoices(titleId)
  override suspend fun saveTrackChoice(titleId: String, choice: SavedTrackChoice) = data.saveTrackChoice(titleId, choice)

  // Settings. English audio and English subtitles until the viewer says otherwise.

  private val style = MutableStateFlow<SubtitleStyle?>(null)
  private val preferred = MutableStateFlow<PreferredLanguages?>(null)
  /** Null until [loadPlayerSettings] read it. */
  val subtitleStyle: StateFlow<SubtitleStyle?> get() = style
  val languages: StateFlow<PreferredLanguages?> get() = preferred

  suspend fun loadPlayerSettings() {
    if (style.value == null) {
      val system = SubtitleStyle.fromSystem(systemCaptions())
      style.value = data.setting("player.subtitleStyle")?.let { SubtitleStyle.decode(it, system) } ?: system
    }
    if (preferred.value == null) preferred.value = PreferredLanguages(
      audio = (data.setting("player.audioLanguage") ?: Languages.ENGLISH).takeIf { it != NONE },
      subtitles = (data.setting("player.subtitleLanguage") ?: Languages.ENGLISH).takeIf { it != NONE },
    )
  }

  suspend fun saveSubtitleStyle(value: SubtitleStyle) {
    style.value = value
    data.setSetting("player.subtitleStyle", value.encode())
  }

  suspend fun saveLanguages(value: PreferredLanguages) {
    preferred.value = value
    data.setSetting("player.audioLanguage", value.audio ?: NONE)
    data.setSetting("player.subtitleLanguage", value.subtitles ?: NONE)
  }

  /** Opens a file that Myra cannot decode in VLC without asking. */
  suspend fun opensVlc(): Boolean = data.setting("player.autoSwitch") != "false"
  suspend fun setOpensVlc(on: Boolean) = data.setSetting("player.autoSwitch", on.toString())
  suspend fun autoplay(): Boolean = data.playerState().autoplay
  suspend fun setAutoplay(on: Boolean) = data.updatePlayerState { it.copy(autoplay = on) }

  suspend fun playerPreferences(): PlayerPreferences {
    loadPlayerSettings()
    val state = data.playerState()
    return PlayerPreferences(
      defaultEngine = PlayerEngine.MYRA,
      autoSwitchToVlc = opensVlc(),
      subtitleStyle = style.value ?: SubtitleStyle.DEFAULT,
      languages = preferred.value ?: PreferredLanguages(),
      autoplayNext = state.autoplay,
      autoSkip = state.automaticSkipping,
      speed = state.speed.coerceIn(.5f, 2f),
    )
  }

  companion object {
    private const val PAGE = 40
    private const val ROW = 20
    private const val MORE = 12
    private const val NONE = "none"
  }
}
