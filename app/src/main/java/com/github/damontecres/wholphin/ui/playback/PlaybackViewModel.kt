package com.github.damontecres.wholphin.ui.playback

import android.content.Context
import android.media.MediaCodecList
import android.os.Build
import android.os.SystemClock
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.annotation.VisibleForTesting
import androidx.compose.ui.unit.Density
import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.DecoderCounters
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.session.MediaSession
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.size.Size
import com.github.damontecres.wholphin.R
import com.github.damontecres.wholphin.data.ItemPlaybackDao
import com.github.damontecres.wholphin.data.ItemPlaybackRepository
import com.github.damontecres.wholphin.data.ServerRepository
import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.data.model.Chapter
import com.github.damontecres.wholphin.data.model.Playlist
import com.github.damontecres.wholphin.data.model.PlaylistItem
import com.github.damontecres.wholphin.data.model.SeriesTrackChoiceType
import com.github.damontecres.wholphin.data.model.TrackIndex
import com.github.damontecres.wholphin.mpv.MpvPlayer
import com.github.damontecres.wholphin.preferences.AppPreference
import com.github.damontecres.wholphin.preferences.PlayerBackend
import com.github.damontecres.wholphin.preferences.ShowNextUpWhen
import com.github.damontecres.wholphin.preferences.SkipSegmentBehavior
import com.github.damontecres.wholphin.preferences.UserPreferences
import com.github.damontecres.wholphin.preferences.enabled
import com.github.damontecres.wholphin.services.DatePlayedService
import com.github.damontecres.wholphin.services.DeviceProfileService
import com.github.damontecres.wholphin.services.ImageUrlService
import com.github.damontecres.wholphin.services.KeyValueService
import com.github.damontecres.wholphin.services.MusicService
import com.github.damontecres.wholphin.services.NavigationManager
import com.github.damontecres.wholphin.services.NextSeasonOfferService
import com.github.damontecres.wholphin.services.PlayerFactory
import com.github.damontecres.wholphin.services.PlaylistCreationResult
import com.github.damontecres.wholphin.services.PlaylistCreator
import com.github.damontecres.wholphin.services.RefreshRateService
import com.github.damontecres.wholphin.services.ScreensaverService
import com.github.damontecres.wholphin.services.StreamChoiceService
import com.github.damontecres.wholphin.services.UserPreferencesService
import com.github.damontecres.wholphin.ui.formatBitrate
import com.github.damontecres.wholphin.ui.gt
import com.github.damontecres.wholphin.ui.isNotNullOrBlank
import com.github.damontecres.wholphin.ui.launchDefault
import com.github.damontecres.wholphin.ui.launchIO
import com.github.damontecres.wholphin.ui.nav.Destination
import com.github.damontecres.wholphin.ui.onMain
import com.github.damontecres.wholphin.ui.preferences.subtitle.SubtitleSettings.applyToMpv
import com.github.damontecres.wholphin.ui.seekBack
import com.github.damontecres.wholphin.ui.seekForward
import com.github.damontecres.wholphin.ui.showToast
import com.github.damontecres.wholphin.util.ExceptionHandler
import com.github.damontecres.wholphin.util.FirstFrameTimer
import com.github.damontecres.wholphin.util.LoadingState
import com.github.damontecres.wholphin.util.PlaybackItemState
import com.github.damontecres.wholphin.util.StepTimer
import com.github.damontecres.wholphin.util.TrackActivityPlaybackListener
import com.github.damontecres.wholphin.util.WholphinDispatchers
import com.github.damontecres.wholphin.util.checkForSupport
import com.github.damontecres.wholphin.util.mpv.mpvDeviceProfile
import com.github.damontecres.wholphin.util.profile.Codec
import com.github.damontecres.wholphin.util.subtitleMimeTypes
import com.github.damontecres.wholphin.util.supportItemKinds
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.libraryApi
import org.jellyfin.sdk.api.client.extensions.mediaInfoApi
import org.jellyfin.sdk.api.client.extensions.mediaSegmentApi
import org.jellyfin.sdk.api.client.extensions.sessionApi
import org.jellyfin.sdk.api.client.extensions.trickPlayApi
import org.jellyfin.sdk.api.client.extensions.videoApi
import org.jellyfin.sdk.api.sockets.subscribe
import org.jellyfin.sdk.model.DeviceInfo
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.ImageType
import org.jellyfin.sdk.model.api.MediaSegmentType
import org.jellyfin.sdk.model.api.MediaStreamType
import org.jellyfin.sdk.model.api.MediaType
import org.jellyfin.sdk.model.api.PlayMethod
import org.jellyfin.sdk.model.api.PlaybackInfoDto
import org.jellyfin.sdk.model.api.PlaystateCommand
import org.jellyfin.sdk.model.api.PlaystateMessage
import org.jellyfin.sdk.model.api.PlaystateRequest
import org.jellyfin.sdk.model.api.TrickplayInfoDto
import org.jellyfin.sdk.model.api.VideoRange
import org.jellyfin.sdk.model.api.VideoRangeType
import org.jellyfin.sdk.model.extensions.inWholeTicks
import org.jellyfin.sdk.model.extensions.ticks
import org.jellyfin.sdk.model.serializer.toUUIDOrNull
import timber.log.Timber
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * This [ViewModel] is responsible for playing media including moving through playlists (including next up episodes)
 */
