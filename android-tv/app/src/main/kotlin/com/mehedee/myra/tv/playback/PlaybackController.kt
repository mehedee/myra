package com.mehedee.myra.tv.playback

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.SavedStateHandle
import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.core.MarkerKeys
import com.mehedee.myra.tv.core.SeriesOutline
import com.mehedee.myra.tv.core.SkipMarkers
import com.mehedee.myra.tv.core.SkipRange
import com.mehedee.myra.tv.data.PlaybackGate
import com.mehedee.myra.tv.library.PlaybackData
import com.mehedee.myra.tv.player.ExternalPlayer
import com.mehedee.myra.tv.player.MarkerEdit
import com.mehedee.myra.tv.player.PlaybackRequest
import com.mehedee.myra.tv.player.PlaybackResult
import com.mehedee.myra.tv.player.PlayerEngine
import com.mehedee.myra.tv.player.PlayerPreferences
import com.mehedee.myra.tv.player.PlayerProgress
import com.mehedee.myra.tv.player.PlayerScreen
import com.mehedee.myra.tv.player.VersionOption
import com.mehedee.myra.tv.player.subtitles.SubtitleStyle
import com.mehedee.myra.tv.player.tracks.PreferredLanguages
import com.mehedee.myra.tv.player.tracks.TrackChoices
import com.mehedee.myra.tv.player.viewing.ViewingSession
import com.mehedee.myra.tv.player.vlc.VlcResults
import com.mehedee.myra.tv.player.vlc.isVlcInstalled
import com.mehedee.myra.tv.ui.model.TitleKind
import com.mehedee.myra.tv.ui.shell.PlaybackHost
import com.mehedee.myra.tv.ui.shell.TitleLink
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

internal data class PlayerSession(
  val id: Int,
  val titleId: String,
  val request: PlaybackRequest,
  val preferences: PlayerPreferences,
  val quality: String? = null,
  /** Later sessions have larger stamps, also after a restart. */
  val stamp: Long = 0,
  /** The sleep timer, the "Still watching?" prompt, the remembered picks and the subtitle style. */
  val viewing: ViewingSession = ViewingSession(),
) {
  val progress = PlayerProgress()
}

/**
 * Owns what is playing. The item is kept in [state], so a result from VLC still has a screen to
 * arrive at when Android stopped Myra while VLC played.
 */
