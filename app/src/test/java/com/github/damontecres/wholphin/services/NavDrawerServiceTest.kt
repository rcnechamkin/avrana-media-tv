package com.github.damontecres.wholphin.services

import com.github.damontecres.wholphin.data.CurrentUser
import com.github.damontecres.wholphin.data.ServerPreferencesDao
import com.github.damontecres.wholphin.data.ServerRepository
import com.github.damontecres.wholphin.data.model.JellyfinServer
import com.github.damontecres.wholphin.data.model.JellyfinUser
import com.github.damontecres.wholphin.data.model.NavDrawerPinnedItem
import com.github.damontecres.wholphin.data.model.NavPinType
import com.github.damontecres.wholphin.data.model.ServerUserConfig
import com.github.damontecres.wholphin.ui.nav.NavDrawerItem
import com.github.damontecres.wholphin.ui.nav.ServerNavDrawerItem
import com.github.damontecres.wholphin.ui.successResponse
import com.github.damontecres.wholphin.util.WholphinDispatchers
import com.github.damontecres.wholphin.util.configure
import com.github.damontecres.wholphin.util.reset
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.exception.InvalidStatusException
import org.jellyfin.sdk.api.client.exception.TimeoutException
import org.jellyfin.sdk.api.client.extensions.liveTvApi
import org.jellyfin.sdk.api.client.extensions.userViewApi
import org.jellyfin.sdk.api.operations.LiveTvApi
import org.jellyfin.sdk.api.operations.UserViewApi
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.CollectionType
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class NavDrawerServiceTest {
    private val dispatcher = StandardTestDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    private val api = mockk<ApiClient>()
    private val userViewApi = mockk<UserViewApi>()
    private val liveTvApi = mockk<LiveTvApi>()
    private val repository = mockk<ServerRepository>(relaxed = true)
    private val seerr = mockk<SeerrServerRepository>()
    private val preferencesDao =
        mockk<ServerPreferencesDao> { every { getNavDrawerPinnedItems(any<JellyfinUser>()) } returns emptyList() }
    private val savedState = mockk<SavedStateStore>(relaxed = true)

    private val server = JellyfinServer(UUID.randomUUID(), "server", "http://localhost", null)
    private val current = MutableStateFlow<CurrentUser?>(null)
    private val currentUserDto = MutableStateFlow<ServerUserConfig?>(null)
    private val reconnects = MutableStateFlow(0)
    private val discoverActive = MutableStateFlow(false)
    private lateinit var service: NavDrawerService

    private fun user() = JellyfinUser(id = UUID.randomUUID(), name = null, serverId = server.id, accessToken = null)

    private val user = user()

    private val movies = view("Films", CollectionType.MOVIES)
    private val recordings = view("Recordings", CollectionType.BOOKS)

    private fun view(
        name: String,
        type: CollectionType?,
    ) = mockk<BaseItemDto> {
        val id = UUID.randomUUID()
        every { this@mockk.id } returns id
        every { this@mockk.name } returns name
        every { this@mockk.type } returns BaseItemKind.COLLECTION_FOLDER
        every { collectionType } returns type
    }

    @Before
    fun setUp() {
        WholphinDispatchers.configure(dispatcher)
        every { api.userViewApi } returns userViewApi
        every { api.liveTvApi } returns liveTvApi
        every { repository.current } returns current
        every { repository.currentServer } answers { current.value?.server }
        every { repository.currentUserFlow } returns current.map { it?.user }
        every { repository.currentUserDtoFlow } returns currentUserDto
        every { repository.reconnects } returns reconnects
        every { seerr.active } returns discoverActive
        coEvery { savedState.getLibraries(any()) } returns null
        coEvery { userViewApi.getUserViews(userId = any()) } coAnswers {
            delay(1_000)
            successResponse(mockk { every { items } returns listOf(movies, recordings) })
        }
        coEvery { liveTvApi.getRecordingFolders(userId = any()) } coAnswers {
            delay(1_000)
            successResponse(mockk { every { items } returns listOf(recordings) })
        }
        service =
            NavDrawerService(
                context = mockk(relaxed = true),
                coroutineScope = scope,
                api = api,
                serverRepository = repository,
                serverPreferencesDao = preferencesDao,
                seerrServerRepository = seerr,
                musicService = mockk<MusicService> { every { state } returns MutableStateFlow(MusicServiceState.EMPTY) },
                savedStateStore = savedState,
            )
        service.timeSource = dispatcher.scheduler.timeSource
    }

    @After
    fun tearDown() {
        scope.cancel()
        WholphinDispatchers.reset()
    }

    private fun signIn(user: JellyfinUser?) {
        current.value = user?.let { CurrentUser(server, it) }
        currentUserDto.value = user?.let { ServerUserConfig(it.id) }
    }

    private fun verifyRequests(
        count: Int,
        userId: UUID = user.id,
    ) = coVerify(exactly = count) { userViewApi.getUserViews(userId = userId) }

    @Test
    fun `The drawer and later callers share one answer`() =
        runTest(dispatcher) {
            signIn(user)
            // Home asks while the drawer is still waiting
            runCurrent()
            launch { service.getAllUserLibraries(user.id, false) }
            advanceTimeBy(500)
            // Seerr's sign-in makes the drawer start over
            discoverActive.value = true
            advanceUntilIdle()
            assertEquals(1, service.state.value.allLibraries.size)
            advanceTimeBy(20_000)
            assertEquals("Films", service.getAllUserLibraries(user.id, false).single().name)
            verifyRequests(1)

            advanceTimeBy(10_001)
            service.getAllUserLibraries(user.id, false)
            verifyRequests(2)
        }

    @Test
    fun `Playlists are part of My List, which comes after the libraries and before Discover`() =
        runTest(dispatcher) {
            serverHas(movies, view("Playlists", CollectionType.PLAYLISTS), view("Shows", CollectionType.TVSHOWS))
            discoverActive.value = true
            signIn(user)
            advanceUntilIdle()
            assertEquals(listOf("Films", "Shows", "My List", "Discover"), names(service.state.value.items))
            // Other pages still know about the library
            assertEquals(3, service.state.value.allLibraries.size)
        }

    private fun serverHas(vararg views: BaseItemDto) =
        coEvery { userViewApi.getUserViews(userId = any()) } returns
            successResponse(mockk { every { items } returns views.toList() })

    private fun shownNames() = service.state.value.allLibraries.map { it.name }

    private fun names(items: List<NavDrawerItem>) =
        items.map {
            when (it) {
                NavDrawerItem.MyList -> "My List"
                NavDrawerItem.Discover -> "Discover"
                else -> (it as ServerNavDrawerItem).name
            }
        }

    private fun pin(
        id: String,
        order: Int,
        type: NavPinType = NavPinType.PINNED,
    ) = NavDrawerPinnedItem(user.rowId, id, type, order)

    @Test
    fun `The order somebody chose before there was My List is kept`() =
        runTest(dispatcher) {
            val shows = view("Shows", CollectionType.TVSHOWS)
            serverHas(movies, shows)
            every { preferencesDao.getNavDrawerPinnedItems(user) } returns
                listOf(
                    pin("a_favorites", 0),
                    pin(ServerNavDrawerItem.getId(shows.id), 1),
                    pin(ServerNavDrawerItem.getId(movies.id), 2),
                    pin(NavDrawerItem.Discover.id, 3),
                    pin("a_pick", 4),
                )
            service.updateNavDrawer(user, ServerUserConfig(user.id), true)
            // After Shows, which it follows by default
            assertEquals(listOf("Shows", "My List", "Films", "Discover"), names(service.state.value.items))

            every { preferencesDao.getNavDrawerPinnedItems(user) } returns
                listOf(pin(NavDrawerItem.MyList.id, 0), pin(NavDrawerItem.Discover.id, 1, NavPinType.UNPINNED))
            service.updateNavDrawer(user, ServerUserConfig(user.id), true)
            assertEquals(NavDrawerItem.MyList, service.state.value.items.last())
            assertEquals(listOf(NavDrawerItem.Discover), service.state.value.moreItems)
        }

    @Test
    fun `Whoever hid Favorites doesn't get My List instead`() =
        runTest(dispatcher) {
            every { preferencesDao.getNavDrawerPinnedItems(user) } returns
                listOf(pin("a_favorites", 1, NavPinType.UNPINNED))
            service.updateNavDrawer(user, ServerUserConfig(user.id), false)
            assertEquals(listOf(NavDrawerItem.MyList), service.state.value.moreItems)
        }

    @Test
    fun `A library that appears while the app is open shows up`() =
        runTest(dispatcher) {
            every { repository.currentUserDto } answers { currentUserDto.value }
            signIn(user)
            advanceUntilIdle()
            assertEquals(listOf("Films"), shownNames())
            val playlists = view("Playlists", CollectionType.PLAYLISTS)
            serverHas(movies, playlists)

            // When the app comes back
            advanceTimeBy(30_001)
            service.refresh()
            advanceUntilIdle()
            assertEquals(listOf("Films", "Playlists"), shownNames())
            assertEquals(2, service.state.value.items.size)
            // The drawer used the same answer
            verifyRequests(2)
            coVerify(exactly = 1) { savedState.saveLibraries(user.id, match { it.size == 2 }) }

            // And when another page asks, such as Home
            serverHas(movies)
            advanceTimeBy(30_001)
            service.getAllUserLibraries(user.id, false)
            advanceUntilIdle()
            assertEquals(listOf("Films"), shownNames())
            verifyRequests(3)
        }

    @Test
    fun `The drawer isn't loaded again when nothing changed, or for somebody else`() =
        runTest(dispatcher) {
            every { repository.currentUserDto } answers { currentUserDto.value }
            signIn(user)
            advanceUntilIdle()
            advanceTimeBy(30_001)
            service.refresh()
            advanceUntilIdle()
            verifyRequests(2)
            coVerify(exactly = 1) { savedState.saveLibraries(any(), any()) }

            serverHas(movies, view("Playlists", CollectionType.PLAYLISTS))
            service.getAllUserLibraries(UUID.randomUUID(), false)
            advanceUntilIdle()
            assertEquals(listOf("Films"), shownNames())
        }

    @Test
    fun `A refresh that fails leaves the drawer as it is`() =
        runTest(dispatcher) {
            every { repository.currentUserDto } answers { currentUserDto.value }
            signIn(user)
            advanceUntilIdle()
            coEvery { userViewApi.getUserViews(userId = any()) } throws TimeoutException("down")
            advanceTimeBy(30_001)
            service.refresh()
            advanceUntilIdle()
            assertEquals(listOf("Films"), shownNames())
        }

    @Test
    fun `Libraries and recording folders are asked for at the same time`() =
        runTest(dispatcher) {
            val libraries = service.getAllUserLibraries(user.id, true)
            assertEquals(1_000, currentTime)
            assertEquals(listOf(false, true), libraries.map { it.isRecordingFolder })
        }

    @Test
    fun `No access to recordings isn't an error`() =
        runTest(dispatcher) {
            coEvery { liveTvApi.getRecordingFolders(userId = any()) } throws InvalidStatusException(403)
            assertEquals("Films", service.getAllUserLibraries(user.id, true).single().name)
            // Access to TV is part of what was asked
            service.getAllUserLibraries(user.id, false)
            verifyRequests(2)
        }

    @Test
    fun `Another user, or the same one again, gets a fresh answer`() =
        runTest(dispatcher) {
            val other = user()
            signIn(user)
            advanceUntilIdle()
            signIn(other)
            advanceUntilIdle()
            verifyRequests(1, other.id)
            signIn(null)
            advanceUntilIdle()
            signIn(other)
            advanceUntilIdle()
            verifyRequests(2, other.id)
            verifyRequests(1)
        }

    @Test
    fun `A reconnect makes one fresh request`() =
        runTest(dispatcher) {
            signIn(user)
            advanceUntilIdle()
            reconnects.value++
            advanceUntilIdle()
            service.getAllUserLibraries(user.id, false)
            verifyRequests(2)
        }

    @Test
    fun `A refresh asks the server and is then shared`() =
        runTest(dispatcher) {
            service.getAllUserLibraries(user.id, false)
            service.getAllUserLibraries(user.id, false, refresh = true)
            verifyRequests(2)
            service.getAllUserLibraries(user.id, false)
            verifyRequests(2)
        }

    @Test
    fun `A failure isn't kept`() =
        runTest(dispatcher) {
            coEvery { userViewApi.getUserViews(userId = any()) } throws TimeoutException("down")
            val failure = runCatching { service.getAllUserLibraries(user.id, false) }.exceptionOrNull()
            assertTrue(failure is TimeoutException)
            coEvery { userViewApi.getUserViews(userId = any()) } returns
                successResponse(mockk { every { items } returns listOf(movies) })
            assertEquals("Films", service.getAllUserLibraries(user.id, false).single().name)
        }
}