@HiltViewModel(assistedFactory = PlaybackViewModel.Factory::class)
@OptIn(markerClass = [UnstableApi::class])
class PlaybackViewModel
    @AssistedInject
    constructor(
        @param:ApplicationContext internal val context: Context,
        internal val api: ApiClient,
        val navigationManager: NavigationManager,
        private val playlistCreator: PlaylistCreator,
        private val itemPlaybackDao: ItemPlaybackDao,
        internal val serverRepository: ServerRepository,
        internal val itemPlaybackRepository: ItemPlaybackRepository,
        private val playerFactory: PlayerFactory,
        private val datePlayedService: DatePlayedService,
        private val deviceInfo: DeviceInfo,
        private val deviceProfileService: DeviceProfileService,
        private val refreshRateService: RefreshRateService,
        val streamChoiceService: StreamChoiceService,
        private val userPreferencesService: UserPreferencesService,
        private val imageUrlService: ImageUrlService,
        private val screensaverService: ScreensaverService,
        private val musicService: MusicService,
        private val keyValueService: KeyValueService,
        private val nextSeasonOfferService: NextSeasonOfferService,
        @Assisted private val destination: Destination,
    ) : ViewModel(),
        Player.Listener,
        AnalyticsListener {
        @AssistedFactory
        interface Factory {
            fun create(destination: Destination): PlaybackViewModel
        }

        val currentPlayer = MutableStateFlow<PlayerInstance?>(null)

        internal lateinit var player: Player

        private var mediaSession: MediaSession? = null

        // Mutex & Job for changing playlist index
        private val playlistMutex = Mutex()
        private var playlistJob: Job? = null

        /**
         * Identifies the switch to another playlist item that is in progress, if any
         *
         * The playlist index changes at once, but the old video keeps playing until the new one is loaded.
         * Set while holding [playlistMutex] and before the index changes; cleared by the job that owns it.
         */
        private val transition = AtomicReference<Any?>(null)

        private val firstFrameTimer = FirstFrameTimer()

        val controllerViewState =
            ControllerViewState(
                AppPreference.ControllerTimeout.defaultValue,
                true,
            )

        private val _state = MutableStateFlow(PlaybackState())
        val state: StateFlow<PlaybackState> = _state

        internal lateinit var preferences: UserPreferences
        internal lateinit var itemId: UUID
        internal lateinit var currentItem: PlaylistItem
        internal var forceTranscoding: Boolean = false
        private var activityListener: TrackActivityPlaybackListener? = null
        private var trackChangeListener: TracksChangedListener? = null
        private val jobs = mutableListOf<Job>()
        private var subscribeJob: Job? = null

        private val isPlaylist = destination is Destination.PlaybackList

        val subtitleSearchState = MutableStateFlow(SubtitleSearchState())

        val currentUserDto = serverRepository.currentUserDtoFlow

        @VisibleForTesting
        val initJob: Job

        init {
            initJob =
                viewModelScope.launchIO {
                    addCloseable {
                        screensaverService.keepScreenOn(false)
                        disconnectPlayer()
                    }
                    startOrShowError {
                        // Trying again starts over, so don't keep a half built playlist
                        _state.update { it.copy(playlist = Playlist(emptyList()), playlistIndex = 0) }
                        init()
                    }
                }
        }

        private var retry: (suspend () -> Unit)? = null
        private var connectionRetries = 0

        /** The item the device couldn't play as is, so that changing a track doesn't go back to failing */
        private var directPlayFailedFor: UUID? = null

        private fun canPlayDirectly() = !forceTranscoding && directPlayFailedFor != currentItem.id

        /** Avrana: without this, a server that can't be reached would leave the loading spinner up forever */
        private suspend fun startOrShowError(
            onRetry: (suspend () -> Unit)? = null,
            start: suspend () -> Unit,
        ) {
            try {
                start()
            } catch (ex: CancellationException) {
                throw ex
            } catch (ex: Exception) {
                Timber.e(ex, "Error starting playback")
                val error = (ex as? NoStreamException)?.error ?: LoadingState.Error(exception = ex)
                showError(error, onRetry ?: { startOrShowError(start = start) })
            }
        }

        private suspend fun showError(
            error: LoadingState.Error,
            onRetry: suspend () -> Unit,
        ) {
            stepDownJob?.cancel()
            if (this::player.isInitialized) onMain { player.pause() }
            retry = onRetry
            _state.update { it.copy(loading = error, nextUp = null, stillWatching = false) }
        }

        fun retryPlayback() {
            val retry = this.retry ?: return
            this.retry = null
            connectionRetries = 0
            playerFactory.sleepExpired = false
            _state.update { it.copy(loading = LoadingState.Loading) }
            viewModelScope.launchIO { retry.invoke() }
        }

        private fun disconnectPlayer() {
            if (this@PlaybackViewModel::player.isInitialized) {
                player.removeListener(this@PlaybackViewModel)
                (player as? ExoPlayer)?.removeAnalyticsListener(this@PlaybackViewModel)

                this@PlaybackViewModel.activityListener?.let {
                    it.release()
                    player.removeListener(it)
                }
                this@PlaybackViewModel.trackChangeListener?.let {
                    player.removeListener(it)
                }
                player.release()
                mediaSession?.release()
            }
            jobs.forEach { it.cancel() }
        }

        private suspend fun createPlayer(
            isHdr: Boolean,
            is4k: Boolean,
        ) {
            val softwareDecoding =
                !preferences.appPreferences.playbackPreferences.mpvOptions.enableHardwareDecoding
            val requestBackend =
                (destination as? Destination.Playback)?.backend
                    ?: preferences.appPreferences.playbackPreferences.playerBackend
            val playerBackend =
                when (requestBackend) {
                    PlayerBackend.UNRECOGNIZED,
                    PlayerBackend.EXO_PLAYER,
                    -> PlayerBackend.EXO_PLAYER

                    PlayerBackend.MPV -> PlayerBackend.MPV

                    PlayerBackend.PREFER_MPV -> if (isHdr || (is4k && softwareDecoding)) PlayerBackend.EXO_PLAYER else PlayerBackend.MPV

                    PlayerBackend.EXTERNAL_PLAYER -> throw IllegalStateException("Cannot use this for external playback")
                }

            Timber.d("Selected backend: %s", playerBackend)
            if (currentPlayer.value?.backend != playerBackend) {
                Timber.i("Switching player backend to %s", playerBackend)
                withContext(WholphinDispatchers.Main) {
                    disconnectPlayer()
                }

                val playerCreation =
                    playerFactory.createVideoPlayer(
                        playerBackend,
                        preferences.appPreferences,
                    )
                this.player = playerCreation.player
                currentPlayer.update {
                    PlayerInstance(playerCreation.player, playerBackend, playerCreation.assHandler)
                }
                configurePlayer()
            }
        }

        private fun configurePlayer() {
            player.addListener(this)
            (player as? ExoPlayer)?.addAnalyticsListener(this)
            subscribeToWebSocket()
            jobs.add(listenForTranscodeReason())
            val sessionPlayer =
                MediaSessionPlayer(
                    player,
                    preferences.appPreferences.playbackPreferences,
                    isFinished = ::isFinishedWithCard,
                    onContinue = ::continueFromCard,
                )
            mediaSession = playerFactory.createMediaSession(sessionPlayer)
        }

        /**
         * Initialize from the UI to start playback
         */
        private suspend fun init() {
            playerFactory.sleepExpired = false
            musicService.stop()
            this.preferences = userPreferencesService.getCurrent()
            val maxBitrate =
                preferences.appPreferences.playbackPreferences.maxBitrate
                    .takeIf { it > 0 } ?: AppPreference.DEFAULT_BITRATE
            _state.update {
                it.copy(
                    nextUp = null,
                    stillWatching = false,
                    maxBitrate = maxBitrate,
                )
            }
            if (preferences.appPreferences.playbackPreferences.refreshRateSwitching) {
                addCloseable { refreshRateService.resetRefreshRate() }
            }
            controllerViewState.hideMilliseconds =
                preferences.appPreferences.playbackPreferences.controllerTimeoutMs
            this.forceTranscoding =
                (destination as? Destination.Playback)?.forceTranscoding ?: false
            var positionMs: Long
            val forceTranscoding: Boolean

            val itemId =
                when (val d = destination) {
                    is Destination.Playback -> {
                        positionMs = d.positionMs
                        forceTranscoding = d.forceTranscoding
                        d.itemId
                    }

                    is Destination.PlaybackList -> {
                        positionMs = 0
                        forceTranscoding = false
                        d.itemId
                    }

                    else -> {
                        throw IllegalArgumentException("Destination not supported: $destination")
                    }
                }
            this.itemId = itemId
            val queriedItem = api.libraryApi.getItem(itemId).content
            val playlistItem =
                if (queriedItem.type.playable) {
                    PlaylistItem.Media(BaseItem(queriedItem, false))
                } else {
                    val playlistResult =
                        if (destination is Destination.PlaybackList) {
                            playlistCreator.createFrom(
                                item = queriedItem,
                                startIndex = destination.startIndex ?: 0,
                                sortAndDirection = destination.sortAndDirection,
                                shuffled = destination.shuffle,
                                recursive = destination.recursive,
                                filter = destination.filter,
                            )
                        } else {
                            val shuffled =
                                if (destination is Destination.Playback) {
                                    destination.shuffle
                                } else {
                                    false
                                }
                            // Try to create a playlist
                            playlistCreator.createFrom(
                                item = queriedItem,
                                recursive = true,
                                shuffled = shuffled,
                            )
                        }
                    when (val r = playlistResult) {
                        is PlaylistCreationResult.Error -> {
                            _state.update { it.copy(loading = LoadingState.Error(r.message, r.ex)) }
                            return
                        }

                        is PlaylistCreationResult.Success -> {
                            if (r.playlist.items.isEmpty()) {
                                showToast(context, "Playlist is empty", Toast.LENGTH_SHORT)
                                navigationManager.goBack()
                                return
                            }
                            _state.update {
                                it.copy(playlist = r.playlist)
                            }
                            r.playlist.items.first()
                        }
                    }
                }

            val d = destination
            if (d is Destination.Playback && queriedItem.type == BaseItemKind.SERIES && !d.shuffle && positionMs == 0L) {
                // Playing a series starts with its next episode, which may be partly watched
                positionMs = (playlistItem as? PlaylistItem.Media)?.item?.resumeMs ?: 0L
            }

            viewModelScope.launch(ExceptionHandler()) { controllerViewState.observe() }

            val intros =
                // If not resuming playback & cinema mode is enabled, get potential intros
                if (positionMs == 0L && preferences.appPreferences.playbackPreferences.cinemaMode) {
                    api.libraryApi
                        .getIntros(
                            itemId = playlistItem.id,
                            userId = serverRepository.currentUser?.id,
                        ).content.items
                        .map {
                            PlaylistItem.Intro(BaseItem(it))
                        }
                } else {
                    emptyList()
                }
            val firstItem =
                if (intros.isNotEmpty()) {
                    Timber.v("Got %s intros", intros.size)
                    _state.update {
                        it.copy(playlist = Playlist(intros + it.playlist.items))
                    }
                    intros.first()
                } else {
                    playlistItem
                }

            val played =
                play(
                    firstItem,
                    positionMs,
                    forceTranscoding,
                )
            if (!played) {
                playNextUp()
            }

            // Anything not playable itself, such as a series, was already turned into a playlist above
            if (!isPlaylist && queriedItem.type.playable) {
                val result =
                    try {
                        playlistCreator.createFrom(queriedItem)
                    } catch (ex: CancellationException) {
                        throw ex
                    } catch (ex: Exception) {
                        // Already playing, so only what comes next is missing
                        Timber.e(ex, "Error fetching what to play next")
                        null
                    }
                if (result is PlaylistCreationResult.Success && result.playlist.items.isNotEmpty()) {
                    _state.update {
                        it.copy(
                            playlist = Playlist(it.playlist.items + result.playlist.items),
                        )
                    }
                }
            }
        }

        internal fun updateCurrentPlayback(block: (CurrentPlayback?) -> CurrentPlayback?) {
            _state.update {
                it.copy(currentPlayback = block.invoke(it.currentPlayback))
            }
        }

        /** The server gave nothing to play for an item */
        private class NoStreamException(
            val error: LoadingState.Error,
        ) : Exception(error.message)

        /**
         * Play an item
         *
         * @param currentItem the item to play
         * @param positionMs the starting playback position in milliseconds
         * @param itemPlayback the parameters for playback such chosen subtitle or audio streams
         * @param forceTranscoding whether the user has requested to force playback via transcoding
         * @return false if the item can't be played and should be skipped
         * @throws NoStreamException if the server didn't return anything to play
         */
        private suspend fun play(
            playlistItem: PlaylistItem,
            positionMs: Long,
            forceTranscoding: Boolean = this.forceTranscoding,
        ): Boolean =
            withContext(WholphinDispatchers.IO) {
                val item =
                    when (playlistItem) {
                        is PlaylistItem.Intro -> playlistItem.item
                        is PlaylistItem.Media -> playlistItem.item
                    }

                Timber.i("Playing ${item.id}")
                firstFrameTimer.start()
                val timer = StepTimer()

                // New item, so we can clear the media segment tracker & subtitle cues
                resetSegmentState()
                _state.update { it.copy(subtitleCues = emptyList()) }

                viewModelScope.launchIO {
                    // Starting playback, so want to invalidate the last played timestamp for this item
                    datePlayedService.invalidate(item)
                }

                if (item.type !in supportItemKinds) {
                    showToast(
                        context,
                        "Unsupported type '${item.type}', skipping...",
                        Toast.LENGTH_SHORT,
                    )
                    return@withContext false
                }
                this@PlaybackViewModel.currentItem = playlistItem
                this@PlaybackViewModel.itemId = item.id

                val isLiveTv = item.type == BaseItemKind.TV_CHANNEL
                val base = item.data

                // Use the provided playback parameters or else check if the database has some
                val itemPlayback =
                    serverRepository.currentUser?.let { user ->
                        itemPlaybackDao.getItem(user, base.id)?.let {
                            Timber.v("Fetched itemPlayback from DB: %s", it)
                            if (it.sourceId != null) {
                                it
                            } else {
                                null
                            }
                        }
                    }
                val mediaSource =
                    if (!isLiveTv) {
                        streamChoiceService.chooseSource(base, itemPlayback)
                    } else {
                        null
                    }

                val audioStc =
                    streamChoiceService.getSeriesTrackChoices(
                        base,
                        SeriesTrackChoiceType.AUDIO,
                    )
                val subtitleStc =
                    streamChoiceService.getSeriesTrackChoices(
                        base,
                        SeriesTrackChoiceType.SUBTITLE,
                    )

                if (mediaSource == null && !isLiveTv) {
                    showToast(
                        context,
                        "Item has no media sources, skipping...",
                        Toast.LENGTH_SHORT,
                    )
                    return@withContext false
                }

                val videoStream =
                    mediaSource
                        ?.mediaStreams
                        ?.firstOrNull { it.type == MediaStreamType.VIDEO }
                        ?.let {
                            val isHdr =
                                it.videoRange == VideoRange.HDR ||
                                    (it.videoRangeType != VideoRangeType.SDR && it.videoRangeType != VideoRangeType.UNKNOWN)
                            // Often times 4k movies have a wider aspect ratio so the height is lower even though the width is still 3840
                            val is4k = (it.width ?: 0) > 2560 || (it.height ?: 0) > 1440
                            SimpleVideoStream(it.index, isHdr, is4k)
                        }

                timer.step("source")
                // Create the correct player for the media
                createPlayer(videoStream?.hdr == true, videoStream?.is4k == true)
                timer.step("player")

                val subtitleStreams = mediaSource?.let { getSubtitleStreams(mediaSource) }.orEmpty()
                val audioStreams = mediaSource?.let { getAudioStreams(mediaSource) }.orEmpty()
                val audioResult =
                    mediaSource?.let {
                        streamChoiceService
                            .chooseAudioStream(
                                source = mediaSource,
                                item = base,
                                itemPlayback = itemPlayback,
                                stc = audioStc,
                                prefs = preferences,
                            )
                    }
                val audioIndex = audioResult?.stream?.index

                val subtitleIndex =
                    mediaSource?.let {
                        streamChoiceService
                            .chooseSubtitleStream(
                                item = base,
                                source = mediaSource,
                                audioStream = audioResult?.stream,
                                itemPlayback = itemPlayback,
                                stc = subtitleStc,
                                prefs = preferences,
                            )?.stream
                            ?.index
                    }
                Timber.d(
                    "Selected mediaSource=%s, audioIndex=%s, subtitleIndex=%s",
                    mediaSource?.id,
                    audioIndex,
                    subtitleIndex,
                )

                val trickPlayInfo =
                    mediaSource?.id?.let { sourceId ->
                        item.data.trickplay
                            ?.get(sourceId)
                            ?.values
                            ?.firstOrNull()
                    }

                trickPlayInfo?.let { trickplayInfo ->
                    mediaSource.runTimeTicks?.ticks?.let { duration ->
                        viewModelScope.launchIO {
                            prefetchTrickplay(
                                duration,
                                trickplayInfo,
                                mediaSource.id?.toUUIDOrNull(),
                            )
                        }
                    }
                }

                val chapters = Chapter.fromDto(base)
                _state.update {
                    it.copy(
                        currentItemPlayback = itemPlayback,
                        currentPlayback = null,
                    )
                }
                updateCurrentMedia {
                    CurrentMediaInfo(
                        sourceId = mediaSource?.id,
                        videoStream = videoStream,
                        audioStreams = audioStreams,
                        subtitleStreams = subtitleStreams,
                        chapters = chapters,
                        trickPlayInfo = trickPlayInfo,
                    )
                }
                val storedSpeed = getStoredSpeed(playlistItem)
                timer.step("tracks")
                withContext(WholphinDispatchers.Main) {
                    resetAutomaticQuality()
                    player.setPlaybackSpeed(1f)
                    _state.update { it.copy(playbackSpeed = 1f) }
                    pendingSpeed = storedSpeed ?: carriedSpeed.takeIf { canCarrySpeedTo(playlistItem) }
                    val error =
                        changeStreams(
                            item = item,
                            audioIndex = audioIndex,
                            subtitleIndex = subtitleIndex,
                            positionMs = if (positionMs > 0) positionMs else C.TIME_UNSET,
                            sourceId = mediaSource?.id,
                            enableDirectPlay = !forceTranscoding,
                            enableDirectStream = !forceTranscoding,
                        )
                    // The player still has the previous item, so don't start that again
                    if (error != null) throw NoStreamException(error)
                    timer.step("stream")
                    firstFrameTimer.loaded()
                    prepareAndPlay()
                }
                timer.step("prepare")
                Timber.i("Playback timing: %s", timer)
                listenForSegments(item.id)
                return@withContext true
            }

        /** Start what was just loaded, unless the sleep timer ran out in the meantime */
        private fun prepareAndPlay() {
            player.prepare()
            if (!playerFactory.sleepExpired) player.play()
        }

        /**
         * Change which streams (ie audio or subtitle) are active
         *
         * @param maxBitrate the viewer's limit, [automaticMaxBitrate] applies on top of it
         * @param automatic whether this is only an attempt to improve playback. It gives way to any other change, and
         * what is playing carries on if it fails.
         * @return why the player was left as it was, or null if the streams were changed
         */
        @OptIn(UnstableApi::class)
        internal suspend fun changeStreams(
            item: BaseItem,
            sourceId: String?,
            audioIndex: Int?,
            subtitleIndex: Int?,
            positionMs: Long = 0,
            enableDirectPlay: Boolean = !this.forceTranscoding,
            enableDirectStream: Boolean = !this.forceTranscoding,
            maxBitrate: Long = this.state.value.maxBitrate,
            automatic: Boolean = false,
        ): LoadingState.Error? =
            withContext(WholphinDispatchers.IO) {
                val itemId = item.id

                if (!automatic) {
                    val job = coroutineContext.job
                    onMain {
                        replaceStepDown(job)
                        qualityPolicy.expectBuffering(monotonicClock())
                    }
                }
                val automaticMaxBitrate = this@PlaybackViewModel.automaticMaxBitrate
                val effectiveMaxBitrate = minOf(maxBitrate, automaticMaxBitrate ?: maxBitrate)

                trackChangeListener?.let { onMain { player.removeListener(it) } }
                trackChangeListener = null

                state.value.currentPlayback?.let { currentPlayback ->
                    if (currentPlayback.item.id == item.id &&
                        currentPlayback.playMethod == PlayMethod.DIRECT_PLAY &&
                        enableDirectPlay &&
                        state.value.maxBitrate == maxBitrate &&
                        appliedAutomaticMaxBitrate == automaticMaxBitrate
                    ) {
                        val wasSuccessful =
                            changeStreamsDirectPlay(
                                currentPlayback = currentPlayback,
                                audioIndex = audioIndex,
                                subtitleIndex = subtitleIndex,
                            )
                        if (wasSuccessful) {
                            onMain {
                                // Unless it is buffering already, this may not cause any
                                if (player.playbackState == Player.STATE_READY) {
                                    qualityPolicy.expectBufferingSoon(monotonicClock())
                                }
                            }
                            return@withContext null
                        }
                    }
                }

                Timber.i(
                    "changeStreams (%s): audioIndex=%s, subtitleIndex=%s, enableDirectPlay=%s, enableDirectStream=%s, positionMs=%s, maxBitrate=%s, effectiveMaxBitrate=%s",
                    itemId,
                    audioIndex,
                    subtitleIndex,
                    enableDirectPlay,
                    enableDirectStream,
                    positionMs,
                    maxBitrate,
                    effectiveMaxBitrate,
                )
                _state.update { it.copy(maxBitrate = maxBitrate) }

                val response by
                    api.mediaInfoApi
                        .getPostedPlaybackInfo(
                            itemId,
                            PlaybackInfoDto(
                                startTimeTicks = null,
                                deviceProfile =
                                    if (currentPlayer.value!!.backend == PlayerBackend.EXO_PLAYER) {
                                        deviceProfileService.getOrCreateDeviceProfile(
                                            preferences.appPreferences,
                                            serverRepository.currentServer?.serverVersion,
                                        )
                                    } else {
                                        mpvDeviceProfile
                                    },
                                maxAudioChannels = null,
                                audioStreamIndex = audioIndex,
                                subtitleStreamIndex = subtitleIndex,
                                mediaSourceId = sourceId,
                                alwaysBurnInSubtitleWhenTranscoding = false,
                                maxStreamingBitrate = effectiveMaxBitrate.toInt(),
                                enableDirectPlay = enableDirectPlay,
                                enableDirectStream = enableDirectStream,
                                allowVideoStreamCopy = enableDirectStream,
                                allowAudioStreamCopy = enableDirectStream,
                                enableTranscoding = true,
                                autoOpenLiveStream = true,
                            ),
                        )
                if (response.errorCode != null) {
                    Timber.e("Error in PostedPlaybackInfo: %s", response.errorCode)
                    val error = LoadingState.Error(context.getString(R.string.playback_error))
                    if (!automatic) _state.update { it.copy(loading = error) }
                    return@withContext error
                }
                val source = response.mediaSources.firstOrNull()
                if (source == null) {
                    Timber.e("No media sources in PostedPlaybackInfo")
                    return@withContext LoadingState.Error(context.getString(R.string.playback_error))
                }
                source.let { source ->
                    val mediaUrl =
                        if (source.supportsDirectPlay) {
                            if (source.isRemote && source.path.isNotNullOrBlank()) {
                                Timber.i("Playback is remote for source: %s", source.id)
                                source.path
                            } else {
                                api.videoApi.getVideoStreamUrl(
                                    itemId = itemId,
                                    mediaSourceId = source.id,
                                    liveStreamId = source.liveStreamId,
                                    static = true,
                                    tag = source.eTag,
                                    playSessionId = response.playSessionId,
                                )
                            }
                        } else if (source.supportsDirectStream) {
                            source.transcodingUrl?.let(api::createUrl)
                        } else {
                            source.transcodingUrl?.let(api::createUrl)
                        }
                    if (mediaUrl.isNullOrBlank()) {
                        val error =
                            LoadingState.Error(
                                "Unable to get media URL from the server. Do you have permission to view and/or transcode?",
                            )
                        if (!automatic) _state.update { it.copy(loading = error) }
                        return@withContext error
                    }
                    val transcodeType =
                        when {
//                        playerBackend == PlayerBackend.MPV -> PlayMethod.DIRECT_PLAY
                            source.supportsDirectPlay -> PlayMethod.DIRECT_PLAY

                            source.supportsDirectStream -> PlayMethod.DIRECT_STREAM

                            source.supportsTranscoding -> PlayMethod.TRANSCODE

                            else -> throw Exception("No supported playback method")
                        }
                    Timber.i("Playback decision for $itemId: $transcodeType")

                    val externalSubtitleCount = source.externalSubtitlesCount

                    val externalSubtitle =
                        source.findExternalSubtitle(subtitleIndex)?.let {
                            Timber.v("Using externally delivered subtitle tracks %s", subtitleIndex)
                            it.deliveryUrl?.let { deliveryUrl ->
                                var flags = 0
                                if (it.isForced) flags = flags.or(C.SELECTION_FLAG_FORCED)
                                if (it.isDefault) flags = flags.or(C.SELECTION_FLAG_DEFAULT)
                                MediaItem.SubtitleConfiguration
                                    .Builder(
                                        api.createUrl(deliveryUrl).toUri(),
                                    ).setId("e:${it.index}")
                                    .setMimeType(subtitleMimeTypes[it.codec])
                                    .setLanguage(it.language)
                                    .setLabel(it.title)
                                    .setSelectionFlags(flags)
                                    .build()
                            }
                        }

                    Timber.v(
                        "subtitleIndex=$subtitleIndex, externalSubtitleCount=$externalSubtitleCount, externalSubtitle=$externalSubtitle",
                    )

                    val mediaItem =
                        MediaItem
                            .Builder()
                            .setMediaId(itemId.toString())
                            .setMediaMetadata(
                                item.toMediaMetadata(
                                    imageUrlService.getItemImageUrl(
                                        item,
                                        ImageType.PRIMARY,
                                        useSeriesForPrimary = true,
                                    ),
                                ),
                            ).setUri(mediaUrl.toUri())
                            .setSubtitleConfigurations(listOfNotNull(externalSubtitle))
                            .apply {
                                when (source.container) {
                                    Codec.Container.HLS -> setMimeType(MimeTypes.APPLICATION_M3U8)
                                    Codec.Container.DASH -> setMimeType(MimeTypes.APPLICATION_MPD)
                                }
                            }.build()

                    val playback =
                        CurrentPlayback(
                            item = item,
                            tracks = listOf(),
                            backend = currentPlayer.value!!.backend,
                            playMethod = transcodeType,
                            playSessionId = response.playSessionId,
                            liveStreamId = source.liveStreamId,
                            mediaSourceInfo = source,
                            audioIndex = audioIndex ?: TrackIndex.DISABLED,
                            subtitleIndex = subtitleIndex ?: TrackIndex.DISABLED,
                        )

                    preferences.appPreferences.playbackPreferences.let { prefs ->
                        source.mediaStreams
                            ?.firstOrNull { it.type == MediaStreamType.VIDEO }
                            ?.let { stream ->
                                refreshRateService.changeRefreshRate(
                                    stream = stream,
                                    switchRefreshRate = prefs.refreshRateSwitching,
                                    switchResolution = prefs.resolutionSwitching,
                                )
                            }
                    }
                    withContext(WholphinDispatchers.Main) {
                        // TODO, don't need to release & recreate when switching streams
                        this@PlaybackViewModel.activityListener?.let {
                            it.release()
                            player.removeListener(it)
                        }

                        val playbackItemState = PlaybackItemState(playback)
                        val activityListener =
                            TrackActivityPlaybackListener(
                                api = api,
                                player = player,
                                getState = { playbackItemState },
                            )
                        player.addListener(activityListener)
                        this@PlaybackViewModel.activityListener = activityListener

                        _state.update {
                            it.copy(
                                loading = LoadingState.Success,
                                currentPlayback = playback,
                            )
                        }
                        // The old stream kept playing if the viewer isn't waiting for this one
                        val startMs = if (automatic) player.currentPosition else positionMs
                        qualityPolicy.expectBuffering(monotonicClock())
                        appliedAutomaticMaxBitrate = automaticMaxBitrate
                        player.setMediaItem(
                            mediaItem,
                            startMs,
                        )
                        val onFailure: () -> Unit = {
                            if (player is MpvPlayer && externalSubtitle != null) {
                                // MpvPlayer may change tracks more than once to add external subtitles
                                trackChangeListener?.let { player.addListener(it) }
                            } else {
                                viewModelScope.launchIO {
                                    changeStreams(
                                        item = item,
                                        sourceId = sourceId,
                                        audioIndex = audioIndex,
                                        subtitleIndex = subtitleIndex,
                                        positionMs = startMs,
                                        enableDirectPlay = false,
                                        enableDirectStream = true,
                                    )
                                }
                            }
                        }
                        val onTracksChangedListener =
                            if (transcodeType == PlayMethod.DIRECT_PLAY && (audioIndex != null || subtitleIndex != null)) {
                                TracksChangedListener(
                                    player = player,
                                    audioIndex = audioIndex,
                                    subtitleIndex = subtitleIndex,
                                    source = source,
                                    onFailure = onFailure,
                                )
                            } else if (externalSubtitle != null) {
                                TracksChangedListener(
                                    player = player,
                                    audioIndex = null, // Do not manually activate audio
                                    subtitleIndex = subtitleIndex,
                                    source = source,
                                    onFailure = onFailure,
                                )
                            } else {
                                null
                            }
                        onTracksChangedListener?.let {
                            player.addListener(it)
                            this@PlaybackViewModel.trackChangeListener = it
                        }

                        if (subtitleIndex != null) {
                            viewModelScope.launchIO { loadSubtitleDelay() }
                        }
                    }
                }
                return@withContext null
            }

        /**
         * If direct playing, can try to switch tracks without playback restarting
         * Except for external subtitles
         */
        @OptIn(UnstableApi::class)
        private suspend fun changeStreamsDirectPlay(
            currentPlayback: CurrentPlayback,
            audioIndex: Int?,
            subtitleIndex: Int?,
        ): Boolean =
            withContext(WholphinDispatchers.IO) {
                Timber.v("changeStreams direct play")

                // TODO Better way to handle unsupported types in general is needed
                // This is a workaround for switching to a non AC3 track when the user wants audio transcoded to AC3
                if (preferences.appPreferences.experimentalPreferences.enabled { preferAc3Surround } && audioIndex != null) {
                    currentPlayback.mediaSourceInfo.mediaStreams
                        .orEmpty()
                        .firstOrNull { it.index == audioIndex }
                        ?.let {
                            if (it.channels.gt(2) && it.codec != Codec.Audio.AC3) {
                                // User wants to transcode audio into AC3
                                return@withContext false
                            }
                        }
                }

                val source = currentPlayback.mediaSourceInfo
                val externalSubtitle = source.findExternalSubtitle(subtitleIndex)

                if (externalSubtitle == null) {
                    val result =
                        withContext(WholphinDispatchers.Main) {
                            TrackSelectionUtils.createTrackSelections(
                                onMain { player.trackSelectionParameters },
                                onMain { player.currentTracks },
                                audioIndex,
                                subtitleIndex,
                                source,
                            )
                        }
                    if (result.bothSelected) {
                        onMain { player.trackSelectionParameters = result.trackSelectionParameters }
                        Timber.d("Changes tracks audio=$audioIndex, subtitle=$subtitleIndex")
                        _state.update {
                            it.copy(
                                currentPlayback =
                                    (it.currentPlayback ?: currentPlayback).copy(
                                        tracks = checkForSupport(onMain { player.currentTracks }),
                                    ),
                            )
                        }
                        loadSubtitleDelay()
                        return@withContext true
                    }
                } else {
                    Timber.v("changeStreams direct play, external subtitle was requested")
                }
                return@withContext false
            }

        fun changeAudioStream(index: Int) {
            viewModelScope.launchIO {
                val currentPlayback = state.value.currentPlayback
                if (currentPlayback != null) {
                    Timber.d("Changing audio track to %s", index)
                    saveTrackSelection(index, MediaStreamType.AUDIO)
                    _state.update {
                        it.copy(
                            currentPlayback = it.currentPlayback?.copy(audioIndex = index),
                        )
                    }

                    // Resolve ONLY_FORCED to actual track based on new audio language
                    val resolvedSubtitleIndex =
                        streamChoiceService.resolveSubtitleIndex(
                            source = currentPlayback.mediaSourceInfo,
                            audioStreamIndex = index,
                            item = currentItem.item.data,
                            subtitleIndex = currentPlayback.subtitleIndex,
                            prefs = preferences,
                        )

                    changeStreams(
                        item = currentItem.item,
                        sourceId = currentPlayback.mediaSourceInfo.id,
                        audioIndex = index,
                        subtitleIndex = resolvedSubtitleIndex,
                        positionMs = onMain { player.currentPosition },
                        enableDirectPlay = canPlayDirectly(),
                    )
                } else {
                    Timber.w("Trying to change audio, but currentPlayback is null")
                }
            }
        }

        fun changeSubtitleStream(index: Int): Job =
            viewModelScope.launchIO {
                val currentPlayback = state.value.currentPlayback
                if (currentPlayback != null) {
                    Timber.d("Changing subtitle track to %s", index)
                    saveTrackSelection(index, MediaStreamType.SUBTITLE)
                    _state.update {
                        it.copy(
                            currentPlayback = it.currentPlayback?.copy(subtitleIndex = index),
                        )
                    }

                    // Resolve ONLY_FORCED to actual track index for playback
                    val resolvedIndex =
                        streamChoiceService.resolveSubtitleIndex(
                            source = currentPlayback.mediaSourceInfo,
                            audioStreamIndex = currentPlayback.audioIndex,
                            item = currentItem.item.data,
                            subtitleIndex = index,
                            prefs = preferences,
                        )

                    changeStreams(
                        item = currentItem.item,
                        sourceId = currentPlayback.mediaSourceInfo.id,
                        audioIndex = currentPlayback.audioIndex,
                        subtitleIndex = resolvedIndex,
                        positionMs = onMain { player.currentPosition },
                        enableDirectPlay = canPlayDirectly(),
                    )
                } else {
                    Timber.w("Trying to change subtitle, but currentPlayback is null")
                }
            }

        fun changeMaxBitrate(newMaxBitrate: Long) {
            viewModelScope.launchIO {
                val currentPlayback = state.value.currentPlayback
                if (currentPlayback != null) {
                    Timber.d("Changing bitrate to %s", newMaxBitrate)
                    val job = coroutineContext.job
                    val positionMs =
                        onMain {
                            replaceStepDown(job)
                            automaticMaxBitrate = null
                            player.currentPosition
                        }
                    changeStreams(
                        item = currentItem.item,
                        sourceId = currentPlayback.mediaSourceInfo.id,
                        audioIndex = currentPlayback.audioIndex,
                        subtitleIndex = currentPlayback.subtitleIndex,
                        positionMs = positionMs,
                        enableDirectPlay = canPlayDirectly(),
                        maxBitrate = newMaxBitrate,
                    )
                } else {
                    Timber.w("Trying to change bitrate, but currentPlayback is null")
                }
            }
        }

        internal suspend fun saveTrackSelection(
            trackIndex: Int,
            type: MediaStreamType,
        ) {
            val itemPlayback =
                itemPlaybackRepository.saveTrackSelection(
                    item = currentItem.item,
                    itemPlayback = state.value.currentItemPlayback,
                    trackIndex = trackIndex,
                    type = type,
                )
            _state.update {
                it.copy(
                    currentItemPlayback = itemPlayback,
                )
            }
        }

        private suspend fun prefetchTrickplay(
            duration: Duration,
            trickplayInfo: TrickplayInfoDto,
            mediaSourceId: UUID?,
        ) {
            val tilesPerImage = trickplayInfo.tileWidth * trickplayInfo.tileHeight
            val totalCount =
                (duration.inWholeMilliseconds / trickplayInfo.interval).toInt() / tilesPerImage + 1
            (0..<totalCount).forEach {
                val url = getTrickplayUrl(it, trickplayInfo, mediaSourceId)
                context.imageLoader.enqueue(
                    ImageRequest
                        .Builder(context)
                        .data(url)
                        .size(Size.ORIGINAL)
                        .build(),
                )
            }
        }

        fun getTrickplayUrl(
            index: Int,
            trickPlayInfo: TrickplayInfoDto? = state.value.currentMediaInfo.trickPlayInfo,
            mediaSourceId: UUID? =
                state.value.currentPlayback
                    ?.mediaSourceInfo
                    ?.id
                    ?.toUUIDOrNull(),
        ): String? =
            trickPlayInfo?.let {
                val itemId = currentItem.id
                return api.trickPlayApi.getTrickplayTileImageUrl(
                    itemId,
                    trickPlayInfo.width,
                    index,
                    mediaSourceId,
                )
            }

        private val qualityPolicy = QualityPolicy(AppPreference.bitrateValues)

        /** Lowers the viewer's limit, but only for the current item */
        @Volatile
        private var automaticMaxBitrate: Long? = null

        /** The [automaticMaxBitrate] that the current stream was requested with */
        @Volatile
        private var appliedAutomaticMaxBitrate: Long? = null

        /** The last change of streams for any other reason than a weak connection */
        @Volatile
        private var streamChange: Job? = null

        @Volatile
        private var stepDownJob: Job? = null

        /** Whether the lowered quality replaced a stream that wasn't converted, which can be tried again once */
        private var canUndoStepDown = false
        private var stallJob: Job? = null

        /** Only call on the main thread */
        private fun resetAutomaticQuality() {
            stepDownJob?.cancel()
            stallJob?.cancel()
            automaticMaxBitrate = null
            appliedAutomaticMaxBitrate = null
            canUndoStepDown = false
            qualityPolicy.reset()
        }

        /**
         * Give way to another change of streams, during which the quality isn't lowered
         *
         * Only call on the main thread, where the quality is lowered, so that it can't happen in between
         */
        private fun replaceStepDown(change: Job) {
            streamChange = change
            stepDownJob?.cancel()
        }

        private fun trackStalls(playbackState: Int) {
            if (!preferences.appPreferences.playbackPreferences.lowerQualityOnWeakConnection) return
            val now = monotonicClock()
            when (playbackState) {
                Player.STATE_BUFFERING -> {
                    if (player.playWhenReady && canStepDown()) {
                        qualityPolicy.onBuffering(now)
                        if (qualityPolicy.isStalled) watchStall()
                    }
                }

                Player.STATE_READY -> {
                    qualityPolicy.onReady(now)
                }

                // Has to be prepared or moved before it plays again
                else -> {
                    qualityPolicy.expectBuffering(now)
                }
            }
        }

        /** Lower the quality now if playback stalled too often, or later if it doesn't recover in time */
        private fun watchStall() {
            stallJob?.cancel()
            stallJob =
                viewModelScope.launch(WholphinDispatchers.Main + ExceptionHandler()) {
                    while (qualityPolicy.isStalled) {
                        val remainingMs = qualityPolicy.remainingMs(monotonicClock())
                        if (remainingMs <= 0) {
                            stepDownQuality()
                            break
                        }
                        delay(remainingMs)
                    }
                }
        }

        /** Not while something else is about to replace the stream, nor for live TV */
        private fun canStepDown(): Boolean {
            val playback = state.value.currentPlayback ?: return false
            return transition.get() == null &&
                streamChange?.isActive != true &&
                playback.itemId == currentItem.id &&
                playback.liveStreamId == null &&
                playback.item.type !in liveTvKinds
        }

        private fun stepDownQuality() {
            if (!canStepDown()) return
            val playback = state.value.currentPlayback ?: return
            val item = currentItem.item
            val maxBitrate =
                qualityPolicy.stepDown(
                    nowMs = monotonicClock(),
                    limit = state.value.maxBitrate,
                    sourceBitrate = playback.mediaSourceInfo.bitrate,
                ) ?: return
            Timber.i("Weak connection, lowering bitrate to %s", maxBitrate)
            automaticMaxBitrate = maxBitrate
            canUndoStepDown = playback.playMethod != PlayMethod.TRANSCODE
            stepDownJob =
                viewModelScope.launchIO {
                    val error =
                        try {
                            changeStreams(
                                item = item,
                                sourceId = playback.mediaSourceInfo.id,
                                audioIndex = playback.audioIndex,
                                subtitleIndex =
                                    streamChoiceService.resolveSubtitleIndex(
                                        source = playback.mediaSourceInfo,
                                        audioStreamIndex = playback.audioIndex,
                                        item = item.data,
                                        subtitleIndex = playback.subtitleIndex,
                                        prefs = preferences,
                                    ),
                                enableDirectPlay = canPlayDirectly(),
                                automatic = true,
                            )
                        } catch (ex: CancellationException) {
                            throw ex
                        } catch (ex: Exception) {
                            LoadingState.Error(exception = ex)
                        }
                    if (error == null) {
                        showToast(context, context.getString(R.string.avrana_lowered_quality), Toast.LENGTH_SHORT)
                    } else {
                        Timber.w(error.exception, "Could not lower the quality: %s", error.message)
                        ensureActive()
                        automaticMaxBitrate = null
                    }
                }
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) {
            if (reason == Player.DISCONTINUITY_REASON_SEEK) qualityPolicy.expectBuffering(monotonicClock())
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            trackStalls(playbackState)
            if (playbackState == Player.STATE_READY) {
                connectionRetries = 0
                val playback = state.value.currentPlayback
                // MPV doesn't report its decoders, but can always change speed
                if (playback?.backend == PlayerBackend.MPV) applyPendingSpeed(playback.itemId)
            }
            if (playbackState == Player.STATE_ENDED) {
                Timber.v("Playback state is STATE_ENDED")
                // Read which item ended before checking for a switch, since the switch is announced first
                val endedItemId = state.value.currentPlaylistItem?.id
                if (transition.get() != null) {
                    Timber.v("Already switching to another item")
                    return
                }
                viewModelScope.launchDefault { onPlaybackEnded(endedItemId) }
            }
        }

        // TODO MpvPlayer doesn't report its first frame, so only ExoPlayer is measured
        override fun onRenderedFirstFrame() {
            val time = firstFrameTimer.firstFrame() ?: return
            val playback = state.value.currentPlayback
            Timber.i(
                "First frame after %s ms: backend=%s, method=%s",
                time.inWholeMilliseconds,
                playback?.backend,
                playback?.playMethod,
            )
        }

        private suspend fun onPlaybackEnded(endedItemId: UUID?) =
            playlistMutex.withLock {
                val state = state.value
                if (transition.get() != null || (endedItemId != null && state.currentPlaylistItem?.id != endedItemId)) {
                    Timber.v("Already moved on from %s", endedItemId)
                    return@withLock
                }
                if (playerFactory.sleepExpired) return@withLock
                if (state.sleepTimer == SleepTimer.EndOfVideo && currentItem !is PlaylistItem.Intro) {
                    Timber.v("Sleep timer was set to the end of this item")
                    expireSleepTimer()
                    return@withLock
                }
                when (val nextItem = state.nextItem()) {
                    is PlaylistItem.Intro -> {
                        Timber.v("Next item is intro, so playing immediately")
                        startTransition(state.playlistIndex + 1)
                    }

                    is PlaylistItem.Media -> {
                        val prefs = preferences.appPreferences.playbackPreferences
                        val stillWatching = autoPlayEnabled() && !withinProtectionWindow()
                        when {
                            currentItem is PlaylistItem.Intro -> {
                                Timber.v("Current item is intro, so playing next up immediately")
                                startTransition(state.playlistIndex + 1)
                            }

                            prefs.showNextUpWhen == ShowNextUpWhen.NEXT_UP_NEVER && !prefs.autoPlayNext -> {
                                Timber.v("Never show or auto play next up, returning")
                                navigationManager.goBack()
                            }

                            prefs.showNextUpWhen == ShowNextUpWhen.NEXT_UP_NEVER && !stillWatching -> {
                                Timber.v("Never show next up, so playing it immediately")
                                startTransition(state.playlistIndex + 1)
                            }

                            else -> {
                                Timber.v("Setting next up to ${nextItem.id}, stillWatching=$stillWatching")
                                _state.update { it.copy(nextUp = nextItem.item, stillWatching = stillWatching) }
                            }
                        }
                    }

                    null -> {
                        Timber.v("No next up")
                        // Only starts a lookup, which goes on after this page is closed
                        (state.currentPlaylistItem as? PlaylistItem.Media)?.let {
                            nextSeasonOfferService.onEpisodeFinished(it.item)
                        }
                        navigationManager.goBack()
                    }
                }
            }

        // Variables for tracking segment state
        @VisibleForTesting
        internal var segmentJob: Job? = null
        private val autoSkippedSegments = mutableSetOf<UUID>()
        private val outroShownSegments = mutableSetOf<UUID>()

        /**
         * Cancels listening for segments and clears current segment state
         */
        private fun resetSegmentState() {
            segmentJob?.cancel()
            autoSkippedSegments.clear()
            outroShownSegments.clear()
            _state.update { it.copy(currentSegment = null) }
        }

        /**
         * This sets up a coroutine to periodically check whether the current playback progress is within a media segment (intro, outro, etc)
         */
        private fun listenForSegments(itemId: UUID) {
            segmentJob?.cancel()
            segmentJob =
                viewModelScope.launchIO {
                    val prefs = preferences.appPreferences.playbackPreferences
                    val segments by api.mediaSegmentApi.getItemSegments(itemId)
                    if (segments.items.isNotEmpty()) {
                        while (isActive) {
                            delay(500L)
                            val currentTicks =
                                onMain { player.currentPosition.milliseconds.inWholeTicks }
                            val currentSegment =
                                segments.items
                                    .firstOrNull {
                                        it.type != MediaSegmentType.UNKNOWN && currentTicks >= it.startTicks && currentTicks < it.endTicks
                                    }
                            if (currentSegment != null &&
                                currentSegment.itemId == this@PlaybackViewModel.itemId
                            ) {
                                if (currentSegment.id !=
                                    state.value.currentSegment
                                        ?.segment
                                        ?.id
                                ) {
                                    Timber.d(
                                        "Found media segment for %s: %s, %s",
                                        currentSegment.itemId,
                                        currentSegment.id,
                                        currentSegment.type,
                                    )
                                }
                                if (transition.get() != null) continue
                                val state = state.value

                                if (currentSegment.type == MediaSegmentType.OUTRO &&
                                    prefs.showNextUpWhen == ShowNextUpWhen.DURING_CREDITS &&
                                    state.hasNext &&
                                    outroShownSegments.add(currentSegment.id)
                                ) {
                                    playlistMutex.withLock {
                                        val nextItem = state.nextItem()
                                        // This item's next up is only right until switching to another one starts
                                        if (transition.get() == null && nextItem is PlaylistItem.Media) {
                                            Timber.v("Setting next up during outro to ${nextItem.id}")
                                            _state.update { it.copy(nextUp = nextItem.item) }
                                        }
                                    }
                                } else {
                                    val behavior =
                                        when (currentSegment.type) {
                                            MediaSegmentType.COMMERCIAL -> prefs.skipCommercials
                                            MediaSegmentType.PREVIEW -> prefs.skipPreviews
                                            MediaSegmentType.RECAP -> prefs.skipRecaps
                                            MediaSegmentType.OUTRO -> prefs.skipOutros
                                            MediaSegmentType.INTRO -> prefs.skipIntros
                                            MediaSegmentType.UNKNOWN -> SkipSegmentBehavior.IGNORE
                                        }
                                    withContext(WholphinDispatchers.Main) {
                                        val newSegment =
                                            when (behavior) {
                                                SkipSegmentBehavior.AUTO_SKIP -> {
                                                    if (autoSkippedSegments.add(currentSegment.id)) {
                                                        onMain { player.seekTo(currentSegment.endTicks.ticks.inWholeMilliseconds + 1) }
                                                    }
                                                    MediaSegmentState(currentSegment, true)
                                                }

                                                SkipSegmentBehavior.ASK_TO_SKIP -> {
                                                    MediaSegmentState(
                                                        currentSegment,
                                                        autoSkippedSegments.contains(currentSegment.id),
                                                    )
                                                }

                                                else -> {
                                                    null
                                                }
                                            }
                                        _state.update { it.copy(currentSegment = newSegment) }
                                    }
                                }
                            } else if (currentSegment == null) {
                                _state.update { it.copy(currentSegment = null) }
                            }
                        }
                    }
                }
        }

        fun updateSegment(
            segmentId: UUID?,
            dismissed: Boolean,
        ) {
            viewModelScope.launchDefault {
                val segment = state.value.currentSegment?.segment
                if (segment != null && segment.id == segmentId) {
                    autoSkippedSegments.add(segment.id)
                    if (dismissed) {
                        _state.update { it.copy(currentSegment = it.currentSegment?.copy(interacted = true)) }
                    } else {
                        _state.update { it.copy(currentSegment = null) }
                        onMain { player.seekTo(segment.endTicks.ticks.inWholeMilliseconds + 1) }
                    }
                }
            }
        }

        private fun listenForTranscodeReason(): Job =
            viewModelScope.launchIO {
                state.map { it.currentPlayback }.collectLatest {
                    if (it != null && it.playMethod == PlayMethod.TRANSCODE && it.transcodeInfo == null) {
                        try {
                            var transcodeInfo = it.transcodeInfo
                            while (isActive && transcodeInfo == null) {
                                delay(2.seconds)
                                transcodeInfo =
                                    api.sessionApi
                                        .getSessions(deviceId = deviceInfo.id)
                                        .content
                                        .firstOrNull()
                                        ?.transcodingInfo
                                if (transcodeInfo == null) delay(3.seconds)
                            }
                            Timber.v("transcodeInfo=$transcodeInfo")
                            updateCurrentPlayback { current ->
                                current?.copy(transcodeInfo = transcodeInfo)
                            }
                        } catch (ex: Exception) {
                            if (ex !is CancellationException) {
                                Timber.w(ex, "Exception trying to get session info")
                                updateCurrentPlayback { current ->
                                    current?.copy(transcodeInfo = null)
                                }
                            }
                        }
                    }
                }
            }

        /** Milliseconds from a clock that only moves forward, unlike the time of day which can be corrected */
        @VisibleForTesting
        internal var monotonicClock: () -> Long = SystemClock::elapsedRealtime
        private var lastInteractionMs = monotonicClock()

        /**
         * Tracks interactions with the UI for passout protection
         */
        fun reportInteraction() {
//            Timber.v("reportInteraction")
            lastInteractionMs = monotonicClock()
            playerFactory.sleepExpired = false
        }

        private fun autoPlayEnabled(): Boolean = preferences.appPreferences.playbackPreferences.autoPlayNext

        /** Whether there was an interaction recently enough to assume someone is watching */
        private fun withinProtectionWindow(): Boolean =
            preferences.appPreferences.playbackPreferences.passOutProtectionMs.let {
                it <= 0 || (monotonicClock() - lastInteractionMs) < it
            }

        fun shouldAutoPlayNextUp(): Boolean =
            autoPlayEnabled() &&
                withinProtectionWindow() &&
                state.value.sleepTimer != SleepTimer.EndOfVideo

        private var sleepJob: Job? = null
        private var sleepDeadlineMs = 0L

        /** Pause playback later. Replaces the current timer, if any. */
        fun setSleepTimer(sleepTimer: SleepTimer) {
            Timber.d("Setting sleep timer to %s", sleepTimer)
            sleepJob?.cancel()
            sleepJob =
                when (sleepTimer) {
                    SleepTimer.Off -> {
                        null
                    }

                    is SleepTimer.After -> {
                        val deadline = monotonicClock() + sleepTimer.duration.inWholeMilliseconds
                        sleepDeadlineMs = deadline
                        viewModelScope.launchDefault {
                            // The delay may not count time the device spent asleep
                            while (monotonicClock() < deadline) delay(deadline - monotonicClock())
                            playlistMutex.withLock { expireSleepTimer() }
                        }
                    }

                    SleepTimer.EndOfVideo -> {
                        viewModelScope.launchDefault {
                            playlistMutex.withLock {
                                if (transition.get() == null && onMain { player.playbackState } == Player.STATE_ENDED) {
                                    expireSleepTimer()
                                } else {
                                    // It could be counting down to the next item
                                    _state.update { it.copy(nextUp = null, stillWatching = false) }
                                }
                            }
                        }
                    }
                }
            _state.update { it.copy(sleepTimer = sleepTimer) }
        }

        /** How long until the sleep timer pauses playback, if it is set to a time */
        fun sleepTimeLeft(): Duration? =
            if (state.value.sleepTimer is SleepTimer.After) {
                (sleepDeadlineMs - monotonicClock()).coerceAtLeast(0L).milliseconds
            } else {
                null
            }

        /** Only call while holding [playlistMutex], so that nothing is about to show or play the next item */
        private suspend fun expireSleepTimer() {
            Timber.i("Sleep timer expired")
            onMain {
                playerFactory.sleepExpired = true
                player.pause()
            }
            _state.update { it.copy(sleepTimer = SleepTimer.Off, nextUp = null, stillWatching = false) }
        }

        override fun onPlayWhenReadyChanged(
            playWhenReady: Boolean,
            reason: Int,
        ) {
            if (playWhenReady) {
                // Resumed without a key press, for example from a phone
                playerFactory.sleepExpired = false
                // Still buffering isn't a change of state, so it wouldn't be noticed
                if (player.playbackState == Player.STATE_BUFFERING) trackStalls(Player.STATE_BUFFERING)
            } else {
                qualityPolicy.pauseStall(monotonicClock())
            }
        }

        /** The remembered speed of the item being started, until the player is able to change speed */
        private var pendingSpeed: Float? = null
        private var speedSaveJob: Job? = null

        /** Chosen by hand for something other than an episode, so that the other parts of a film play the same */
        private var carriedSpeed: Float? = null

        private fun canCarrySpeedTo(playlistItem: PlaylistItem): Boolean =
            playlistItem !is PlaylistItem.Intro &&
                playlistItem.item.type != BaseItemKind.EPISODE &&
                playlistItem.item.type !in liveTvKinds

        /** Where to remember the speed for an item, or null if it shouldn't be */
        private fun speedKey(playlistItem: PlaylistItem): String? {
            val item = playlistItem.item
            if (playlistItem is PlaylistItem.Intro || item.type != BaseItemKind.EPISODE) return null
            val userId = serverRepository.currentUser?.id ?: return null
            return item.data.seriesId?.let { "speed.$userId.$it" }
        }

        private suspend fun getStoredSpeed(playlistItem: PlaylistItem): Float? =
            try {
                speedKey(playlistItem)
                    ?.let { keyValueService.get<Float>(it).first() }
                    ?.takeIf { it != 1f && it in playbackSpeedOptions }
            } catch (ex: CancellationException) {
                throw ex
            } catch (ex: Exception) {
                Timber.w(ex, "Could not get the playback speed")
                null
            }

        /**
         * Change the speed of the current item and remember it for the other episodes of its series, or if it isn't an
         * episode, keep it for what is played next on this page
         */
        fun setPlaybackSpeed(speed: Float) {
            pendingSpeed = null
            player.setPlaybackSpeed(speed)
            _state.update { it.copy(playbackSpeed = speed) }
            if (speed == 1f) {
                carriedSpeed = null
            } else if (currentItem.item.type != BaseItemKind.EPISODE) {
                carriedSpeed = speed
            }
            val key = speedKey(currentItem) ?: return
            val previousSave = speedSaveJob
            speedSaveJob =
                viewModelScope.launchIO {
                    previousSave?.join()
                    if (speed == 1f) keyValueService.remove(key) else keyValueService.save(key, speed)
                }
        }

        /**
         * Only call on the main thread
         *
         * @param itemId the item that is able to change speed, which may no longer be the current one
         */
        private fun applyPendingSpeed(itemId: UUID) {
            val speed = pendingSpeed ?: return
            val playback = state.value.currentPlayback
            if (playback?.itemId != itemId) return
            pendingSpeed = null
            Timber.d("Applying remembered speed %s", speed)
            player.setPlaybackSpeed(speed)
            _state.update { it.copy(playbackSpeed = speed) }
            // Anything else only carries on at the speed the viewer just chose
            if (playback.item.type != BaseItemKind.EPISODE) return
            viewModelScope.launchIO {
                showToast(
                    context,
                    context.getString(R.string.avrana_playing_at_speed, formatPlaybackSpeed(speed)),
                    Toast.LENGTH_SHORT,
                )
            }
        }

        /**
         * Play the next item. Calling this twice moves two items, see [autoAdvance] for when an item has finished
         */
        fun playNextUp() {
            viewModelScope.launchDefault {
                playlistMutex.withLock {
                    val state = state.value
                    if (state.hasNext) {
                        startTransition(state.playlistIndex + 1)
                    } else {
                        Timber.w("Attempting to play next, but there are no more items")
                    }
                }
            }
        }

        /**
         * Play what comes after an item that has finished, at most once however many times it is asked for
         *
         * @param fromItemId the finished item, nothing happens if it is no longer the current one
         */
        fun autoAdvance(fromItemId: UUID) {
            viewModelScope.launchDefault {
                playlistMutex.withLock {
                    val state = state.value
                    if (playerFactory.sleepExpired) {
                        Timber.v("Sleep timer expired, not advancing")
                    } else if (transition.get() != null || state.currentPlaylistItem?.id != fromItemId) {
                        Timber.v("Already moved on from %s", fromItemId)
                    } else if (state.hasNext) {
                        startTransition(state.playlistIndex + 1)
                    }
                }
            }
        }

        /** Whether the switch in progress started from a card, see [isFinishedWithCard] */
        @Volatile
        private var leavingCard = false

        /**
         * Whether the video has ended and next up or "Still watching?" is shown, or was until the next item started loading
         *
         * Only call on the main thread
         */
        private fun isFinishedWithCard(): Boolean =
            (state.value.nextUp != null || (transition.get() != null && leavingCard)) &&
                player.playbackState == Player.STATE_ENDED

        /**
         * A request to play while a card is shown for a finished video means to continue, not to start it again
         *
         * Only call on the main thread
         *
         * @return whether it was handled, otherwise the player should play
         */
        private fun continueFromCard(): Boolean {
            val state = state.value
            if (!isFinishedWithCard()) return false
            reportInteraction()
            // Otherwise already continuing
            if (state.nextUp != null) state.currentPlaylistItem?.id?.let(::autoAdvance)
            return true
        }

        fun playPrevious() {
            viewModelScope.launchDefault {
                playlistMutex.withLock {
                    val state = state.value
                    if (state.hasPrevious) {
                        startTransition(state.playlistIndex - 1, step = -1)
                    } else {
                        Timber.w("Attempting to play previous, but there is none")
                    }
                }
            }
        }

        /**
         * Start playing another item of the playlist, replacing any switch still in progress
         *
         * Only call while holding [playlistMutex]
         *
         * @param step where to go from there if the item can't be played
         */
        private fun startTransition(
            index: Int,
            step: Int = 1,
        ) {
            val token = Any()
            leavingCard = state.value.nextUp != null || (leavingCard && transition.get() != null)
            transition.set(token)
            stepDownJob?.cancel()
            val item = state.value.playlist.items[index]
            _state.update { it.copy(nextUp = null, stillWatching = false, playlistIndex = index) }
            playlistJob?.cancel()
            playlistJob =
                viewModelScope.launchDefault {
                    try {
                        startOrShowError(
                            onRetry = { playlistMutex.withLock { startTransition(index, step) } },
                        ) {
                            if (!play(item, 0)) skipUnplayable(token, step)
                        }
                    } finally {
                        // A newer switch has its own token, which isn't this job's to clear
                        transition.compareAndSet(token, null)
                    }
                }
        }

        private suspend fun skipUnplayable(
            token: Any,
            step: Int,
        ) {
            val nowhereToGo =
                playlistMutex.withLock {
                    if (transition.get() !== token) return
                    val index = state.value.playlistIndex + step
                    if (index in state.value.playlist.items.indices) {
                        startTransition(index, step)
                        false
                    } else {
                        Timber.w("Nothing else to play")
                        transition.compareAndSet(token, null)
                    }
                }
            // The previous video is still loaded, and its end was ignored if it came during the switch
            if (nowhereToGo && this::player.isInitialized && onMain { player.playbackState } == Player.STATE_ENDED) {
                onPlaybackEnded(state.value.currentPlaylistItem?.id)
            }
        }

        suspend fun cancelUpNextEpisode() {
            _state.update { it.copy(nextUp = null, stillWatching = false) }
        }

        fun playItemInPlaylist(item: BaseItem) {
            viewModelScope.launchDefault {
                playlistMutex.withLock {
                    val state = state.value
                    val index = state.playlist.items.indexOfFirst { it.id == item.id }
                    if (index in state.playlist.items.indices) {
                        startTransition(index)
                    } else {
                        Timber.w("Item not found in playlist %s", item.id)
                        return@launchDefault
                    }
                }
            }
        }

        override fun onTracksChanged(tracks: Tracks) {
            updateCurrentPlayback {
                it?.copy(
                    tracks = checkForSupport(tracks),
                )
            }
        }

        override fun onCues(cueGroup: CueGroup) {
            _state.update { it.copy(subtitleCues = cueGroup.cues) }
        }

        override fun onPlayerError(error: PlaybackException) {
            Timber.e(error, "Playback error")
            if (error.isConnectionLost) {
                recoverConnection(error)
                return
            }
            if (canUndoStepDown && appliedAutomaticMaxBitrate != null && transition.get() == null) {
                undoStepDown()
                return
            }
            viewModelScope.launch(WholphinDispatchers.Main + ExceptionHandler()) {
                state.value.currentPlayback?.let {
                    when (it.playMethod) {
                        PlayMethod.TRANSCODE -> {
                            val positionMs = player.currentPosition
                            showError(LoadingState.Error(context.getString(R.string.playback_error))) {
                                startOrShowError { reloadFrom(positionMs, convert = true) }
                            }
                        }

                        PlayMethod.DIRECT_STREAM, PlayMethod.DIRECT_PLAY -> {
                            Timber.w("Playback error during ${it.playMethod}, falling back to transcoding")
                            directPlayFailedFor = currentItem.id
                            val positionMs = player.currentPosition
                            startOrShowError { reloadFrom(positionMs, convert = true) }
                        }
                    }
                }
            }
        }

        /** The lowered quality can't be played, but the original could, so go back to that for the rest of the item */
        private fun undoStepDown() {
            Timber.w("Playback error after lowering the quality, going back to the original")
            canUndoStepDown = false
            automaticMaxBitrate = null
            val positionMs = player.currentPosition
            val wasPlaying = player.playWhenReady
            viewModelScope.launch(WholphinDispatchers.Main + ExceptionHandler()) {
                startOrShowError(
                    onRetry = { startOrShowError { reloadFrom(positionMs, convert = false) } },
                ) {
                    reloadFrom(positionMs, convert = false, play = wasPlaying)
                }
            }
        }

        /**
         * Request the current item again after an error
         *
         * @param convert whether the server has to convert it, otherwise only if the device can't play it as is
         */
        private suspend fun reloadFrom(
            positionMs: Long,
            convert: Boolean,
            play: Boolean = true,
        ) {
            val currentPlayback = state.value.currentPlayback
            val error =
                changeStreams(
                    item = currentItem.item,
                    sourceId = currentPlayback?.mediaSourceInfo?.id,
                    audioIndex = currentPlayback?.audioIndex,
                    subtitleIndex = currentPlayback?.subtitleIndex,
                    positionMs = positionMs,
                    enableDirectPlay = !convert && canPlayDirectly(),
                    enableDirectStream = !convert && !forceTranscoding,
                )
            if (error != null) throw NoStreamException(error)
            onMain { if (play) prepareAndPlay() else player.prepare() }
        }

        /**
         * Avrana: the video itself is fine, so wait for the network to come back and carry on from the same place,
         * instead of asking the server to convert it
         */
        private fun recoverConnection(error: PlaybackException) {
            val item = currentItem
            viewModelScope.launch(WholphinDispatchers.Main + ExceptionHandler()) {
                if (connectionRetries < MAX_CONNECTION_RETRIES) {
                    connectionRetries++
                    Timber.w("Connection lost, attempt %s to resume", connectionRetries)
                    delay(connectionRetries * 2_000L)
                    if (currentItem === item) player.prepare()
                } else {
                    showError(LoadingState.Error(exception = error)) {
                        _state.update { it.copy(loading = LoadingState.Success) }
                        onMain {
                            player.prepare()
                            player.play()
                        }
                    }
                }
            }
        }

        fun release() {
            Timber.v("release")
            setSleepTimer(SleepTimer.Off)
            playlistJob?.cancel()
            stepDownJob?.cancel()
            stallJob?.cancel()
            disconnectPlayer()
            activityListener = null
            // It was about this player, and must not keep the next one from resuming, such as the slideshow's
            playerFactory.sleepExpired = false
        }

        fun subscribeToWebSocket() {
            subscribeJob?.cancel()
            try {
                subscribeJob =
                    viewModelScope.launch {
                        coroutineScope {
                            api.webSocket
                                .subscribe<PlaystateMessage>()
                                .onEach { message ->
                                    message.data?.let { request ->
                                        Timber.v("Received playstate request: %s", request)
                                        withContext(WholphinDispatchers.Main) {
                                            handlePlaystateRequest(request)
                                        }
                                    }
                                }.catch { ex ->
                                    Timber.e(ex, "Error in websocket subscription")
                                }.launchIn(this)
                        }
                    }
            } catch (ex: CancellationException) {
                throw ex
            } catch (ex: Exception) {
                Timber.e(ex, "Error in playback websocket subscription")
                if (viewModelScope.isActive) {
                    subscribeToWebSocket()
                }
            }
        }

        @VisibleForTesting
        internal suspend fun handlePlaystateRequest(request: PlaystateRequest) =
            withContext(WholphinDispatchers.Main) {
                // Someone is there, even if not using the remote
                if (request.command != PlaystateCommand.PAUSE) playerFactory.sleepExpired = false
                when (request.command) {
                    PlaystateCommand.STOP -> {
                        release()
                        navigationManager.goBack()
                    }

                    PlaystateCommand.PAUSE -> {
                        player.pause()
                    }

                    PlaystateCommand.UNPAUSE -> {
                        if (!continueFromCard()) player.play()
                    }

                    PlaystateCommand.NEXT_TRACK -> {
                        playNextUp()
                    }

                    PlaystateCommand.PREVIOUS_TRACK -> {
                        playPrevious()
                    }

                    PlaystateCommand.SEEK -> {
                        request.seekPositionTicks?.ticks?.let {
                            player.seekTo(it.inWholeMilliseconds)
                        }
                    }

                    PlaystateCommand.REWIND -> {
                        player.seekBack(
                            preferences.appPreferences.playbackPreferences.skipBackMs.milliseconds,
                        )
                    }

                    PlaystateCommand.FAST_FORWARD -> {
                        player.seekForward(
                            preferences.appPreferences.playbackPreferences.skipForwardMs.milliseconds,
                        )
                    }

                    PlaystateCommand.PLAY_PAUSE -> {
                        if (!continueFromCard()) Util.handlePlayPauseButtonAction(player)
                    }
                }
            }

        /**
         * Atomically update [currentMediaInfo]
         */
        internal suspend fun updateCurrentMedia(block: (CurrentMediaInfo) -> CurrentMediaInfo) =
            withContext(WholphinDispatchers.Default) {
                _state.update {
                    it.copy(currentMediaInfo = block.invoke(it.currentMediaInfo))
                }
            }

        private fun updateDecoder(
            decoderName: String,
            type: MediaType,
        ) {
            val itemId = state.value.currentPlayback?.itemId
            viewModelScope.launchDefault {
                val codecInfo =
                    MediaCodecList(MediaCodecList.ALL_CODECS)
                        .codecInfos
                        .firstOrNull { !it.isEncoder && it.name == decoderName }
                val decoderString =
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        if (codecInfo?.isHardwareAccelerated == true) {
                            "$decoderName (HW)"
                        } else {
                            decoderName
                        }
                    } else {
                        decoderName
                    }
                updateCurrentPlayback {
                    when (type) {
                        MediaType.VIDEO -> it?.copy(videoDecoder = decoderString)
                        MediaType.AUDIO -> it?.copy(audioDecoder = decoderString)
                        else -> throw IllegalArgumentException("Unsupported type: $type")
                    }
                }
                // Without a decoder, the audio is passed through and can't change speed
                if (type == MediaType.AUDIO && itemId != null) onMain { applyPendingSpeed(itemId) }
            }
        }

        override fun onVideoDecoderInitialized(
            eventTime: AnalyticsListener.EventTime,
            decoderName: String,
            initializedTimestampMs: Long,
            initializationDurationMs: Long,
        ) {
            Timber.v("onVideoDecoderInitialized: decoder=$decoderName")
            updateDecoder(decoderName, MediaType.VIDEO)
        }

        override fun onVideoDisabled(
            eventTime: AnalyticsListener.EventTime,
            decoderCounters: DecoderCounters,
        ) {
            Timber.d("onVideoDisabled")
            updateCurrentPlayback { it?.copy(videoDecoder = null) }
        }

        override fun onVideoInputFormatChanged(
            eventTime: AnalyticsListener.EventTime,
            format: Format,
            decoderReuseEvaluation: DecoderReuseEvaluation?,
        ) {
            decoderReuseEvaluation?.let { decoder ->
                if (decoder.result != DecoderReuseEvaluation.REUSE_RESULT_NO) {
                    Timber.d("onVideoInputFormatChanged: decoder=${decoder.decoderName}")
                    updateDecoder(decoder.decoderName, MediaType.VIDEO)
                }
            }
        }

        override fun onAudioDecoderInitialized(
            eventTime: AnalyticsListener.EventTime,
            decoderName: String,
            initializedTimestampMs: Long,
            initializationDurationMs: Long,
        ) {
            Timber.d("decoder: onAudioDecoderInitialized: decoder=$decoderName")
            updateDecoder(decoderName, MediaType.AUDIO)
        }

        override fun onAudioInputFormatChanged(
            eventTime: AnalyticsListener.EventTime,
            format: Format,
            decoderReuseEvaluation: DecoderReuseEvaluation?,
        ) {
            decoderReuseEvaluation?.let { decoder ->
                if (decoder.result != DecoderReuseEvaluation.REUSE_RESULT_NO) {
                    Timber.d("decoder: onAudioInputFormatChanged: decoder=${decoder.decoderName}")
                    updateDecoder(decoder.decoderName, MediaType.AUDIO)
                }
            }
        }

        override fun onAudioDisabled(
            eventTime: AnalyticsListener.EventTime,
            decoderCounters: DecoderCounters,
        ) {
            Timber.d("decoder: onAudioDisabled")
            updateCurrentPlayback { it?.copy(audioDecoder = null) }
        }

        private var subtitleDelaySaveJob: Job? = null

        fun updateSubtitleDelay(delta: Duration) {
            subtitleDelaySaveJob?.cancel()
            updateCurrentPlayback {
                it?.let {
                    val newDelay = it.subtitleDelay + delta
                    val result = it.copy(subtitleDelay = it.subtitleDelay + delta)
                    subtitleDelaySaveJob =
                        viewModelScope.launchIO {
                            // Debounce & save
                            state.value.currentItemPlayback?.let { item ->
                                delay(1500)
                                itemPlaybackRepository.saveTrackModifications(
                                    item.itemId,
                                    item.subtitleIndex,
                                    newDelay,
                                )
                            }
                        }
                    result
                }
            }
        }

        suspend fun loadSubtitleDelay() {
            state.value.currentPlayback?.let {
                if (it.subtitleIndexEnabled) {
                    val result =
                        itemPlaybackRepository.getTrackModifications(it.item.id, it.subtitleIndex)
                    if (result != null) {
                        Timber.v(
                            "Loading subtitle delay %s for track=%s, itemId=%s",
                            result.delayMs,
                            it.subtitleIndex,
                            it.item.id,
                        )
                        updateCurrentPlayback { it?.copy(subtitleDelay = result.delayMs.milliseconds) }
                    }
                }
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            screensaverService.keepScreenOn(isPlaying)
        }

        override fun onAvailableCommandsChanged(availableCommands: Player.Commands) {
            val player = this@PlaybackViewModel.player
            if (availableCommands.contains(Player.COMMAND_PREPARE) && player is MpvPlayer) {
                // MpvPlayer is initialized, so configure subtitles
                Timber.i("Applying subtitle config to MPV")
                viewModelScope.launchDefault {
                    val configuration = context.resources.configuration
                    val density = Density(context.resources.displayMetrics.density)
                    preferences.appPreferences.interfacePreferences.subtitlesPreferences.applyToMpv(
                        configuration,
                        density,
                    )
                }
            }
        }

        fun updateDensity(density: Density) {
            Timber.d("Density changed")
            viewModelScope.launchDefault {
                val availableCommands = onMain { player.availableCommands }
                if (availableCommands.contains(Player.COMMAND_PREPARE) && player is MpvPlayer) {
                    Timber.i("Applying density change for subtitle config to MPV")
                    val configuration = context.resources.configuration
                    preferences.appPreferences.interfacePreferences.subtitlesPreferences.applyToMpv(
                        configuration,
                        density,
                    )
                }
            }
        }

        override fun onBandwidthEstimate(
            eventTime: AnalyticsListener.EventTime,
            totalLoadTimeMs: Int,
            totalBytesLoaded: Long,
            bitrateEstimate: Long,
        ) {
            Timber.v(
                "onBandwidthEstimate: totalLoadTimeMs=%s, totalBytesLoaded=%s, bitrateEstimate=%s",
                totalLoadTimeMs,
                totalBytesLoaded,
                bitrateEstimate,
            )
            if (totalLoadTimeMs > 0 && totalBytesLoaded > 0) {
                _state.update {
                    it.copy(
                        analyticsState =
                            it.analyticsState.copy(
                                bitrate = formatBitrate((totalBytesLoaded.toDouble() / (totalLoadTimeMs / 1000.0) * 8).roundToInt()),
                                bitrateEstimate = formatBitrate(bitrateEstimate.toInt()),
                            ),
                    )
                }
            }
        }

        override fun onDroppedVideoFrames(
            eventTime: AnalyticsListener.EventTime,
            droppedFrames: Int,
            elapsedMs: Long,
        ) {
            _state.update {
                it.copy(
                    analyticsState =
                        it.analyticsState.copy(
                            droppedFrames = it.analyticsState.droppedFrames + droppedFrames,
                        ),
                )
            }
        }
    }

private const val MAX_CONNECTION_RETRIES = 4

private val liveTvKinds =
    setOf(BaseItemKind.TV_CHANNEL, BaseItemKind.LIVE_TV_CHANNEL, BaseItemKind.TV_PROGRAM, BaseItemKind.LIVE_TV_PROGRAM)

/** Whether playback stopped because the server couldn't be reached, rather than because of the video */
internal val PlaybackException.isConnectionLost: Boolean
    get() =
        errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
            errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