internal class PlaybackController(
  /** Null in demo mode, which has no files. */
  private val data: PlaybackData?,
  private val recorder: PlaybackRecorder?,
  private val watchNext: WatchNextSink?,
  private val preferences: suspend () -> PlayerPreferences,
  private val scope: CoroutineScope,
  private val state: SavedStateHandle,
  private val message: (String) -> Unit,
  private val today: () -> String = { LocalDate.now().toString() },
  private val vlcStore: PendingVlcStore = MemoryVlcStore(),
  private val clock: () -> Long = System::currentTimeMillis,
  /** Background work waits while the Myra player or VLC plays. */
  private val gate: PlaybackGate = PlaybackGate(),
  /** Saves a subtitle style that the user changed in the player. */
  private val saveSubtitleStyle: suspend (SubtitleStyle) -> Unit = {},
  /** Saves the "Prefer English audio" switch from the player's Audio menu. */
  private val saveLanguages: suspend (PreferredLanguages) -> Unit = {},
  private val vlcWatch: VlcWatch = VlcWatch.None,
  /** SystemClock.elapsedRealtime: the clock of VLC's media session. */
  private val elapsed: () -> Long = { android.os.SystemClock.elapsedRealtime() },
) : PlaybackHost {
  var session by mutableStateOf<PlayerSession?>(null)
    private set
  private var restoring by mutableStateOf(false)
  override var titleRequest by mutableStateOf<TitleLink?>(null)
    private set
  override val active: Boolean get() = session != null || restoring
  private var pending: Job? = null
  private var counter = state.get<Int>(ID) ?: 0
  private var lastStamp = 0L
  /** Set when Myra left the screen after VLC started. A Myra that was started again has left already. */
  private var leftForVlc = vlcStore.peek() != null
  /** A finish waits for its save: another resume must not apply the same run twice at once. */
  private var finishing = false

  init {
    val titleId = state.get<String>(TITLE)
    val url = state.get<String>(URL)
    val launchedVlc = vlcStore.peek()?.session
    if (launchedVlc != null && launchedVlc == state.get<Long>(STAMP)) {
      // VLC's result is on its way and ends this playback; a restored player would compete with it.
      forget()
    } else if (titleId != null && url != null) {
      restoring = true
      start(
        titleId, url, state.get<Boolean>(VLC) == true, state.get<Long>(POSITION), state.get<String>(QUALITY),
        restoredId = counter,
      )
    }
  }

  fun play(titleId: String, versionId: String?, vlc: Boolean = false) = start(titleId, versionId, vlc)

  private fun start(
    titleId: String,
    versionId: String?,
    vlc: Boolean?,
    positionMs: Long? = null,
    quality: String? = null,
    restoredId: Int? = null,
    unknownFileResumes: Boolean = false,
  ) {
    val data = data ?: return message("Sample titles cannot be played.")
    // The running player's position must be saved before the next start position is read.
    session?.let { current -> current.progress.latest()?.let { onResult(current, it) } }
    pending?.cancel()
    pending = scope.launch {
      try {
        // The position to resume from may still be on its way to the database.
        recorder?.flush()
        val title = data.title(titleId)
        if (title == null) {
          watchNext?.remove(titleId)
          fail("This title is no longer in the library.")
          return@launch
        }
        val file = versionId?.takeIf { id -> !unknownFileResumes || title.versions.any { it.id == id } }
        var player = preferences()
        if (vlc == true) player = player.copy(defaultEngine = PlayerEngine.VLC)
        // A version chosen inside the Myra player stays in it.
        if (vlc == null) player = player.copy(defaultEngine = PlayerEngine.MYRA)
        val request = PlaybackPlanner(
          title, data.personal.first(), data.skipMarkers(), today(), quality, player.languages.subtitles,
        ).plan(file, positionMs)
        if (request == null) {
          fail("This file is no longer in the library.")
          return@launch
        }
        val viewing = viewingFor(titleId, player, data)
        val id = restoredId ?: ++counter
        lastStamp = maxOf(clock(), lastStamp + 1)
        state[STAMP] = lastStamp
        state[ID] = id
        state[TITLE] = titleId
        state[URL] = request.url
        state[VLC] = player.defaultEngine == PlayerEngine.VLC
        state[POSITION] = positionMs
        state[QUALITY] = quality
        session = PlayerSession(id, titleId, request, player, quality, lastStamp, viewing)
        restoring = false
      } catch (error: CancellationException) {
        throw error
      } catch (error: Exception) {
        fail(error.message ?: "Playback could not start.")
      }
    }
  }

  /**
   * The same title keeps its sleep timer and picks when it switches version. A new one starts with what
   * the user picked for this title before, and saves each new pick.
   */
  private suspend fun viewingFor(titleId: String, player: PlayerPreferences, data: PlaybackData): ViewingSession {
    session?.takeIf { it.titleId == titleId }?.let { return it.viewing }
    val remembered = TrackMemory.recall(data.trackChoices(titleId))
    return ViewingSession(
      clock = clock,
      initialStyle = player.subtitleStyle,
      trackChoices = TrackChoices(remembered) { choice ->
        // A failed save only means the pick is forgotten next time.
        scope.launch { runCatching { data.saveTrackChoice(titleId, TrackMemory.store(choice)) } }
      },
      saveStyle = { style -> scope.launch { runCatching { saveSubtitleStyle(style) } } },
      initialSpeed = player.speed,
    )
  }

  private fun fail(text: String) {
    // An item that could not be restored must not be tried again on the next launch.
    if (restoring) forget()
    restoring = false
    message(text)
  }

  /** A link from the launcher or another app. An unknown file is ignored and the title resumes. */
  fun open(link: DeepLink) {
    if (link.play) return start(link.titleId, link.fileUrl, false, unknownFileResumes = true)
    val data = data ?: return message("Sample titles cannot be played.")
    pending?.cancel()
    pending = scope.launch {
      val title = data.title(link.titleId) ?: return@launch fail("This title is no longer in the library.")
      session?.let { close(it.id) }
      // Cancelling a restore above must not leave the player route open.
      if (restoring) {
        forget()
        restoring = false
      }
      titleRequest = TitleLink(title.id, if (title.kind == Kind.SERIES) TitleKind.Series else TitleKind.Movie)
    }
  }

  override fun titleShown() {
    titleRequest = null
  }

  fun onResult(from: PlayerSession, result: PlaybackResult) {
    recorder?.record(from.titleId, result, from.stamp)
  }

  fun launchVlc(from: PlayerSession, request: PlaybackRequest, launch: (PlaybackRequest) -> Boolean): Boolean {
    val pending = PendingVlc(
      from.titleId, request.url, request.startPositionMs, request.durationHintMs ?: 0, from.stamp,
      request.title, elapsed(), request.subtitle,
    )
    vlcStore.save(pending)
    leftForVlc = false
    return launch(request).also {
      if (it) {
        gate.external(true)
        vlcWatch.start(pending)
      } else {
        vlcStore.clear()
      }
    }
  }

  /** Myra left the screen. A resume without this belongs to something else than VLC's end. */
  fun onAppPaused() {
    if (vlcStore.peek() != null) leftForVlc = true
  }

  /** Myra is in front again: VLC is gone, so its run ends here. Needs no player screen and no library entry. */
  fun onAppResumed() {
    if (leftForVlc && vlcStore.peek() != null) finishVlc()
  }

  /**
   * VLC sends no result. The position comes from its media session when Myra may read it, else the
   * title keeps the resume entry it had: the result then repeats the start and never lowers it.
   */
  fun finishVlc() {
    val launched = vlcStore.peek() ?: return
    if (finishing) return
    finishing = true
    val snapshot = vlcWatch.stop() ?: launched.snapshot
    leftForVlc = false
    gate.external(false)
    val result = VlcResults.toResult(launched.url, launched.startPositionMs, launched.durationHintMs, snapshot, elapsed())
    val saver = recorder
    if (saver == null) {
      vlcStore.clear()
      finishing = false
    } else {
      // The pending record is the only trace of the run: it goes only after the result is saved. When
      // the save fails it stays, and the next resume applies the result again (saving is idempotent).
      scope.launch {
        try {
          if (saver.recordDurably(launched.titleId, result, launched.session)) vlcStore.clear()
        } finally {
          finishing = false
        }
      }
    }
    session?.takeIf { it.stamp == launched.session }?.let { close(it.id) }
  }

  fun switchVersion(version: VersionOption, positionMs: Long) {
    val current = session ?: return
    val height = height(version)
    start(current.titleId, version.url, null, positionMs, if (height > 0) "${height}p" else current.quality)
  }

  /** The episode before the file at [url]; nothing for a film or a first episode. */
  internal fun previous(titleId: String, url: String) {
    val data = data ?: return
    scope.launch {
      val title = data.title(titleId)?.takeIf { it.kind == Kind.SERIES } ?: return@launch
      val episodes = SeriesOutline(title, today()).playable
      val entry = episodes.getOrNull(episodes.indexOfFirst { entry -> entry.versions.any { it.id == url } } - 1) ?: return@launch
      if (session?.titleId == titleId) start(titleId, Releases.choose(entry.versions, titleId, data.personal.first())?.id, null)
    }
  }

  private fun height(version: VersionOption): Int =
    listOf("2160p" to 2160, "4K" to 2160, "1080p" to 1080, "720p" to 720, "480p" to 480)
      .firstOrNull { version.label.contains(it.first, ignoreCase = true) }?.second ?: 0

  /** Saves the times under the Mac's keys, so that an export carries them there. */
  internal fun saveMarkers(titleId: String, edit: MarkerEdit) {
    val data = data ?: return
    scope.launch {
      runCatching {
        val name = data.title(titleId)?.versions?.firstOrNull { it.id == edit.url }?.media?.entry?.name ?: return@launch
        data.updatePlayerState { it.copy(markers = edited(it.markers, name, edit)) }
      }.onFailure { message("The skip times could not be saved.") }
    }
  }

  private fun edited(markers: Map<String, SkipMarkers>, name: String, edit: MarkerEdit): Map<String, SkipMarkers> {
    val old = MarkerKeys.find(markers, name, edit.url)
    val credits = edit.creditsStartMs?.let { it / 1000.0 }
    val end = edit.durationMs / 1000.0
    val next = SkipMarkers(
      intro = edit.introRange?.let { SkipRange(it.first / 1000.0, it.last / 1000.0) },
      // The end of an outro that did not move may say that a scene follows the credits.
      outro = credits?.let { start ->
        old?.outro?.takeIf { (it.start * 1000).toLong() == edit.creditsStartMs } ?: SkipRange(start, end).takeIf { end > start }
      },
    )
    // The key of an earlier import would otherwise bring the old times back.
    val rest = markers - edit.url
    val file = MarkerKeys.file(name)
    val series = MarkerKeys.series(name)
    return when {
      next.intro == null && next.outro == null -> {
        val cleared = rest - file
        when {
          edit.wholeSeries -> cleared - series
          // Times of the series would show again, so this episode says that it has none.
          series in cleared -> cleared + (file to next)
          else -> cleared
        }
      }
      edit.wholeSeries -> rest - file + (series to next)
      else -> rest + (file to next)
    }
  }

  /** Back while the player is still being prepared. */
  private fun cancelRestore() {
    pending?.cancel()
    restoring = false
    forget()
  }

  fun close(id: Int) {
    if (session?.id != id) return
    // A version switch still being prepared must not open the player again.
    pending?.cancel()
    session = null
    forget()
  }

  private fun forget() {
    listOf(TITLE, URL, VLC, POSITION, QUALITY, STAMP).forEach { state.remove<Any>(it) }
  }

  @Composable
  override fun Screen() {
    // The last item stays drawn while the route fades out.
    val shown = remember { arrayOfNulls<PlayerSession>(1) }
    session?.let { shown[0] = it }
    val item = shown[0]
    // Without a player yet, Back would pop the route and the shell would open it again.
    BackHandler(enabled = item == null && restoring, onBack = ::cancelRestore)
    Box(Modifier.fillMaxSize().background(Color.Black)) {
      val context = LocalContext.current
      val starter = LocalVlcStarter.current
      if (item != null) key(item.id) {
        val external = remember(starter) {
          object : ExternalPlayer {
            override val isInstalled get() = isVlcInstalled(context)
            override fun launch(request: PlaybackRequest) = isInstalled && launchVlc(item, request, starter)
          }
        }
        PlayerScreen(
          request = item.request,
          preferences = item.preferences,
          onResult = { onResult(item, it) },
          onExit = { close(item.id) },
          externalPlayer = external,
          progress = item.progress,
          onSwitchVersion = ::switchVersion,
          onPrevious = { previous(item.titleId, it) },
          onHoldingMedia = gate::player,
          viewing = item.viewing,
          onMarkersChange = { saveMarkers(item.titleId, it) },
          onLanguagesChange = { languages -> scope.launch { runCatching { saveLanguages(languages) } } },
        )
      }
    }
  }

  private companion object {
    const val ID = "play.id"
    const val TITLE = "play.title"
    const val URL = "play.url"
    const val VLC = "play.vlc"
    const val POSITION = "play.position"
    const val QUALITY = "play.quality"
    const val STAMP = "play.stamp"
  }
}
