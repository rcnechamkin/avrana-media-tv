package com.github.damontecres.wholphin.ui.playback

import android.content.Context
import android.os.Looper
import android.widget.Toast
import androidx.media3.common.AudioAttributes
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.Size
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.SinglePeriodTimeline
import com.github.damontecres.wholphin.data.ItemPlaybackDao
import com.github.damontecres.wholphin.data.ItemPlaybackRepository
import com.github.damontecres.wholphin.data.ServerRepository
import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.data.model.JellyfinServer
import com.github.damontecres.wholphin.data.model.JellyfinUser
import com.github.damontecres.wholphin.data.model.Playlist
import com.github.damontecres.wholphin.data.model.PlaylistItem
import com.github.damontecres.wholphin.data.model.SeriesTrackChoiceType
import com.github.damontecres.wholphin.data.model.ServerUserConfig
import com.github.damontecres.wholphin.preferences.AppPreference
import com.github.damontecres.wholphin.preferences.AppPreferences
import com.github.damontecres.wholphin.preferences.AppPreferencesSerializer
import com.github.damontecres.wholphin.preferences.PlaybackPreferences
import com.github.damontecres.wholphin.preferences.ShowNextUpWhen
import com.github.damontecres.wholphin.preferences.SkipSegmentBehavior
import com.github.damontecres.wholphin.preferences.UserPreferences
import com.github.damontecres.wholphin.preferences.updatePlaybackPreferences
import com.github.damontecres.wholphin.services.DatePlayedService
import com.github.damontecres.wholphin.services.DeviceProfileService
import com.github.damontecres.wholphin.services.ImageUrlService
import com.github.damontecres.wholphin.services.KeyValueService
import com.github.damontecres.wholphin.services.MusicService
import com.github.damontecres.wholphin.services.NavigationManager
import com.github.damontecres.wholphin.services.NextSeasonOfferService
import com.github.damontecres.wholphin.services.PlayerCreation
import com.github.damontecres.wholphin.services.PlayerFactory
import com.github.damontecres.wholphin.services.PlaylistCreationResult
import com.github.damontecres.wholphin.services.PlaylistCreator
import com.github.damontecres.wholphin.services.RefreshRateService
import com.github.damontecres.wholphin.services.ScreensaverService
import com.github.damontecres.wholphin.services.StreamChoiceReason
import com.github.damontecres.wholphin.services.StreamChoiceResult
import com.github.damontecres.wholphin.services.StreamChoiceService
import com.github.damontecres.wholphin.services.UserPreferencesService
import com.github.damontecres.wholphin.test.InMemoryPreferences
import com.github.damontecres.wholphin.test.TestTracks
import com.github.damontecres.wholphin.test.episode
import com.github.damontecres.wholphin.test.movie
import com.github.damontecres.wholphin.test.playlist
import com.github.damontecres.wholphin.ui.nav.Destination
import com.github.damontecres.wholphin.ui.successQueryResult
import com.github.damontecres.wholphin.ui.successResponse
import com.github.damontecres.wholphin.util.LoadingState
import com.github.damontecres.wholphin.util.WholphinDispatchers
import com.github.damontecres.wholphin.util.configure
import com.github.damontecres.wholphin.util.reset
import io.mockk.clearMocks
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import io.mockk.verifyOrder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.libraryApi
import org.jellyfin.sdk.api.client.extensions.mediaInfoApi
import org.jellyfin.sdk.api.client.extensions.mediaSegmentApi
import org.jellyfin.sdk.api.client.extensions.videoApi
import org.jellyfin.sdk.api.operations.LibraryApi
import org.jellyfin.sdk.api.operations.MediaInfoApi
import org.jellyfin.sdk.api.operations.MediaSegmentApi
import org.jellyfin.sdk.api.operations.VideoApi
import org.jellyfin.sdk.model.DeviceInfo
import org.jellyfin.sdk.model.UUID
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.MediaSegmentDto
import org.jellyfin.sdk.model.api.MediaSegmentDtoQueryResult
import org.jellyfin.sdk.model.api.MediaSegmentType
import org.jellyfin.sdk.model.api.MediaSourceInfo
import org.jellyfin.sdk.model.api.MediaStreamType
import org.jellyfin.sdk.model.api.PlayMethod
import org.jellyfin.sdk.model.api.PlaybackErrorCode
import org.jellyfin.sdk.model.api.PlaybackInfoDto
import org.jellyfin.sdk.model.api.PlaybackInfoResponse
import org.jellyfin.sdk.model.api.PlaystateCommand
import org.jellyfin.sdk.model.api.PlaystateRequest
import org.jellyfin.sdk.model.extensions.inWholeTicks
import org.jellyfin.sdk.model.extensions.ticks
import org.junit.After
import org.junit.Assert
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import timber.log.Timber
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [30])
class PlaybackViewModelTests {
    private val testDispatcher = StandardTestDispatcher()

    private val mockContext = mockk<Context>(relaxed = true)
    private val mockApi = mockk<ApiClient>(relaxed = true)
    private val mockNavigationManager = mockk<NavigationManager>(relaxed = true)
    private val mockPlaylistCreator = mockk<PlaylistCreator>(relaxed = true)
    private val mockItemPlaybackDao = mockk<ItemPlaybackDao>(relaxed = true)
    private val mockServerRepository = mockk<ServerRepository>(relaxed = true)
    private val mockItemPlaybackRepository = mockk<ItemPlaybackRepository>(relaxed = true)
    private val mockPlayerFactory = mockk<PlayerFactory>()
    private val mockDatePlayedService = mockk<DatePlayedService>(relaxed = true)
    private val mockDeviceInfo = mockk<DeviceInfo>(relaxed = true)
    private val mockDeviceProfileService = mockk<DeviceProfileService>(relaxed = true)
    private val mockRefreshRateService = mockk<RefreshRateService>(relaxed = true)
    private val mockStreamChoiceService = mockk<StreamChoiceService>(relaxed = true)
    private val mockUserPreferencesService = mockk<UserPreferencesService>(relaxed = true)
    private val mockImageUrlService = mockk<ImageUrlService>(relaxed = true)
    private val mockScreensaverService = mockk<ScreensaverService>(relaxed = true)
    private val mockMusicService = mockk<MusicService>(relaxed = true)
    private val mockNextSeasonOfferService = mockk<NextSeasonOfferService>(relaxed = true)

    private val keyValueService = KeyValueService(InMemoryPreferences())
    private var sleepExpired = false

    private val mockLibraryApi = mockk<LibraryApi>()
    private val mockMediaInfoApi = mockk<MediaInfoApi>()
    private val mockVideosApi = mockk<VideoApi>()
    private val mockMediaSegmentsApi = mockk<MediaSegmentApi>()
    private val mockPlayer = mockk<Player>(relaxed = true)

    fun create(destination: Destination): PlaybackViewModel =
        PlaybackViewModel(
            context = mockContext,
            api = mockApi,
            navigationManager = mockNavigationManager,
            playlistCreator = mockPlaylistCreator,
            itemPlaybackDao = mockItemPlaybackDao,
            serverRepository = mockServerRepository,
            itemPlaybackRepository = mockItemPlaybackRepository,
            playerFactory = mockPlayerFactory,
            datePlayedService = mockDatePlayedService,
            deviceInfo = mockDeviceInfo,
            deviceProfileService = mockDeviceProfileService,
            refreshRateService = mockRefreshRateService,
            streamChoiceService = mockStreamChoiceService,
            userPreferencesService = mockUserPreferencesService,
            imageUrlService = mockImageUrlService,
            screensaverService = mockScreensaverService,
            musicService = mockMusicService,
            keyValueService = keyValueService,
            nextSeasonOfferService = mockNextSeasonOfferService,
            destination = destination,
        )

    private fun setupPreferences(block: PlaybackPreferences.Builder.() -> Unit) {
        val appPrefs = AppPreferences.getDefaultInstance().updatePlaybackPreferences(block)
        val prefs = UserPreferences(appPrefs, null)
        coEvery { mockUserPreferencesService.getCurrent() } returns prefs
    }

    private val serverId = UUID.randomUUID()
    private val userId = UUID.randomUUID()
    private val server =
        JellyfinServer(serverId, "test server", "http://localhost:8096", "10.11.11")
    private val user =
        JellyfinUser(
            rowId = 1,
            id = userId,
            serverId = serverId,
            name = "test-user",
            accessToken = "token",
            pin = "1234",
        )
    private val userDto =
        ServerUserConfig(
            id = userId,
            name = "test-user",
        )

    private val mediaSource =
        TestTracks
            .Builder()
            .addVideo()
            .addAudio()
            .addSubtitle()
            .buildMediaSourceInfo()

    private val playSessionId = "playsessionid12345"
    private val videoStreamUrl = "http://localhost:8096/video/stream"

    @OptIn(ExperimentalCoroutinesApi::class)
    @Before
    fun setUp() {
        WholphinDispatchers.configure(testDispatcher)

        // Needs a real context
        mockkStatic(Toast::class)
        every { Toast.makeText(any(), any<CharSequence>(), any()) } returns mockk(relaxed = true)

        every { mockApi.libraryApi } returns mockLibraryApi
        every { mockApi.mediaInfoApi } returns mockMediaInfoApi
        every { mockApi.videoApi } returns mockVideosApi
        every { mockApi.mediaSegmentApi } returns mockMediaSegmentsApi

        coEvery { mockMediaInfoApi.getPostedPlaybackInfo(any(), any()) } returns
            successResponse(
                PlaybackInfoResponse(
                    mediaSources = listOf(mediaSource),
                    playSessionId = playSessionId,
                ),
            )

        every {
            mockVideosApi.getVideoStreamUrl(
                itemId = any(),
                mediaSourceId = mediaSource.id,
                static = true,
                tag = mediaSource.eTag,
                playSessionId = playSessionId,
            )
        } returns videoStreamUrl

        coEvery { mockServerRepository.currentUser } returns user
        coEvery { mockServerRepository.currentUserDto } returns userDto

        coEvery { mockItemPlaybackDao.getItem(user, any()) } returns null
        coEvery { mockStreamChoiceService.chooseSource(any(), any()) } returns mediaSource
        coEvery {
            mockStreamChoiceService.getSeriesTrackChoices(
                any<BaseItemDto>(),
                any<SeriesTrackChoiceType>(),
            )
        } returns emptyList()
        coEvery { mockPlayerFactory.createVideoPlayer(any(), any()) } returns
            PlayerCreation(mockPlayer)
        every { mockPlayerFactory.sleepExpired } answers { sleepExpired }
        every { mockPlayerFactory.sleepExpired = any() } answers { sleepExpired = firstArg() }
        every { mockPlayerFactory.createMediaSession(any()) } returns mockk(relaxed = true)

        coEvery {
            mockStreamChoiceService.chooseAudioStream(
                source = mediaSource,
                any(),
                any(),
                any(),
                any(),
            )
        } returns
            StreamChoiceResult(
                mediaSource.mediaStreams!!.first { it.type == MediaStreamType.AUDIO },
                StreamChoiceReason.Unknown,
            )

        coEvery {
            mockStreamChoiceService.chooseSubtitleStream(
                item = any(),
                source = mediaSource,
                audioStream = any(),
                itemPlayback = any(),
                stc = any(),
                prefs = any(),
            )
        } returns
            StreamChoiceResult(
                mediaSource.mediaStreams!!.first { it.type == MediaStreamType.SUBTITLE },
                StreamChoiceReason.Unknown,
            )
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @After
    fun tearDown() {
        WholphinDispatchers.reset()
        unmockkStatic(Toast::class)
    }

    // Test data
    val playlist = playlist()
    val movie = movie(name = "Test Movie 1")
    val movie2 = movie(name = "Test Movie 2")
    val movie3 = movie(name = "Test Movie 3")
    val intro = movie(name = "Test Intro")
    val playlistItems =
        Playlist.fromMedia(listOf(BaseItem(movie), BaseItem(movie2), BaseItem(movie3)))
    val introSegmentMovie2 =
        MediaSegmentDto(
            id = UUID.randomUUID(),
            itemId = movie2.id,
            type = MediaSegmentType.INTRO,
            startTicks = 5.seconds.inWholeTicks,
            endTicks = 10.seconds.inWholeTicks,
        )
    val segments =
        MediaSegmentDtoQueryResult(
            items = listOf(introSegmentMovie2),
            totalRecordCount = 1,
            startIndex = 0,
        )
    // END test data

    /**
     * Create the [PlaybackViewModel] and wait for its init job to complete
     *
     * Throws an exception if the job throws one
     */
    @OptIn(InternalCoroutinesApi::class)
    private suspend fun TestScope.createViewModel(destination: Destination): PlaybackViewModel {
        val viewModel = create(destination)
        testScheduler.advanceUntilIdle()
        viewModel.initJob.join()
        viewModel.initJob
            .getCancellationException()
            .cause
            ?.let { throw it }
        return viewModel
    }

    @Test
    fun `Direct play includes the opened live stream ID`() =
        runTest(testDispatcher) {
            setupPreferences { cinemaMode = false }
            val liveStreamId = "opened-live-stream"
            val liveSource = mediaSource.copy(liveStreamId = liveStreamId)
            coEvery { mockLibraryApi.getItem(movie.id) } returns successResponse(movie)
            coEvery { mockMediaInfoApi.getPostedPlaybackInfo(any(), any()) } returns
                successResponse(
                    PlaybackInfoResponse(
                        mediaSources = listOf(liveSource),
                        playSessionId = playSessionId,
                    ),
                )
            every {
                mockVideosApi.getVideoStreamUrl(
                    itemId = movie.id,
                    mediaSourceId = liveSource.id,
                    liveStreamId = liveSource.liveStreamId,
                    static = true,
                    tag = liveSource.eTag,
                    playSessionId = playSessionId,
                )
            } returns videoStreamUrl

            createViewModel(Destination.Playback(movie.id, 0L))

            val mediaItem = slot<MediaItem>()
            verify(exactly = 1) { mockPlayer.setMediaItem(capture(mediaItem), any<Long>()) }
            val playbackUri = mediaItem.captured.localConfiguration?.uri
            Assert.assertEquals(videoStreamUrl, playbackUri.toString())
            verify(exactly = 1) {
                mockVideosApi.getVideoStreamUrl(
                    itemId = movie.id,
                    mediaSourceId = liveSource.id,
                    liveStreamId = liveStreamId,
                    static = true,
                    tag = liveSource.eTag,
                    playSessionId = playSessionId,
                )
            }
        }

    @Test
    fun `Play intro first`() =
        runTest(testDispatcher) {
            setupPreferences {
                cinemaMode = true
            }
            coEvery { mockLibraryApi.getItem(movie.id) } returns successResponse(movie)
            coEvery { mockLibraryApi.getIntros(movie.id, any()) } returns
                successQueryResult(listOf(intro))

            val viewModel = createViewModel(Destination.Playback(movie.id, 0L))

            val mediaItem = slot<MediaItem>()
            verify(exactly = 1) { mockPlayer.setMediaItem(capture(mediaItem), any<Long>()) }
            // Should be playing the intro
            Assert.assertEquals(intro.id.toString(), mediaItem.captured.mediaId)
            val state = viewModel.state.value
            Assert.assertEquals(LoadingState.Success, state.loading)
            Assert.assertEquals(mediaSource.id, state.currentMediaInfo.sourceId)
        }

    @Test
    fun `Play two intros first`() =
        runTest(testDispatcher) {
            val movie = movie()
            val intro = movie()
            val intro2 = movie()
            setupPreferences {
                cinemaMode = true
            }
            coEvery { mockLibraryApi.getItem(movie.id) } returns successResponse(movie)
            coEvery { mockLibraryApi.getIntros(movie.id, any()) } returns
                successQueryResult(listOf(intro, intro2))

            val viewModel = createViewModel(Destination.Playback(movie.id, 0L))

            val mediaItem = slot<MediaItem>()
            verify(exactly = 1) { mockPlayer.setMediaItem(capture(mediaItem), any<Long>()) }
            // Should be playing the first intro
            Assert.assertEquals(intro.id.toString(), mediaItem.captured.mediaId)
            val state = viewModel.state.value
            Assert.assertEquals(LoadingState.Success, state.loading)
            Assert.assertEquals(mediaSource.id, state.currentMediaInfo.sourceId)
            val playlist = state.playlist.items
            Assert.assertEquals(2, playlist.size)
            Assert.assertEquals(intro.id, playlist[0].id)
            Assert.assertEquals(intro2.id, playlist[1].id)
        }

    @Test
    fun `A server that can't be reached shows an error that can be retried`() =
        runTest(testDispatcher) {
            setupPreferences { cinemaMode = false }
            coEvery { mockLibraryApi.getItem(movie.id) } throws java.net.ConnectException()

            val viewModel = createViewModel(Destination.Playback(movie.id, 0L))
            Assert.assertTrue(viewModel.state.value.loading is LoadingState.Error)

            coEvery { mockLibraryApi.getItem(movie.id) } returns successResponse(movie)
            viewModel.retryPlayback()
            testScheduler.advanceUntilIdle()
            Assert.assertEquals(LoadingState.Success, viewModel.state.value.loading)
            verify(exactly = 1) { mockPlayer.setMediaItem(any(), any<Long>()) }
        }

    @Test
    fun `A lost connection resumes the same video instead of converting it`() =
        runTest(testDispatcher) {
            setupPreferences { cinemaMode = false }
            coEvery { mockLibraryApi.getItem(movie.id) } returns successResponse(movie)
            val viewModel = createViewModel(Destination.Playback(movie.id, 0L))
            clearMocks(mockPlayer, answers = false)
            val lost =
                PlaybackException("lost", null, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED)

            repeat(4) {
                viewModel.onPlayerError(lost)
                testScheduler.advanceUntilIdle()
            }
            verify(exactly = 4) { mockPlayer.prepare() }
            verify(exactly = 0) { mockPlayer.setMediaItem(any(), any<Long>()) }
            Assert.assertEquals(LoadingState.Success, viewModel.state.value.loading)

            // Then it gives up and says so
            viewModel.onPlayerError(lost)
            testScheduler.advanceUntilIdle()
            Assert.assertTrue(viewModel.state.value.loading is LoadingState.Error)

            viewModel.retryPlayback()
            testScheduler.advanceUntilIdle()
            Assert.assertEquals(LoadingState.Success, viewModel.state.value.loading)
            verify(exactly = 5) { mockPlayer.prepare() }
        }

    @Test
    fun `Don't play intro`() =
        runTest(testDispatcher) {
            val movie = movie()
            setupPreferences {
                cinemaMode = false
            }
            coEvery { mockLibraryApi.getItem(movie.id) } returns successResponse(movie)

            val viewModel = createViewModel(Destination.Playback(movie.id, 0L))

            coVerify(exactly = 0) { mockLibraryApi.getIntros(any(), any()) }
            val mediaItem = slot<MediaItem>()
            verify(exactly = 1) { mockPlayer.setMediaItem(capture(mediaItem), any<Long>()) }
            Assert.assertEquals(movie.id.toString(), mediaItem.captured.mediaId)
            viewModel.state.value.also { state ->
                Assert.assertEquals(LoadingState.Success, state.loading)
                Assert.assertEquals(mediaSource.id, state.currentMediaInfo.sourceId)
            }
        }

    private fun setupForPlaylist() {
        coEvery { mockLibraryApi.getItem(playlist.id, any()) } returns
            successResponse(playlist)
        coEvery {
            mockPlaylistCreator.createFrom(
                item = playlist,
                startIndex = any(),
                sortAndDirection = any(),
                shuffled = any(),
                recursive = any(),
                filter = any(),
            )
        } returns PlaylistCreationResult.Success(playlistItems)
    }

    @Test
    fun `Play next up`() =
        runTest(testDispatcher) {
            setupForPlaylist()

            val viewModel = createViewModel(Destination.PlaybackList(playlist.id))

            viewModel.state.value.also { state ->
                Assert.assertEquals(playlistItems.items, state.playlist.items)
                Assert.assertEquals(0, state.playlistIndex)
            }

            viewModel.playNextUp()
            testScheduler.advanceUntilIdle()

            viewModel.state.value.also { state ->
                Assert.assertEquals(1, state.playlistIndex)
            }

            val mediaItem = slot<MediaItem>()
            val mediaItem2 = slot<MediaItem>()
            verifyOrder {
                mockPlayer.setMediaItem(capture(mediaItem), any<Long>())
                mockPlayer.setMediaItem(capture(mediaItem2), any<Long>())
            }
            Assert.assertEquals(movie.id.toString(), mediaItem.captured.mediaId)
            Assert.assertEquals(movie2.id.toString(), mediaItem2.captured.mediaId)
        }

    @Test
    fun `Play previous`() =
        runTest(testDispatcher) {
            setupForPlaylist()

            val viewModel = createViewModel(Destination.PlaybackList(playlist.id))

            viewModel.state.value.also { state ->
                Assert.assertEquals(playlistItems.items, state.playlist.items)
                Assert.assertEquals(0, state.playlistIndex)
            }

            viewModel.playNextUp()
            testScheduler.advanceUntilIdle()
            viewModel.playNextUp()
            testScheduler.advanceUntilIdle()

            viewModel.state.value.also { state ->
                Assert.assertEquals(2, state.playlistIndex)
            }

            viewModel.playPrevious()
            testScheduler.advanceUntilIdle()

            viewModel.state.value.also { state ->
                Assert.assertEquals(1, state.playlistIndex)
            }

            val mediaItems = mutableListOf<MediaItem>()
            verify(exactly = 4) {
                mockPlayer.setMediaItem(withArg { mediaItems.add(it) }, any<Long>())
            }
            Assert.assertEquals(4, mediaItems.size)
            Assert.assertEquals(movie.id.toString(), mediaItems[0].mediaId)
            Assert.assertEquals(movie2.id.toString(), mediaItems[1].mediaId)
            Assert.assertEquals(movie3.id.toString(), mediaItems[2].mediaId)
            Assert.assertEquals(movie2.id.toString(), mediaItems[3].mediaId)
        }

    @OptIn(InternalCoroutinesApi::class)
    @Test
    fun `Show next up at end of playback`() =
        runTest(testDispatcher) {
            setupForPlaylist()
            setupPreferences {
                showNextUpWhen = ShowNextUpWhen.END_OF_PLAYBACK
            }

            val viewModel = createViewModel(Destination.PlaybackList(playlist.id))

            viewModel.state.value.also { state ->
                Assert.assertEquals(playlistItems.items, state.playlist.items)
                Assert.assertEquals(0, state.playlistIndex)
                Assert.assertNull(state.nextUp)
            }

            viewModel.onPlaybackStateChanged(Player.STATE_ENDED)
            testScheduler.advanceUntilIdle()

            viewModel.state.value.also { state ->
                Assert.assertEquals(movie2, state.nextUp?.data)
            }
        }

    @Test
    fun `Show next up never with automatic play`() =
        runTest(testDispatcher) {
            setupForPlaylist()
            setupPreferences {
                showNextUpWhen = ShowNextUpWhen.NEXT_UP_NEVER
                autoPlayNext = true
            }

            val viewModel = createViewModel(Destination.PlaybackList(playlist.id))

            viewModel.state.value.also { state ->
                Assert.assertEquals(playlistItems.items, state.playlist.items)
                Assert.assertEquals(0, state.playlistIndex)
                Assert.assertNull(state.nextUp)
            }

            viewModel.onPlaybackStateChanged(Player.STATE_ENDED)
            testScheduler.advanceUntilIdle()

            viewModel.state.value.also { state ->
                Assert.assertNull(state.nextUp)
                Assert.assertEquals(1, state.playlistIndex)
            }
            Assert.assertEquals(listOf(movie.id, movie2.id), playedItems())
            verify(exactly = 0) { mockNavigationManager.goBack() }
        }

    @Test
    fun `Show next up never with automatic play stops when nobody is watching`() =
        runTest(testDispatcher) {
            val viewModel =
                createPlaylistViewModel {
                    showNextUpWhen = ShowNextUpWhen.NEXT_UP_NEVER
                    autoPlayNext = true
                    passOutProtectionMs = 1000
                    controllerTimeoutMs = 5000
                }
            var now = 0L
            viewModel.monotonicClock = { now }
            viewModel.reportInteraction()
            viewModel.controllerViewState.hideControls()
            now = 1000

            viewModel.onPlaybackStateChanged(Player.STATE_ENDED)
            testScheduler.advanceTimeBy(100.milliseconds)

            Assert.assertEquals(0, viewModel.state.value.playlistIndex)
            Assert.assertTrue(viewModel.state.value.stillWatching)
            Assert.assertEquals(movie2, viewModel.state.value.nextUp?.data)
            verify(exactly = 0) { mockNavigationManager.goBack() }
        }

    @Test
    fun `Pass out protection follows the monotonic clock`() =
        runTest(testDispatcher) {
            val viewModel =
                createPlaylistViewModel {
                    autoPlayNext = true
                    passOutProtectionMs = 60_000
                }
            var now = 5_000_000L
            viewModel.monotonicClock = { now }
            viewModel.reportInteraction()
            Assert.assertTrue(viewModel.shouldAutoPlayNextUp())
            now += 59_999
            Assert.assertTrue(viewModel.shouldAutoPlayNextUp())
            now += 1
            Assert.assertFalse(viewModel.shouldAutoPlayNextUp())
            viewModel.reportInteraction()
            Assert.assertTrue(viewModel.shouldAutoPlayNextUp())
        }

    private suspend fun TestScope.createPlaylistViewModel(
        block: PlaybackPreferences.Builder.() -> Unit = {
            showNextUpWhen = ShowNextUpWhen.END_OF_PLAYBACK
            autoPlayNext = true
        },
    ): PlaybackViewModel {
        setupForPlaylist()
        setupPreferences(block)
        return createViewModel(Destination.PlaybackList(playlist.id))
    }

    /** What was given to the player, in order */
    private fun playedItems(): List<UUID> {
        val mediaItems = mutableListOf<MediaItem>()
        verify { mockPlayer.setMediaItem(capture(mediaItems), any<Long>()) }
        return mediaItems.map { UUID.fromString(it.mediaId) }
    }

    private val playbackInfo =
        PlaybackInfoResponse(mediaSources = listOf(mediaSource), playSessionId = playSessionId)

    private fun setPlaybackInfo(
        item: BaseItemDto,
        response: PlaybackInfoResponse,
    ) {
        coEvery { mockMediaInfoApi.getPostedPlaybackInfo(item.id, any()) } returns successResponse(response)
    }

    /** Keeps an item loading until the returned job is completed */
    private fun holdLoading(item: BaseItemDto): CompletableDeferred<Unit> {
        val loaded = CompletableDeferred<Unit>()
        coEvery { mockMediaInfoApi.getPostedPlaybackInfo(item.id, any()) } coAnswers {
            loaded.await()
            successResponse(playbackInfo)
        }
        return loaded
    }

    @Test
    fun `Advancing twice from the same finished item moves one item`() =
        runTest(testDispatcher) {
            val viewModel = createPlaylistViewModel()

            viewModel.autoAdvance(movie.id)
            viewModel.autoAdvance(movie.id)
            testScheduler.advanceUntilIdle()
            // Also once the switch is over
            viewModel.autoAdvance(movie.id)
            testScheduler.advanceUntilIdle()

            Assert.assertEquals(1, viewModel.state.value.playlistIndex)
            Assert.assertEquals(listOf(movie.id, movie2.id), playedItems())

            viewModel.autoAdvance(movie2.id)
            testScheduler.advanceUntilIdle()
            Assert.assertEquals(listOf(movie.id, movie2.id, movie3.id), playedItems())
        }

    @Test
    fun `The old video ending while the next one loads is ignored`() =
        runTest(testDispatcher) {
            val viewModel = createPlaylistViewModel()
            val loaded = holdLoading(movie2)

            viewModel.playNextUp()
            testScheduler.advanceUntilIdle()
            Assert.assertEquals(1, viewModel.state.value.playlistIndex)
            viewModel.onPlaybackStateChanged(Player.STATE_ENDED)
            viewModel.autoAdvance(movie2.id)
            testScheduler.advanceUntilIdle()
            Assert.assertNull(viewModel.state.value.nextUp)

            loaded.complete(Unit)
            testScheduler.advanceUntilIdle()
            Assert.assertNull(viewModel.state.value.nextUp)
            Assert.assertEquals(1, viewModel.state.value.playlistIndex)
            Assert.assertEquals(listOf(movie.id, movie2.id), playedItems())

            // The end of the new one counts
            viewModel.onPlaybackStateChanged(Player.STATE_ENDED)
            testScheduler.advanceUntilIdle()
            Assert.assertEquals(movie3, viewModel.state.value.nextUp?.data)
        }

    @Test
    fun `The old video ending just before switching starts is ignored`() =
        runTest(testDispatcher) {
            val viewModel = createPlaylistViewModel()

            viewModel.playNextUp()
            viewModel.onPlaybackStateChanged(Player.STATE_ENDED)
            testScheduler.advanceUntilIdle()

            Assert.assertNull(viewModel.state.value.nextUp)
            Assert.assertEquals(listOf(movie.id, movie2.id), playedItems())
        }

    /** Advancing to the second item shows an error without starting the old video again, and later advances still work */
    private suspend fun TestScope.checkFailedAdvance(response: PlaybackInfoResponse) {
        val viewModel = createPlaylistViewModel()
        setPlaybackInfo(movie2, response)
        clearMocks(mockPlayer, answers = false)

        viewModel.autoAdvance(movie.id)
        testScheduler.advanceUntilIdle()
        Assert.assertTrue(viewModel.state.value.loading is LoadingState.Error)
        Assert.assertEquals(1, viewModel.state.value.playlistIndex)
        verify(exactly = 0) { mockPlayer.prepare() }
        verify(exactly = 0) { mockPlayer.play() }
        verify(exactly = 1) { mockPlayer.pause() }

        // Trying again is a switch like any other
        val loaded = holdLoading(movie2)
        viewModel.retryPlayback()
        testScheduler.advanceUntilIdle()
        viewModel.onPlaybackStateChanged(Player.STATE_ENDED)
        testScheduler.advanceUntilIdle()
        Assert.assertNull(viewModel.state.value.nextUp)
        loaded.complete(Unit)
        testScheduler.advanceUntilIdle()
        Assert.assertEquals(LoadingState.Success, viewModel.state.value.loading)

        viewModel.autoAdvance(movie2.id)
        testScheduler.advanceUntilIdle()
        Assert.assertEquals(listOf(movie2.id, movie3.id), playedItems())
    }

    @Test
    fun `Can advance after a playback info error`() =
        runTest(testDispatcher) {
            checkFailedAdvance(playbackInfo.copy(errorCode = PlaybackErrorCode.NO_COMPATIBLE_STREAM))
        }

    @Test
    fun `Can advance after getting no source`() =
        runTest(testDispatcher) {
            checkFailedAdvance(playbackInfo.copy(mediaSources = emptyList()))
        }

    @Test
    fun `Can advance after getting no URL`() =
        runTest(testDispatcher) {
            val noUrl =
                mediaSource.copy(
                    supportsDirectPlay = false,
                    supportsDirectStream = false,
                    transcodingUrl = null,
                )
            checkFailedAdvance(playbackInfo.copy(mediaSources = listOf(noUrl)))
        }

    @Test
    fun `Can advance after an error without trying again`() =
        runTest(testDispatcher) {
            val viewModel = createPlaylistViewModel()
            setPlaybackInfo(movie2, playbackInfo.copy(errorCode = PlaybackErrorCode.NOT_ALLOWED))

            viewModel.autoAdvance(movie.id)
            testScheduler.advanceUntilIdle()
            viewModel.autoAdvance(movie2.id)
            testScheduler.advanceUntilIdle()

            Assert.assertEquals(LoadingState.Success, viewModel.state.value.loading)
            Assert.assertEquals(listOf(movie.id, movie3.id), playedItems())
        }

    @Test
    fun `Advancing skips an item without media and can go on`() =
        runTest(testDispatcher) {
            val viewModel = createPlaylistViewModel()
            coEvery { mockStreamChoiceService.chooseSource(movie2, any()) } returns null

            viewModel.autoAdvance(movie.id)
            testScheduler.advanceUntilIdle()
            Assert.assertEquals(2, viewModel.state.value.playlistIndex)
            Assert.assertEquals(listOf(movie.id, movie3.id), playedItems())

            viewModel.onPlaybackStateChanged(Player.STATE_ENDED)
            testScheduler.advanceUntilIdle()
            verify(exactly = 1) { mockNavigationManager.goBack() }
        }

    @Test
    fun `Goes back when only items without media are left`() =
        runTest(testDispatcher) {
            val viewModel = createPlaylistViewModel()
            coEvery { mockStreamChoiceService.chooseSource(movie2, any()) } returns null
            coEvery { mockStreamChoiceService.chooseSource(movie3, any()) } returns null
            every { mockPlayer.playbackState } returns Player.STATE_ENDED

            viewModel.autoAdvance(movie.id)
            testScheduler.advanceUntilIdle()
            Assert.assertEquals(listOf(movie.id), playedItems())
            verify(exactly = 1) { mockNavigationManager.goBack() }
        }

    @Test
    fun `A cancelled switch leaves the newer one in charge`() =
        runTest(testDispatcher) {
            val viewModel = createPlaylistViewModel()
            holdLoading(movie2)
            val loaded = holdLoading(movie3)

            viewModel.playNextUp()
            testScheduler.advanceUntilIdle()
            viewModel.playPrevious()
            testScheduler.advanceUntilIdle()
            Assert.assertEquals(listOf(movie.id, movie.id), playedItems())

            viewModel.playNextUp()
            testScheduler.advanceUntilIdle()
            viewModel.playNextUp()
            testScheduler.advanceUntilIdle()
            // Loading the second item was cancelled, but the third is still loading
            viewModel.onPlaybackStateChanged(Player.STATE_ENDED)
            testScheduler.advanceUntilIdle()
            verify(exactly = 0) { mockNavigationManager.goBack() }
            loaded.complete(Unit)
            testScheduler.advanceUntilIdle()
            Assert.assertEquals(listOf(movie.id, movie.id, movie3.id), playedItems())

            setPlaybackInfo(movie2, playbackInfo)
            viewModel.playPrevious()
            testScheduler.advanceUntilIdle()
            viewModel.autoAdvance(movie2.id)
            testScheduler.advanceUntilIdle()
            Assert.assertEquals(listOf(movie.id, movie.id, movie3.id, movie2.id, movie3.id), playedItems())
        }

    @Test
    fun `Show next up never without automatic play`() =
        runTest(testDispatcher) {
            setupForPlaylist()
            setupPreferences {
                showNextUpWhen = ShowNextUpWhen.NEXT_UP_NEVER
                autoPlayNext = false
            }

            val viewModel = createViewModel(Destination.PlaybackList(playlist.id))

            viewModel.state.value.also { state ->
                Assert.assertEquals(playlistItems.items, state.playlist.items)
                Assert.assertEquals(0, state.playlistIndex)
                Assert.assertNull(state.nextUp)
            }

            viewModel.onPlaybackStateChanged(Player.STATE_ENDED)
            testScheduler.advanceUntilIdle()

            viewModel.state.value.also { state ->
                Assert.assertNull(state.nextUp)
                Assert.assertTrue(state.hasNext)
            }
            verify(exactly = 1) { mockNavigationManager.goBack() }
        }

    @Test
    fun `Playback ends with no next up`() =
        runTest(testDispatcher) {
            setupForPlaylist()
            setupPreferences {
                showNextUpWhen = ShowNextUpWhen.END_OF_PLAYBACK
                autoPlayNext = false
            }

            val viewModel = createViewModel(Destination.PlaybackList(playlist.id))

            viewModel.state.value.also { state ->
                Assert.assertEquals(playlistItems.items, state.playlist.items)
                Assert.assertEquals(0, state.playlistIndex)
                Assert.assertNull(state.nextUp)
            }
            viewModel.playNextUp()
            viewModel.playNextUp()
            testScheduler.advanceUntilIdle()

            viewModel.onPlaybackStateChanged(Player.STATE_ENDED)
            testScheduler.advanceUntilIdle()

            viewModel.state.value.also { state ->
                Assert.assertNull(state.nextUp)
                Assert.assertFalse(state.hasNext)
            }
            verify(exactly = 1) { mockNavigationManager.goBack() }
            // Only the last item is reported, before leaving
            verify(exactly = 1) { mockNextSeasonOfferService.onEpisodeFinished(any()) }
            verifyOrder {
                mockNextSeasonOfferService.onEpisodeFinished(playlistItems.items.last().item)
                mockNavigationManager.goBack()
            }
        }

    @Test
    fun `Intro playback ends always play next`() =
        runTest(testDispatcher) {
            setupPreferences {
                cinemaMode = true
                showNextUpWhen = ShowNextUpWhen.NEXT_UP_NEVER
                autoPlayNext = false
            }
            setupForPlaylist()
            coEvery { mockLibraryApi.getItem(movie.id) } returns successResponse(movie)
            coEvery { mockLibraryApi.getIntros(movie.id, any()) } returns
                successQueryResult(listOf(intro))

            val viewModel = createViewModel(Destination.PlaybackList(playlist.id))

            viewModel.state.value.also { state ->
                Assert.assertEquals(
                    listOf(PlaylistItem.Intro(BaseItem(intro))) + playlistItems.items,
                    state.playlist.items,
                )
                Assert.assertEquals(0, state.playlistIndex)
                Assert.assertNull(state.nextUp)
            }

            viewModel.onPlaybackStateChanged(Player.STATE_ENDED)
            testScheduler.advanceUntilIdle()

            viewModel.state.value.also { state ->
                Assert.assertEquals(1, state.playlistIndex)
                Assert.assertNull(state.nextUp)
            }
            verify(exactly = 0) { mockNavigationManager.goBack() }

            val mediaItems = mutableListOf<MediaItem>()
            verify(exactly = 2) {
                mockPlayer.setMediaItem(withArg { mediaItems.add(it) }, any<Long>())
            }
            Assert.assertEquals(2, mediaItems.size)
            Assert.assertEquals(intro.id.toString(), mediaItems[0].mediaId)
            Assert.assertEquals(movie.id.toString(), mediaItems[1].mediaId)
        }

    @Test
    fun playItemInPlaylist() =
        runTest(testDispatcher) {
            setupForPlaylist()
            setupPreferences {
            }

            val viewModel = createViewModel(Destination.PlaybackList(playlist.id))

            viewModel.state.value.also { state ->
                Assert.assertEquals(playlistItems.items, state.playlist.items)
                Assert.assertEquals(0, state.playlistIndex)
                Assert.assertNull(state.nextUp)
            }

            viewModel.playItemInPlaylist(BaseItem(movie3))
            testScheduler.advanceUntilIdle()

            viewModel.state.value.also { state ->
                Assert.assertEquals(2, state.playlistIndex)
                Assert.assertNull(state.nextUp)
            }
            val mediaItem = slot<MediaItem>()
            val mediaItem2 = slot<MediaItem>()
            verifyOrder {
                mockPlayer.setMediaItem(capture(mediaItem), any<Long>())
                mockPlayer.setMediaItem(capture(mediaItem2), any<Long>())
            }
            Assert.assertEquals(movie.id.toString(), mediaItem.captured.mediaId)
            Assert.assertEquals(movie3.id.toString(), mediaItem2.captured.mediaId)
        }

    @Test
    fun `Media segments auto skip`() =
        runTest(testDispatcher, timeout = 8.seconds) {
            setupForPlaylist()
            setupPreferences {
                skipIntros = SkipSegmentBehavior.AUTO_SKIP
            }

            coEvery { mockMediaSegmentsApi.getItemSegments(movie.id) } returns
                successResponse(MediaSegmentDtoQueryResult(emptyList(), 0, 0))
            coEvery { mockMediaSegmentsApi.getItemSegments(movie2.id) } returns
                successResponse(segments)

            val viewModel = createViewModel(Destination.PlaybackList(playlist.id))

            viewModel.state.value.also { state ->
                Assert.assertNull(state.currentSegment)
            }

            every { mockPlayer.currentPosition } returns 5.5.seconds.inWholeMilliseconds

            try {
                // TODO better testability
                // This will start an infinite loop
                viewModel.playNextUp()
                testScheduler.advanceTimeBy(1500.milliseconds)

                viewModel.state.value.also { state ->
                    Assert.assertEquals(introSegmentMovie2, state.currentSegment?.segment)
                    Assert.assertTrue(state.currentSegment?.interacted == true)
                }
                verify(exactly = 1) {
                    // Verify only skipping a single time
                    mockPlayer.seekTo(introSegmentMovie2.endTicks.ticks.inWholeMilliseconds + 1)
                }
            } finally {
                viewModel.segmentJob?.cancel()
            }
        }

    @Test
    fun `Media segment ask to skip`() =
        runTest(testDispatcher, timeout = 8.seconds) {
            setupForPlaylist()
            setupPreferences {
                skipIntros = SkipSegmentBehavior.ASK_TO_SKIP
            }

            coEvery { mockMediaSegmentsApi.getItemSegments(movie.id) } returns
                successResponse(MediaSegmentDtoQueryResult(emptyList(), 0, 0))
            coEvery { mockMediaSegmentsApi.getItemSegments(movie2.id) } returns
                successResponse(segments)

            val viewModel = createViewModel(Destination.PlaybackList(playlist.id))

            viewModel.state.value.also { state ->
                Assert.assertNull(state.currentSegment)
            }

            every { mockPlayer.currentPosition } returns 5.5.seconds.inWholeMilliseconds

            try {
                // TODO better testability
                // This will start an infinite loop
                viewModel.playNextUp()
                testScheduler.advanceTimeBy(1000.milliseconds)

                viewModel.state.value.also { state ->
                    Assert.assertEquals(introSegmentMovie2, state.currentSegment?.segment)
                    Assert.assertTrue(state.currentSegment?.interacted == false)
                }
                verify(exactly = 0) { mockPlayer.seekTo(any()) }
            } finally {
                viewModel.segmentJob?.cancel()
            }
        }

    @Test
    fun `Media segment ask to skip and clicked`() =
        runTest(testDispatcher, timeout = 8.seconds) {
            setupForPlaylist()
            setupPreferences {
                skipIntros = SkipSegmentBehavior.ASK_TO_SKIP
            }

            coEvery { mockMediaSegmentsApi.getItemSegments(movie.id) } returns
                successResponse(MediaSegmentDtoQueryResult(emptyList(), 0, 0))
            coEvery { mockMediaSegmentsApi.getItemSegments(movie2.id) } returns
                successResponse(segments)

            val viewModel = createViewModel(Destination.PlaybackList(playlist.id))

            viewModel.state.value.also { state ->
                Assert.assertNull(state.currentSegment)
            }

            every { mockPlayer.currentPosition } returns 5.5.seconds.inWholeMilliseconds

            try {
                // TODO better testability
                // This will start an infinite loop
                viewModel.playNextUp()
                testScheduler.advanceTimeBy(1000.milliseconds)

                viewModel.state.value.also { state ->
                    Assert.assertEquals(introSegmentMovie2, state.currentSegment?.segment)
                    Assert.assertTrue(state.currentSegment?.interacted == false)
                }
                verify(exactly = 0) { mockPlayer.seekTo(any()) }

                viewModel.updateSegment(introSegmentMovie2.id, false)
                every { mockPlayer.currentPosition } returns introSegmentMovie2.endTicks.ticks.inWholeMilliseconds + 1
                testScheduler.advanceTimeBy(10.milliseconds)
                viewModel.state.value.also { state ->
                    Assert.assertNull(state.currentSegment)
                }
                verify(exactly = 1) {
                    // Verify only skipping a single time
                    mockPlayer.seekTo(introSegmentMovie2.endTicks.ticks.inWholeMilliseconds + 1)
                }
            } finally {
                viewModel.segmentJob?.cancel()
            }
        }

    @Test
    fun `Media segment ask to skip and dismissed`() =
        runTest(testDispatcher, timeout = 8.seconds) {
            setupForPlaylist()
            setupPreferences {
                skipIntros = SkipSegmentBehavior.ASK_TO_SKIP
            }

            coEvery { mockMediaSegmentsApi.getItemSegments(movie.id) } returns
                successResponse(MediaSegmentDtoQueryResult(emptyList(), 0, 0))
            coEvery { mockMediaSegmentsApi.getItemSegments(movie2.id) } returns
                successResponse(segments)

            val viewModel = createViewModel(Destination.PlaybackList(playlist.id))

            viewModel.state.value.also { state ->
                Assert.assertNull(state.currentSegment)
            }

            every { mockPlayer.currentPosition } returns 5.5.seconds.inWholeMilliseconds

            try {
                // TODO better testability
                // This will start an infinite loop
                viewModel.playNextUp()
                testScheduler.advanceTimeBy(1000.milliseconds)

                viewModel.state.value.also { state ->
                    Assert.assertEquals(introSegmentMovie2, state.currentSegment?.segment)
                    Assert.assertTrue(state.currentSegment?.interacted == false)
                }

                viewModel.updateSegment(introSegmentMovie2.id, true)
                testScheduler.advanceTimeBy(10.milliseconds)
                viewModel.state.value.also { state ->
                    Assert.assertEquals(introSegmentMovie2, state.currentSegment?.segment)
                    Assert.assertTrue(state.currentSegment?.interacted == true)
                }

                // Never skipped
                verify(exactly = 0) { mockPlayer.seekTo(any()) }
            } finally {
                viewModel.segmentJob?.cancel()
            }
        }

    @Test
    fun `Media segment ignore`() =
        runTest(testDispatcher, timeout = 8.seconds) {
            setupForPlaylist()
            setupPreferences {
                skipIntros = SkipSegmentBehavior.IGNORE
            }

            coEvery { mockMediaSegmentsApi.getItemSegments(movie.id) } returns
                successResponse(MediaSegmentDtoQueryResult(emptyList(), 0, 0))
            coEvery { mockMediaSegmentsApi.getItemSegments(movie2.id) } returns
                successResponse(segments)

            val viewModel = createViewModel(Destination.PlaybackList(playlist.id))

            viewModel.state.value.also { state ->
                Assert.assertNull(state.currentSegment)
            }

            every { mockPlayer.currentPosition } returns 5.5.seconds.inWholeMilliseconds

            try {
                // TODO better testability
                // This will start an infinite loop
                viewModel.playNextUp()
                testScheduler.advanceTimeBy(1000.milliseconds)

                viewModel.state.value.also { state ->
                    Assert.assertNull(state.currentSegment)
                }
                verify(exactly = 0) { mockPlayer.seekTo(any()) }
            } finally {
                viewModel.segmentJob?.cancel()
            }
        }

    @Test
    fun `Media segment not at current position`() =
        runTest(testDispatcher, timeout = 8.seconds) {
            setupForPlaylist()
            setupPreferences {
                skipIntros = SkipSegmentBehavior.AUTO_SKIP
            }

            coEvery { mockMediaSegmentsApi.getItemSegments(movie.id) } returns
                successResponse(MediaSegmentDtoQueryResult(emptyList(), 0, 0))
            coEvery { mockMediaSegmentsApi.getItemSegments(movie2.id) } returns
                successResponse(segments)

            val viewModel = createViewModel(Destination.PlaybackList(playlist.id))

            viewModel.state.value.also { state ->
                Assert.assertNull(state.currentSegment)
            }

            every { mockPlayer.currentPosition } returns 2.5.seconds.inWholeMilliseconds

            try {
                // TODO better testability
                // This will start an infinite loop
                viewModel.playNextUp()
                testScheduler.advanceTimeBy(1000.milliseconds)

                viewModel.state.value.also { state ->
                    Assert.assertNull(state.currentSegment)
                }
                verify(exactly = 0) { mockPlayer.seekTo(any()) }
            } finally {
                viewModel.segmentJob?.cancel()
            }
        }

    /** Nobody has pressed anything for longer than the pass out protection allows */
    private suspend fun TestScope.createUnattendedViewModel(
        block: PlaybackPreferences.Builder.() -> Unit = {},
    ): PlaybackViewModel {
        val viewModel =
            createPlaylistViewModel {
                showNextUpWhen = ShowNextUpWhen.END_OF_PLAYBACK
                autoPlayNext = true
                passOutProtectionMs = 60_000
                block()
            }
        var now = 0L
        viewModel.monotonicClock = { now }
        viewModel.reportInteraction()
        now = 60_000
        return viewModel
    }

    @Test
    fun `Asks whether anyone is still watching and continues once`() =
        runTest(testDispatcher) {
            val viewModel = createUnattendedViewModel()
            Assert.assertFalse(viewModel.state.value.stillWatching)

            viewModel.onPlaybackStateChanged(Player.STATE_ENDED)
            testScheduler.advanceUntilIdle()
            Assert.assertTrue(viewModel.state.value.stillWatching)
            Assert.assertEquals(movie2, viewModel.state.value.nextUp?.data)
            Assert.assertEquals(listOf(movie.id), playedItems())

            // Pressing continue twice
            repeat(2) {
                viewModel.reportInteraction()
                viewModel.autoAdvance(movie.id)
            }
            testScheduler.advanceUntilIdle()
            Assert.assertFalse(viewModel.state.value.stillWatching)
            Assert.assertNull(viewModel.state.value.nextUp)
            Assert.assertEquals(listOf(movie.id, movie2.id), playedItems())
            Assert.assertTrue(viewModel.shouldAutoPlayNextUp())
        }

    @Test
    fun `Doesn't ask whether anyone is still watching without automatic play`() =
        runTest(testDispatcher) {
            val viewModel = createUnattendedViewModel { autoPlayNext = false }
            viewModel.onPlaybackStateChanged(Player.STATE_ENDED)
            testScheduler.advanceUntilIdle()
            Assert.assertEquals(movie2, viewModel.state.value.nextUp?.data)
            Assert.assertFalse(viewModel.state.value.stillWatching)
        }

    @Test
    fun `Doesn't ask whether anyone is still watching soon after an interaction`() =
        runTest(testDispatcher) {
            val viewModel = createUnattendedViewModel()
            viewModel.reportInteraction()
            viewModel.onPlaybackStateChanged(Player.STATE_ENDED)
            testScheduler.advanceUntilIdle()
            Assert.assertEquals(movie2, viewModel.state.value.nextUp?.data)
            Assert.assertFalse(viewModel.state.value.stillWatching)
        }

    @Test
    fun `Doesn't ask whether anyone is still watching after the last item`() =
        runTest(testDispatcher) {
            val viewModel = createUnattendedViewModel()
            viewModel.playItemInPlaylist(BaseItem(movie3))
            testScheduler.advanceUntilIdle()
            viewModel.onPlaybackStateChanged(Player.STATE_ENDED)
            testScheduler.advanceUntilIdle()
            Assert.assertFalse(viewModel.state.value.stillWatching)
            verify(exactly = 1) { mockNavigationManager.goBack() }
        }

    @Test
    fun `Asks whether anyone is still watching only after the credits`() =
        runTest(testDispatcher, timeout = 8.seconds) {
            val credits = introSegmentMovie2.copy(itemId = movie.id, type = MediaSegmentType.OUTRO)
            coEvery { mockMediaSegmentsApi.getItemSegments(movie.id) } returns
                successResponse(MediaSegmentDtoQueryResult(listOf(credits), 1, 0))
            every { mockPlayer.currentPosition } returns 5.5.seconds.inWholeMilliseconds
            setupForPlaylist()
            setupPreferences {
                showNextUpWhen = ShowNextUpWhen.DURING_CREDITS
                autoPlayNext = true
                passOutProtectionMs = 60_000
            }
            val viewModel = create(Destination.PlaybackList(playlist.id))
            var now = 0L
            viewModel.monotonicClock = { now }
            viewModel.reportInteraction()
            now = 60_000
            try {
                testScheduler.advanceTimeBy(1500.milliseconds)
                Assert.assertEquals(movie2, viewModel.state.value.nextUp?.data)
                Assert.assertFalse(viewModel.state.value.stillWatching)

                viewModel.onPlaybackStateChanged(Player.STATE_ENDED)
                testScheduler.advanceTimeBy(100.milliseconds)
                Assert.assertTrue(viewModel.state.value.stillWatching)

                viewModel.cancelUpNextEpisode()
                Assert.assertFalse(viewModel.state.value.stillWatching)
            } finally {
                viewModel.segmentJob?.cancel()
            }
        }

    private suspend fun TestScope.createViewModelForSleep(
        block: PlaybackPreferences.Builder.() -> Unit = {
            showNextUpWhen = ShowNextUpWhen.END_OF_PLAYBACK
            autoPlayNext = true
        },
    ): PlaybackViewModel {
        val viewModel = createPlaylistViewModel(block)
        viewModel.monotonicClock = { testScheduler.currentTime }
        clearMocks(mockPlayer, answers = false)
        return viewModel
    }

    @Test
    fun `The sleep timer pauses at the deadline also after switching`() =
        runTest(testDispatcher) {
            val viewModel = createViewModelForSleep()
            val timer = SleepTimer.After(15.minutes)
            viewModel.setSleepTimer(timer)
            testScheduler.advanceTimeBy(10.minutes)
            Assert.assertEquals(5.minutes, viewModel.sleepTimeLeft())

            viewModel.autoAdvance(movie.id)
            testScheduler.advanceTimeBy(5.minutes - 1.seconds)
            Assert.assertEquals(listOf(movie2.id), playedItems())
            Assert.assertEquals(timer, viewModel.state.value.sleepTimer)
            verify(exactly = 0) { mockPlayer.pause() }
            // Next up is counting down
            viewModel.onPlaybackStateChanged(Player.STATE_ENDED)
            testScheduler.advanceTimeBy(100.milliseconds)
            Assert.assertEquals(movie3, viewModel.state.value.nextUp?.data)

            testScheduler.advanceTimeBy(1.seconds)
            verify(exactly = 1) { mockPlayer.pause() }
            Assert.assertTrue(sleepExpired)
            Assert.assertNull(viewModel.state.value.nextUp)
            Assert.assertEquals(SleepTimer.Off, viewModel.state.value.sleepTimer)
            Assert.assertNull(viewModel.sleepTimeLeft())

            // A countdown that just finished is too late
            viewModel.autoAdvance(movie2.id)
            testScheduler.advanceUntilIdle()
            Assert.assertEquals(listOf(movie2.id), playedItems())

            viewModel.reportInteraction()
            Assert.assertFalse(sleepExpired)
            viewModel.autoAdvance(movie2.id)
            testScheduler.advanceUntilIdle()
            Assert.assertEquals(listOf(movie2.id, movie3.id), playedItems())
        }

    @Test
    fun `Turning the sleep timer off or changing it cancels the old deadline`() =
        runTest(testDispatcher) {
            val viewModel = createViewModelForSleep()
            viewModel.setSleepTimer(SleepTimer.After(15.minutes))
            viewModel.setSleepTimer(SleepTimer.After(30.minutes))
            testScheduler.advanceTimeBy(20.minutes)
            verify(exactly = 0) { mockPlayer.pause() }
            viewModel.setSleepTimer(SleepTimer.Off)
            testScheduler.advanceUntilIdle()
            verify(exactly = 0) { mockPlayer.pause() }
            Assert.assertFalse(sleepExpired)
        }

    @Test
    fun `An item still loading when the sleep timer runs out doesn't start`() =
        runTest(testDispatcher) {
            val viewModel = createViewModelForSleep()
            val loaded = holdLoading(movie2)
            viewModel.setSleepTimer(SleepTimer.After(15.minutes))
            viewModel.autoAdvance(movie.id)
            testScheduler.advanceUntilIdle()
            Assert.assertTrue(sleepExpired)

            loaded.complete(Unit)
            testScheduler.advanceUntilIdle()
            Assert.assertEquals(listOf(movie2.id), playedItems())
            verify(exactly = 0) { mockPlayer.play() }
        }

    @Test
    fun `The sleep timer can stop at the end of the video`() =
        runTest(testDispatcher) {
            val viewModel =
                createViewModelForSleep {
                    showNextUpWhen = ShowNextUpWhen.NEXT_UP_NEVER
                    autoPlayNext = true
                }
            Assert.assertTrue(viewModel.shouldAutoPlayNextUp())
            viewModel.setSleepTimer(SleepTimer.EndOfVideo)
            testScheduler.advanceUntilIdle()
            // No counting down during the credits
            Assert.assertFalse(viewModel.shouldAutoPlayNextUp())
            verify(exactly = 0) { mockPlayer.pause() }

            viewModel.onPlaybackStateChanged(Player.STATE_ENDED)
            testScheduler.advanceUntilIdle()
            verify(exactly = 1) { mockPlayer.pause() }
            verify(exactly = 0) { mockPlayer.setMediaItem(any(), any<Long>()) }
            Assert.assertTrue(sleepExpired)
            Assert.assertEquals(0, viewModel.state.value.playlistIndex)
            Assert.assertNull(viewModel.state.value.nextUp)
            Assert.assertEquals(SleepTimer.Off, viewModel.state.value.sleepTimer)
        }

    @Test
    fun `Resuming without a key press also ends sleeping`() =
        runTest(testDispatcher) {
            val viewModel = createViewModelForSleep()
            viewModel.setSleepTimer(SleepTimer.After(15.minutes))
            testScheduler.advanceUntilIdle()
            viewModel.onPlayWhenReadyChanged(false, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            Assert.assertTrue(sleepExpired)
            viewModel.onPlayWhenReadyChanged(true, Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE)
            Assert.assertFalse(sleepExpired)
        }

    @Test
    fun `An expired sleep timer doesn't outlive the player`() =
        runTest(testDispatcher) {
            val viewModel = createViewModelForSleep()
            viewModel.setSleepTimer(SleepTimer.After(15.minutes))
            testScheduler.advanceUntilIdle()
            Assert.assertTrue(sleepExpired)
            viewModel.release()
            Assert.assertFalse(sleepExpired)
        }

    private val seriesId = UUID.randomUUID()
    private val episode1 = episode(seriesId = seriesId, name = "Test Episode 1")
    private val episode2 = episode(seriesId = seriesId, name = "Test Episode 2")
    private val speedKey = "speed.$userId.$seriesId"

    private suspend fun TestScope.createSpeedViewModel(items: List<PlaylistItem>): PlaybackViewModel {
        setupForPlaylist()
        coEvery {
            mockPlaylistCreator.createFrom(
                item = playlist,
                startIndex = any(),
                sortAndDirection = any(),
                shuffled = any(),
                recursive = any(),
                filter = any(),
            )
        } returns PlaylistCreationResult.Success(Playlist(items))
        setupPreferences { }
        keyValueService.save(speedKey, 1.5f)
        return createViewModel(Destination.PlaybackList(playlist.id))
    }

    private suspend fun TestScope.createSpeedViewModel(vararg items: BaseItemDto) =
        createSpeedViewModel(items.map { PlaylistItem.Media(BaseItem(it)) })

    private fun TestScope.reportAudioDecoder(viewModel: PlaybackViewModel) {
        viewModel.onAudioDecoderInitialized(mockk<AnalyticsListener.EventTime>(), "decoder", 0, 0)
        testScheduler.advanceUntilIdle()
    }

    @Test
    fun `A remembered speed is applied once the audio decoder is known`() =
        runTest(testDispatcher) {
            val viewModel = createSpeedViewModel(episode1, episode2)
            // Passed through or not known yet
            viewModel.onPlaybackStateChanged(Player.STATE_READY)
            testScheduler.advanceUntilIdle()
            Assert.assertEquals(1f, viewModel.state.value.playbackSpeed)
            verify(exactly = 0) { mockPlayer.setPlaybackSpeed(1.5f) }

            reportAudioDecoder(viewModel)
            reportAudioDecoder(viewModel)
            Assert.assertEquals(1.5f, viewModel.state.value.playbackSpeed)
            verify(exactly = 1) { mockPlayer.setPlaybackSpeed(1.5f) }
            verify(exactly = 1) { Toast.makeText(any(), any<CharSequence>(), Toast.LENGTH_SHORT) }

            // The next episode starts over
            clearMocks(mockPlayer, answers = false)
            viewModel.playNextUp()
            testScheduler.advanceUntilIdle()
            Assert.assertEquals(1f, viewModel.state.value.playbackSpeed)
            verifyOrder {
                mockPlayer.setPlaybackSpeed(1f)
                mockPlayer.setMediaItem(any(), any<Long>())
            }
            verify(exactly = 0) { mockPlayer.setPlaybackSpeed(1.5f) }
            reportAudioDecoder(viewModel)
            verify(exactly = 1) { mockPlayer.setPlaybackSpeed(1.5f) }
        }

    @Test
    fun `The old video's audio decoder doesn't change the speed`() =
        runTest(testDispatcher) {
            val viewModel = createSpeedViewModel(movie, episode1)
            val loaded = holdLoading(episode1)
            viewModel.playNextUp()
            testScheduler.advanceUntilIdle()
            reportAudioDecoder(viewModel)
            loaded.complete(Unit)
            testScheduler.advanceUntilIdle()
            verify(exactly = 0) { mockPlayer.setPlaybackSpeed(1.5f) }
            reportAudioDecoder(viewModel)
            verify(exactly = 1) { mockPlayer.setPlaybackSpeed(1.5f) }
        }

    @Test
    fun `Intros and live TV play at normal speed`() =
        runTest(testDispatcher) {
            val live = episode2.copy(type = BaseItemKind.TV_CHANNEL)
            val viewModel =
                createSpeedViewModel(
                    listOf(PlaylistItem.Intro(BaseItem(episode1)), PlaylistItem.Media(BaseItem(live))),
                )
            // Live streams are played without choosing a source
            every {
                mockVideosApi.getVideoStreamUrl(itemId = live.id, mediaSourceId = any(), static = any(), tag = any(), playSessionId = any())
            } returns videoStreamUrl
            reportAudioDecoder(viewModel)
            viewModel.playNextUp()
            testScheduler.advanceUntilIdle()
            Assert.assertEquals(live.id, viewModel.state.value.currentPlayback?.itemId)
            reportAudioDecoder(viewModel)
            Assert.assertEquals(1f, viewModel.state.value.playbackSpeed)
            verify(exactly = 0) { mockPlayer.setPlaybackSpeed(1.5f) }
        }

    @Test
    fun `A chosen speed is remembered per series until set back to normal`() =
        runTest(testDispatcher) {
            val viewModel = createSpeedViewModel(episode1, movie)
            viewModel.setPlaybackSpeed(1.25f)
            verify(exactly = 1) { mockPlayer.setPlaybackSpeed(1.25f) }
            Assert.assertEquals(1.25f, viewModel.state.value.playbackSpeed)
            viewModel.setPlaybackSpeed(2f)
            testScheduler.advanceUntilIdle()
            Assert.assertEquals(2f, keyValueService.get<Float>(speedKey).first())
            // The choice replaces what was remembered
            reportAudioDecoder(viewModel)
            Assert.assertEquals(2f, viewModel.state.value.playbackSpeed)

            viewModel.setPlaybackSpeed(1f)
            testScheduler.advanceUntilIdle()
            Assert.assertTrue(
                keyValueService.dataStore.data
                    .first()
                    .asMap()
                    .isEmpty(),
            )

            viewModel.playNextUp()
            testScheduler.advanceUntilIdle()
            viewModel.setPlaybackSpeed(2f)
            testScheduler.advanceUntilIdle()
            Assert.assertTrue(
                keyValueService.dataStore.data
                    .first()
                    .asMap()
                    .isEmpty(),
            )
        }

    @Test
    fun `The first frame of each video is logged without telling what is played`() =
        runTest(testDispatcher) {
            val messages = mutableListOf<String>()
            val tree =
                object : Timber.Tree() {
                    override fun log(
                        priority: Int,
                        tag: String?,
                        message: String,
                        t: Throwable?,
                    ) {
                        messages.add(message)
                    }
                }
            Timber.plant(tree)
            try {
                setupForPlaylist()
                val viewModel = createViewModel(Destination.PlaybackList(playlist.id))
                viewModel.onRenderedFirstFrame()
                viewModel.onRenderedFirstFrame()
                viewModel.playNextUp()
                testScheduler.advanceUntilIdle()
                viewModel.onRenderedFirstFrame()
            } finally {
                Timber.uproot(tree)
            }
            val firstFrames = messages.filter { it.startsWith("First frame") }
            val expected = Regex("First frame after \\d+ ms: backend=EXO_PLAYER, method=(DirectPlay|DIRECT_PLAY)")
            Assert.assertEquals(2, firstFrames.size)
            Assert.assertTrue(firstFrames.toString(), firstFrames.all { expected.matches(it) })
            val timings = messages.filter { it.startsWith("Playback timing") }
            val steps = Regex("Playback timing: (source|player|tracks|stream|prepare) \\d+ ms.*, total \\d+ ms")
            Assert.assertEquals(2, timings.size)
            Assert.assertTrue(timings.toString(), timings.all { steps.matches(it) })
        }

    private val limit = 100 * AppPreference.MEGA_BIT
    private val loweredLimit = 15 * AppPreference.MEGA_BIT
    private val heavySource = mediaSource.copy(bitrate = 20 * AppPreference.MEGA_BIT.toInt())

    private fun setHeavySource(source: MediaSourceInfo = heavySource) {
        coEvery { mockMediaInfoApi.getPostedPlaybackInfo(any(), any()) } returns
            successResponse(playbackInfo.copy(mediaSources = listOf(source)))
    }

    private suspend fun TestScope.createWeakConnectionViewModel(enabled: Boolean = true): PlaybackViewModel {
        setHeavySource()
        every { mockPlayer.playWhenReady } returns true
        every { mockPlayer.currentPosition } returns 60_000
        coEvery { mockStreamChoiceService.resolveSubtitleIndex(any(), any(), any(), any(), any()) } answers { arg(3) }
        val viewModel =
            createPlaylistViewModel {
                maxBitrate = limit
                lowerQualityOnWeakConnection = enabled
            }
        viewModel.monotonicClock = { testScheduler.currentTime }
        viewModel.onPlaybackStateChanged(Player.STATE_READY)
        clearMocks(mockPlayer, mockMediaInfoApi, answers = false)
        return viewModel
    }

    private fun TestScope.stall(
        viewModel: PlaybackViewModel,
        times: Int = 3,
        before: () -> Unit = {},
    ) = repeat(times) {
        before()
        viewModel.onPlaybackStateChanged(Player.STATE_BUFFERING)
        testScheduler.advanceTimeBy(1.seconds)
        viewModel.onPlaybackStateChanged(Player.STATE_READY)
        testScheduler.advanceTimeBy(5.seconds)
    }

    /** The bitrate of each request for a stream, in order */
    private fun requestedBitrates(): List<Long> {
        val requests = mutableListOf<PlaybackInfoDto>()
        coVerify(atLeast = 0) { mockMediaInfoApi.getPostedPlaybackInfo(any(), capture(requests)) }
        return requests.map { it.maxStreamingBitrate!!.toLong() }
    }

    @Test
    fun `Stalls don't change the quality by default`() =
        runTest(testDispatcher) {
            Assert.assertFalse(AppPreferencesSerializer().defaultValue.playbackPreferences.lowerQualityOnWeakConnection)
            val viewModel = createWeakConnectionViewModel(enabled = false)
            stall(viewModel, times = 10)
            viewModel.onPlaybackStateChanged(Player.STATE_BUFFERING)
            testScheduler.advanceTimeBy(1.minutes)
            Assert.assertEquals(emptyList<Long>(), requestedBitrates())
        }

    @Test
    fun `Repeated stalls lower the quality once and keep the viewer's limit`() =
        runTest(testDispatcher) {
            val viewModel = createWeakConnectionViewModel()
            stall(viewModel, times = 2)
            Assert.assertEquals(emptyList<Long>(), requestedBitrates())
            stall(viewModel, times = 10)
            Assert.assertEquals(listOf(loweredLimit), requestedBitrates())
            Assert.assertEquals(limit, viewModel.state.value.maxBitrate)
            verify(exactly = 1) { mockPlayer.setMediaItem(any(), 60_000L) }
            verify(exactly = 1) { Toast.makeText(any(), any<CharSequence>(), Toast.LENGTH_SHORT) }
        }

    @Test
    fun `One long stall lowers the quality`() =
        runTest(testDispatcher) {
            val viewModel = createWeakConnectionViewModel()
            viewModel.onPlaybackStateChanged(Player.STATE_BUFFERING)
            testScheduler.advanceTimeBy(19.seconds)
            Assert.assertEquals(emptyList<Long>(), requestedBitrates())
            testScheduler.advanceTimeBy(2.seconds)
            Assert.assertEquals(listOf(loweredLimit), requestedBitrates())
        }

    @Test
    fun `Changing a track keeps the lowered quality and the next item starts at the viewer's limit`() =
        runTest(testDispatcher) {
            val viewModel = createWeakConnectionViewModel()
            // The lowered stream is a conversion
            setHeavySource(heavySource.copy(supportsDirectPlay = false, transcodingUrl = "/transcode"))
            every { mockApi.createUrl(any(), any(), any(), any()) } returns videoStreamUrl
            stall(viewModel)
            viewModel.changeAudioStream(1)
            testScheduler.advanceUntilIdle()
            viewModel.changeSubtitleStream(2)
            testScheduler.advanceUntilIdle()
            Assert.assertEquals(List(3) { loweredLimit }, requestedBitrates())

            viewModel.playNextUp()
            testScheduler.advanceUntilIdle()
            Assert.assertEquals(List(3) { loweredLimit } + limit, requestedBitrates())

            // Which can be lowered again
            viewModel.onPlaybackStateChanged(Player.STATE_READY)
            stall(viewModel)
            Assert.assertEquals(List(3) { loweredLimit } + limit + loweredLimit, requestedBitrates())
        }

    @Test
    fun `Choosing a bitrate replaces the lowered quality, also when it is the same limit`() =
        runTest(testDispatcher) {
            val viewModel = createWeakConnectionViewModel()
            stall(viewModel)
            viewModel.changeMaxBitrate(limit)
            testScheduler.advanceUntilIdle()
            Assert.assertEquals(listOf(loweredLimit, limit), requestedBitrates())

            val chosen = 8 * AppPreference.MEGA_BIT
            viewModel.changeMaxBitrate(chosen)
            testScheduler.advanceUntilIdle()
            Assert.assertEquals(chosen, viewModel.state.value.maxBitrate)
            viewModel.onPlaybackStateChanged(Player.STATE_READY)
            stall(viewModel)
            Assert.assertEquals(listOf(loweredLimit, limit, chosen), requestedBitrates())
        }

    @Test
    fun `Buffering that the viewer caused isn't a stall`() =
        runTest(testDispatcher) {
            val viewModel = createWeakConnectionViewModel()
            val position = Player.PositionInfo(null, 0, null, null, 0, 0, 0, 0, 0)
            stall(viewModel, times = 5) {
                viewModel.onPositionDiscontinuity(position, position, Player.DISCONTINUITY_REASON_SEEK)
            }
            // Reconnecting
            stall(viewModel, times = 5) { viewModel.onPlaybackStateChanged(Player.STATE_IDLE) }
            every { mockPlayer.playWhenReady } returns false
            stall(viewModel, times = 5)
            Assert.assertEquals(emptyList<Long>(), requestedBitrates())

            // The old video is still playing while the change is loading
            every { mockPlayer.playWhenReady } returns true
            val loaded = holdLoading(movie)
            viewModel.changeMaxBitrate(50 * AppPreference.MEGA_BIT)
            testScheduler.runCurrent()
            stall(viewModel, times = 5)
            loaded.complete(Unit)
            testScheduler.advanceUntilIdle()
            Assert.assertEquals(listOf(50 * AppPreference.MEGA_BIT), requestedBitrates())
        }

    @Test
    fun `Stalls before the first frame or while switching items are ignored`() =
        runTest(testDispatcher) {
            val viewModel = createWeakConnectionViewModel()
            val loaded = holdLoading(movie2)
            viewModel.playNextUp()
            testScheduler.runCurrent()
            stall(viewModel, times = 5)
            loaded.complete(Unit)
            testScheduler.runCurrent()
            viewModel.onPlaybackStateChanged(Player.STATE_BUFFERING)
            testScheduler.advanceTimeBy(1.minutes)
            Assert.assertEquals(listOf(limit), requestedBitrates())
        }

    @Test
    fun `Stalls of live TV are ignored`() =
        runTest(testDispatcher) {
            val viewModel = createWeakConnectionViewModel()
            viewModel.updateCurrentPlayback { it?.copy(liveStreamId = "live") }
            stall(viewModel, times = 5)
            viewModel.updateCurrentPlayback {
                it?.copy(liveStreamId = null, item = BaseItem(movie.copy(type = BaseItemKind.TV_CHANNEL)))
            }
            stall(viewModel, times = 5)
            Assert.assertEquals(emptyList<Long>(), requestedBitrates())
        }

    @Test
    fun `Playback carries on if lowering the quality fails`() =
        runTest(testDispatcher) {
            val viewModel = createWeakConnectionViewModel()
            setPlaybackInfo(movie, playbackInfo.copy(errorCode = PlaybackErrorCode.NO_COMPATIBLE_STREAM))
            stall(viewModel, times = 5)
            Assert.assertEquals(listOf(loweredLimit), requestedBitrates())
            Assert.assertEquals(LoadingState.Success, viewModel.state.value.loading)
            verify(exactly = 0) { mockPlayer.setMediaItem(any(), any<Long>()) }
            verify(exactly = 0) { mockPlayer.pause() }
            verify(exactly = 0) { Toast.makeText(any(), any<CharSequence>(), any()) }
        }

    @Test
    fun `A track chosen while the quality is being lowered wins`() =
        runTest(testDispatcher) {
            val viewModel = createWeakConnectionViewModel()
            val loaded = holdLoading(movie)
            stall(viewModel)
            viewModel.changeAudioStream(1)
            testScheduler.runCurrent()
            loaded.complete(Unit)
            testScheduler.advanceUntilIdle()
            Assert.assertEquals(listOf(loweredLimit, loweredLimit), requestedBitrates())
            verify(exactly = 1) { mockPlayer.setMediaItem(any(), any<Long>()) }
            Assert.assertEquals(1, viewModel.state.value.currentPlayback?.audioIndex)
        }

    @Test
    fun `Changing a track in place doesn't hide later stalls`() =
        runTest(testDispatcher) {
            val viewModel = createWeakConnectionViewModel()
            every { mockPlayer.playbackState } returns Player.STATE_READY
            mockkObject(TrackSelectionUtils)
            try {
                every { TrackSelectionUtils.createTrackSelections(any(), any(), any(), any(), any()) } returns
                    TrackSelectionResult(mockk(), TrackSelected.SELECTED, TrackSelected.SELECTED)
                viewModel.changeSubtitleStream(2)
                testScheduler.advanceTimeBy(1.seconds)
                verify(exactly = 1) { mockPlayer.trackSelectionParameters = any() }
                // Loading the new track, however long it takes
                viewModel.onPlaybackStateChanged(Player.STATE_BUFFERING)
                testScheduler.advanceTimeBy(30.seconds)
                viewModel.onPlaybackStateChanged(Player.STATE_READY)
                Assert.assertEquals(emptyList<Long>(), requestedBitrates())

                // Nothing had to be loaded this time
                viewModel.changeSubtitleStream(2)
                testScheduler.advanceTimeBy(1.minutes)
                viewModel.onPlaybackStateChanged(Player.STATE_BUFFERING)
                testScheduler.advanceTimeBy(21.seconds)
                Assert.assertEquals(listOf(loweredLimit), requestedBitrates())
            } finally {
                unmockkObject(TrackSelectionUtils)
            }
        }

    @Test
    fun `A stall still counts after pausing and resuming`() =
        runTest(testDispatcher) {
            val viewModel = createWeakConnectionViewModel()
            every { mockPlayer.playbackState } returns Player.STATE_BUFFERING
            viewModel.onPlaybackStateChanged(Player.STATE_BUFFERING)
            repeat(4) {
                testScheduler.advanceTimeBy(2.seconds)
                every { mockPlayer.playWhenReady } returns false
                viewModel.onPlayWhenReadyChanged(false, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
                testScheduler.advanceTimeBy(10.seconds)
                every { mockPlayer.playWhenReady } returns true
                viewModel.onPlayWhenReadyChanged(true, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            }
            // It is one stall of 8 seconds so far
            testScheduler.advanceTimeBy(11.seconds)
            Assert.assertEquals(emptyList<Long>(), requestedBitrates())
            testScheduler.advanceTimeBy(2.seconds)
            Assert.assertEquals(listOf(loweredLimit), requestedBitrates())
        }

    @Test
    fun `The quality isn't lowered while a chosen bitrate is about to load`() =
        runTest(testDispatcher) {
            val viewModel = createWeakConnectionViewModel()
            stall(viewModel, times = 2)
            // Work for the main thread has to wait for its turn, as on a device
            WholphinDispatchers.IO = StandardTestDispatcher(testScheduler)
            every { mockPlayer.currentPosition } answers {
                viewModel.onPlaybackStateChanged(Player.STATE_BUFFERING)
                60_000
            }
            val chosen = 80 * AppPreference.MEGA_BIT
            viewModel.changeMaxBitrate(chosen)
            testScheduler.runCurrent()
            Assert.assertEquals(listOf(chosen), requestedBitrates())
        }

    private val unplayable = PlaybackException("unplayable", null, PlaybackException.ERROR_CODE_DECODING_FAILED)

    /** Direct play is lowered to a conversion */
    private suspend fun TestScope.createLoweredViewModel(): PlaybackViewModel {
        val viewModel = createWeakConnectionViewModel()
        every { mockApi.createUrl(any(), any(), any(), any()) } returns videoStreamUrl
        setHeavySource(heavySource.copy(supportsDirectPlay = false, supportsDirectStream = false, transcodingUrl = "/transcode"))
        stall(viewModel)
        Assert.assertEquals(PlayMethod.TRANSCODE, viewModel.state.value.currentPlayback?.playMethod)
        setHeavySource()
        clearMocks(mockPlayer, answers = false)
        every { mockPlayer.currentPosition } returns 90_000
        return viewModel
    }

    @Test
    fun `Goes back to the original once if the lowered quality can't be played`() =
        runTest(testDispatcher) {
            val viewModel = createLoweredViewModel()
            viewModel.onPlayerError(unplayable)
            testScheduler.runCurrent()
            Assert.assertEquals(listOf(loweredLimit, limit), requestedBitrates())
            Assert.assertEquals(LoadingState.Success, viewModel.state.value.loading)
            Assert.assertEquals(PlayMethod.DIRECT_PLAY, viewModel.state.value.currentPlayback?.playMethod)
            verify(exactly = 1) { mockPlayer.setMediaItem(any(), 90_000L) }
            verify(exactly = 1) { mockPlayer.prepare() }
            verify(exactly = 1) { mockPlayer.play() }

            // Not lowered again
            viewModel.onPlaybackStateChanged(Player.STATE_READY)
            stall(viewModel, times = 5)
            Assert.assertEquals(listOf(loweredLimit, limit), requestedBitrates())

            // The next error is handled as usual
            viewModel.onPlayerError(unplayable)
            testScheduler.runCurrent()
            val requests = mutableListOf<PlaybackInfoDto>()
            coVerify { mockMediaInfoApi.getPostedPlaybackInfo(any(), capture(requests)) }
            Assert.assertEquals(listOf(true, true, false), requests.map { it.enableDirectPlay })
        }

    @Test
    fun `Going back to the original doesn't wake a sleeping player`() =
        runTest(testDispatcher) {
            val viewModel = createLoweredViewModel()
            sleepExpired = true
            viewModel.onPlayerError(unplayable)
            testScheduler.runCurrent()
            Assert.assertEquals(listOf(loweredLimit, limit), requestedBitrates())
            verify(exactly = 1) { mockPlayer.prepare() }
            verify(exactly = 0) { mockPlayer.play() }
        }

    @Test
    fun `A chosen bitrate that can't be played shows the error`() =
        runTest(testDispatcher) {
            val viewModel = createLoweredViewModel()
            setHeavySource(heavySource.copy(supportsDirectPlay = false, supportsDirectStream = false, transcodingUrl = "/transcode"))
            viewModel.changeMaxBitrate(8 * AppPreference.MEGA_BIT)
            testScheduler.runCurrent()
            viewModel.onPlayerError(unplayable)
            testScheduler.runCurrent()
            Assert.assertTrue(viewModel.state.value.loading is LoadingState.Error)
            Assert.assertEquals(listOf(loweredLimit, 8 * AppPreference.MEGA_BIT), requestedBitrates())
        }

    @Test
    fun `A speed chosen for a film carries on to the next one without a message`() =
        runTest(testDispatcher) {
            val viewModel = createSpeedViewModel(movie, movie2, episode1, movie3)
            viewModel.setPlaybackSpeed(1.25f)

            suspend fun next(expected: Float) {
                viewModel.playNextUp()
                testScheduler.advanceUntilIdle()
                Assert.assertEquals(1f, viewModel.state.value.playbackSpeed)
                reportAudioDecoder(viewModel)
                Assert.assertEquals(expected, viewModel.state.value.playbackSpeed)
            }
            next(1.25f)
            verify(exactly = 0) { Toast.makeText(any(), any<CharSequence>(), any()) }
            // An episode has its own
            next(1.5f)
            verify(exactly = 1) { Toast.makeText(any(), any<CharSequence>(), any()) }
            next(1.25f)
            verify(exactly = 1) { Toast.makeText(any(), any<CharSequence>(), any()) }
        }

    @Test
    fun `A speed doesn't carry on from a series or after going back to normal`() =
        runTest(testDispatcher) {
            val other = episode(seriesId = UUID.randomUUID(), name = "Other")
            val viewModel = createSpeedViewModel(episode1, movie, other, movie2)
            // Remembered, then chosen for the series
            reportAudioDecoder(viewModel)
            viewModel.setPlaybackSpeed(2f)

            suspend fun checkNextIsNormal() {
                viewModel.playNextUp()
                testScheduler.advanceUntilIdle()
                reportAudioDecoder(viewModel)
                Assert.assertEquals(1f, viewModel.state.value.playbackSpeed)
            }
            checkNextIsNormal()
            viewModel.setPlaybackSpeed(1.25f)
            checkNextIsNormal()
            viewModel.setPlaybackSpeed(1f)
            checkNextIsNormal()
        }

    @Test
    fun `A carried on speed isn't used for intros and live TV`() =
        runTest(testDispatcher) {
            val live = movie3.copy(type = BaseItemKind.TV_CHANNEL)
            val viewModel =
                createSpeedViewModel(
                    listOf(PlaylistItem.Media(BaseItem(movie)), PlaylistItem.Intro(BaseItem(intro)), PlaylistItem.Media(BaseItem(live))),
                )
            every {
                mockVideosApi.getVideoStreamUrl(itemId = live.id, mediaSourceId = any(), static = any(), tag = any(), playSessionId = any())
            } returns videoStreamUrl
            viewModel.setPlaybackSpeed(1.25f)
            repeat(2) {
                viewModel.playNextUp()
                testScheduler.advanceUntilIdle()
                reportAudioDecoder(viewModel)
                Assert.assertEquals(1f, viewModel.state.value.playbackSpeed)
            }
            Assert.assertEquals(live.id, viewModel.state.value.currentPlayback?.itemId)
        }

    /** A player as the session needs it, with every command available */
    private fun setupSessionPlayer() {
        every { mockPlayer.applicationLooper } returns Looper.getMainLooper()
        every { mockPlayer.availableCommands } returns Player.Commands.Builder().addAllCommands().build()
        every { mockPlayer.isCommandAvailable(any()) } returns true
        every { mockPlayer.playbackParameters } returns PlaybackParameters.DEFAULT
        every { mockPlayer.currentTimeline } returns
            SinglePeriodTimeline(10_000_000, true, false, false, null, MediaItem.EMPTY)
        every { mockPlayer.currentTracks } returns Tracks.EMPTY
        every { mockPlayer.currentAdGroupIndex } returns -1
        every { mockPlayer.currentAdIndexInAdGroup } returns -1
        every { mockPlayer.trackSelectionParameters } returns TrackSelectionParameters.DEFAULT
        every { mockPlayer.audioAttributes } returns AudioAttributes.DEFAULT
        every { mockPlayer.currentCues } returns CueGroup.EMPTY_TIME_ZERO
        every { mockPlayer.deviceInfo } returns androidx.media3.common.DeviceInfo.UNKNOWN
        every { mockPlayer.mediaMetadata } returns MediaMetadata.EMPTY
        every { mockPlayer.playlistMetadata } returns MediaMetadata.EMPTY
        every { mockPlayer.videoSize } returns VideoSize.UNKNOWN
        every { mockPlayer.surfaceSize } returns Size.UNKNOWN
        every { mockPlayer.playerError } returns null
        every { mockPlayer.volume } returns 1f
        every { mockPlayer.playWhenReady } returns true
        every { mockPlayer.playbackState } returns Player.STATE_ENDED
    }

    private fun sessionPlayer(): Player {
        val sessionPlayer = slot<Player>()
        verify { mockPlayerFactory.createMediaSession(capture(sessionPlayer)) }
        return sessionPlayer.captured
    }

    private suspend fun TestScope.checkContinues(play: (PlaybackViewModel, Player) -> Unit) {
        setupSessionPlayer()
        val viewModel = createUnattendedViewModel()
        val sessionPlayer = sessionPlayer()
        viewModel.onPlaybackStateChanged(Player.STATE_ENDED)
        testScheduler.advanceUntilIdle()
        Assert.assertTrue(viewModel.state.value.stillWatching)
        clearMocks(mockPlayer, answers = false)

        val loaded = holdLoading(movie2)
        // Also pressed again, before and while the next item is loading
        repeat(2) { play(viewModel, sessionPlayer) }
        testScheduler.advanceUntilIdle()
        play(viewModel, sessionPlayer)
        testScheduler.advanceUntilIdle()
        verify(exactly = 0) { mockPlayer.play() }
        verify(exactly = 0) { mockPlayer.playWhenReady = any() }
        verify(exactly = 0) { mockPlayer.seekToDefaultPosition() }
        verify(exactly = 0) { mockPlayer.seekTo(any<Long>()) }

        loaded.complete(Unit)
        testScheduler.advanceUntilIdle()
        Assert.assertEquals(listOf(movie2.id), playedItems())
        Assert.assertEquals(1, viewModel.state.value.playlistIndex)
        Assert.assertTrue(viewModel.shouldAutoPlayNextUp())
    }

    @Test
    fun `Play from the media session continues from the card`() =
        runTest(testDispatcher) {
            checkContinues { _, player -> Util.handlePlayPauseButtonAction(player) }
        }

    @Test
    fun `Play from the media session continues also if going back to the start comes last`() =
        runTest(testDispatcher) {
            checkContinues { _, player ->
                player.play()
                player.seekToDefaultPosition()
            }
        }

    @Test
    fun `Play requests from the server continue from the card`() =
        runTest(testDispatcher) {
            checkContinues { viewModel, _ -> requestPlaystate(viewModel, PlaystateCommand.PLAY_PAUSE) }
        }

    @Test
    fun `Unpause requests from the server continue from the card`() =
        runTest(testDispatcher) {
            checkContinues { viewModel, _ -> requestPlaystate(viewModel, PlaystateCommand.UNPAUSE) }
        }

    private fun TestScope.requestPlaystate(
        viewModel: PlaybackViewModel,
        command: PlaystateCommand,
    ) {
        backgroundScope.launch(testDispatcher) {
            viewModel.handlePlaystateRequest(PlaystateRequest(command = command))
        }
        testScheduler.runCurrent()
    }

    @Test
    fun `Play without a card or before the end isn't continuing`() =
        runTest(testDispatcher) {
            setupSessionPlayer()
            val viewModel = createPlaylistViewModel()
            val sessionPlayer = sessionPlayer()
            clearMocks(mockPlayer, answers = false)
            // Ended without a card
            Util.handlePlayPauseButtonAction(sessionPlayer)
            requestPlaystate(viewModel, PlaystateCommand.PLAY_PAUSE)
            verify(exactly = 2) { mockPlayer.seekToDefaultPosition() }
            verify(exactly = 1) { mockPlayer.playWhenReady = true }
            verify(exactly = 1) { mockPlayer.play() }

            // The card is shown during the credits
            viewModel.onPlaybackStateChanged(Player.STATE_ENDED)
            testScheduler.advanceUntilIdle()
            Assert.assertNotNull(viewModel.state.value.nextUp)
            every { mockPlayer.playbackState } returns Player.STATE_READY
            sessionPlayer.play()
            requestPlaystate(viewModel, PlaystateCommand.UNPAUSE)
            testScheduler.advanceUntilIdle()
            verify(exactly = 2) { mockPlayer.playWhenReady = true }
            verify(exactly = 2) { mockPlayer.play() }
            Assert.assertEquals(0, viewModel.state.value.playlistIndex)
        }
}
