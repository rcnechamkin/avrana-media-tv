package com.github.damontecres.wholphin.test

import androidx.lifecycle.viewModelScope
import com.github.damontecres.wholphin.data.ServerRepository
import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.data.model.HomeRowConfig
import com.github.damontecres.wholphin.data.model.HomeRowViewOptions
import com.github.damontecres.wholphin.data.model.ServerUserConfig
import com.github.damontecres.wholphin.preferences.AppPreferences
import com.github.damontecres.wholphin.preferences.UserPreferences
import com.github.damontecres.wholphin.services.HomeDataService
import com.github.damontecres.wholphin.services.HomePageResolvedSettings
import com.github.damontecres.wholphin.services.HomePageSettingsSource
import com.github.damontecres.wholphin.services.HomeRowConfigDisplay
import com.github.damontecres.wholphin.services.HomeSettingsService
import com.github.damontecres.wholphin.services.NavDrawerService
import com.github.damontecres.wholphin.services.SavedHome
import com.github.damontecres.wholphin.services.SavedHomeRow
import com.github.damontecres.wholphin.services.SavedStateStore
import com.github.damontecres.wholphin.services.UserPreferencesService
import com.github.damontecres.wholphin.ui.main.HomeState
import com.github.damontecres.wholphin.ui.main.HomeViewModel
import com.github.damontecres.wholphin.ui.main.closestShownRow
import com.github.damontecres.wholphin.ui.main.isDrawn
import com.github.damontecres.wholphin.ui.util.EmptyStringProvider
import com.github.damontecres.wholphin.util.HomeRowLoadingState
import com.github.damontecres.wholphin.util.LoadingState
import com.github.damontecres.wholphin.util.ServerConnection
import com.github.damontecres.wholphin.util.WholphinDispatchers
import com.github.damontecres.wholphin.util.configure
import com.github.damontecres.wholphin.util.reset
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.jellyfin.sdk.api.client.exception.TimeoutException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class TestHomeRowJobs {
    private val dispatcher = StandardTestDispatcher()
    private val userId = UUID.randomUUID()
    private val user = ServerUserConfig(userId)
    private val repository = mockk<ServerRepository>()
    private val settingsService = mockk<HomeSettingsService>()
    private val data = mockk<HomeDataService>()
    private val nav = mockk<NavDrawerService>()
    private val preferences = mockk<UserPreferencesService>()
    private val saved = mockk<SavedStateStore>(relaxed = true)
    private val currentUserDto = MutableStateFlow<ServerUserConfig?>(null)
    private val currentSettings = MutableStateFlow(HomePageResolvedSettings.EMPTY)
    private val connection = MutableStateFlow(ServerConnection.CONNECTED)
    private val reconnects = MutableStateFlow(0)
    private val rowConfig = HomeRowConfig.ContinueWatching()
    private val settings =
        HomePageResolvedSettings(
            userId,
            HomePageSettingsSource.LOCAL,
            listOf(
                HomeRowConfigDisplay(0, EmptyStringProvider, rowConfig),
            ),
        )
    private val dummyRowState = HomeRowLoadingState.Success(EmptyStringProvider, emptyList())
    private lateinit var viewModel: HomeViewModel

    @Before
    fun setUp() {
        WholphinDispatchers.configure(dispatcher)
        every { repository.currentUserDtoFlow } returns currentUserDto
        every { repository.connection } returns connection
        every { repository.reconnects } returns reconnects
        every { repository.reportFailure(any()) } just Runs
        coEvery { saved.getHome(any()) } returns null
        every { settingsService.currentSettings } returns currentSettings
        coEvery { preferences.getCurrent() } returns UserPreferences(AppPreferences.getDefaultInstance(), null)
        coEvery { nav.getAllUserLibraries(any(), any()) } returns emptyList()
        viewModel =
            HomeViewModel(
                context = mockk(relaxed = true),
                navigationManager = mockk(),
                serverRepository = repository,
                serverReportService = mockk(),
                navDrawerService = nav,
                homeSettingsService = settingsService,
                homeDataService = data,
                favoriteWatchManager = mockk(),
                datePlayedService = mockk(relaxed = true),
                backdropService = mockk(),
                userPreferencesService = preferences,
                mediaManagementService = mockk(),
                latestNextUpService = mockk(),
                savedStateStore = saved,
            )
    }

    @After
    fun tearDown() {
        viewModel.viewModelScope.cancel()
        WholphinDispatchers.reset()
    }

    @Test
    fun cancellingLoadCancelsInFlightRowRequests() =
        runTest(dispatcher) {
            runCurrent()
            var completed = 0
            coEvery { data.fetchDataForRow(any(), any(), any(), any(), any(), any(), any(), any()) } coAnswers {
                delay(5_000)
                completed++
                dummyRowState
            }
            val loadJob = launch { viewModel.loadHomeRows(user, settings) }
            runCurrent()
            loadJob.cancel()
            advanceUntilIdle()
            assertEquals(0, completed)
        }

    @Test
    fun cancellationExceptionIsNotMappedToRowError() =
        runTest(dispatcher) {
            runCurrent()
            coEvery { data.fetchDataForRow(any(), any(), any(), any(), any(), any(), any(), any()) } coAnswers {
                throw CancellationException("Simulated row cancellation")
            }
            val loadJob = launch { viewModel.loadHomeRows(user, settings) }
            advanceUntilIdle()
            assertTrue(loadJob.isCancelled)
            val rows = viewModel.state.value.homeRows
            val hasError = rows.any { it is HomeRowLoadingState.Error }
            assertFalse(hasError)
        }

    @Test
    fun rowScopeRemainsViewModelScopeAfterLoadCompletes() =
        runTest(dispatcher) {
            runCurrent()
            val scopeSlot = slot<CoroutineScope>()
            coEvery {
                data.fetchDataForRow(
                    any(),
                    capture(scopeSlot),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                )
            } returns dummyRowState

            viewModel.loadHomeRows(user, settings)
            advanceUntilIdle()

            assertTrue(scopeSlot.isCaptured)
            val captured = scopeSlot.captured
            assertSame(viewModel.viewModelScope, captured)
            assertTrue(captured.isActive)
        }

    @Test
    fun pageShowsBeforeTheSlowestRow() =
        runTest(dispatcher) {
            runCurrent()
            val filled = HomeRowLoadingState.Success(EmptyStringProvider, listOf(mockk<BaseItem>(relaxed = true)))
            val delays = ArrayDeque(listOf(2_000L, 1_000L, 60_000L))
            coEvery { data.fetchDataForRow(any(), any(), any(), any(), any(), any(), any(), any()) } coAnswers {
                delay(delays.removeFirst())
                filled
            }
            val rows = List(3) { HomeRowConfigDisplay(it, EmptyStringProvider, rowConfig) }
            launch { viewModel.loadHomeRows(user, HomePageResolvedSettings(userId, HomePageSettingsSource.LOCAL, rows)) }

            // Only the second row is there, so the focus would start in the wrong place
            advanceTimeBy(1_500)
            assertEquals(LoadingState.Loading, viewModel.state.value.loadingState)

            advanceTimeBy(1_000)
            assertEquals(LoadingState.Success, viewModel.state.value.loadingState)
            assertTrue(viewModel.state.value.homeRows[2] is HomeRowLoadingState.Pending)

            advanceUntilIdle()
            assertEquals(LoadingState.Success, viewModel.state.value.refreshState)
            assertTrue(viewModel.state.value.homeRows.all { it is HomeRowLoadingState.Success })
        }

    private val item = mockk<BaseItem>(relaxed = true)
    private val savedRow =
        SavedHomeRow(rowConfig, EmptyStringProvider, listOf(item), HomeRowViewOptions(), rowConfig, false)

    private fun shownItems() = (viewModel.state.value.homeRows.single() as HomeRowLoadingState.Success).items

    @Test
    fun savedHomeShowsAtOnceAndIsReplacedByTheServers() =
        runTest(dispatcher) {
            coEvery { saved.getHome(userId) } returns SavedHome(1, listOf(savedRow))
            val fresh = mockk<BaseItem>(relaxed = true)
            coEvery { data.fetchDataForRow(any(), any(), any(), any(), any(), any(), any(), any()) } coAnswers {
                delay(5_000)
                HomeRowLoadingState.Success(EmptyStringProvider, listOf(fresh))
            }
            currentUserDto.value = user
            runCurrent()
            assertEquals(LoadingState.Success, viewModel.state.value.loadingState)
            assertSame(item, shownItems().single())

            currentSettings.value = settings
            advanceTimeBy(1_000)
            assertEquals(LoadingState.Success, viewModel.state.value.loadingState)
            assertSame(item, shownItems().single())

            advanceUntilIdle()
            assertSame(fresh, shownItems().single())
            coVerify(exactly = 1) { saved.saveHome(userId, any()) }
        }

    @Test
    fun savedHomeStaysWhileTheServerIsDown() =
        runTest(dispatcher) {
            coEvery { saved.getHome(userId) } returns SavedHome(1, listOf(savedRow))
            coEvery { data.fetchDataForRow(any(), any(), any(), any(), any(), any(), any(), any()) } throws
                TimeoutException("down")
            currentUserDto.value = user
            currentSettings.value = settings
            advanceUntilIdle()
            assertSame(item, shownItems().single())
            coVerify { repository.reportFailure(any()) }
            coVerify(exactly = 0) { saved.saveHome(any(), any()) }

            // Loads again by itself, also when the user and settings are the same as before
            coEvery { data.fetchDataForRow(any(), any(), any(), any(), any(), any(), any(), any()) } returns dummyRowState
            reconnects.value++
            advanceUntilIdle()
            assertEquals(dummyRowState, viewModel.state.value.homeRows.single())
        }

    @Test
    fun savedHomeStaysWhenARowWasAddedAboveIt() =
        runTest(dispatcher) {
            coEvery { saved.getHome(userId) } returns SavedHome(1, listOf(savedRow))
            coEvery { data.fetchDataForRow(any(), any(), any(), any(), any(), any(), any(), any()) } coAnswers {
                delay(5_000)
                dummyRowState
            }
            currentUserDto.value = user
            runCurrent()
            val added = HomeRowConfigDisplay(1, EmptyStringProvider, HomeRowConfig.NextUp())
            currentSettings.value = settings.copy(rows = listOf(added) + settings.rows)
            runCurrent()
            val state = viewModel.state.value
            assertEquals(LoadingState.Success, state.loadingState)
            assertTrue(state.homeRows[0] is HomeRowLoadingState.Pending)
            assertSame(item, (state.homeRows[1] as HomeRowLoadingState.Success).items.single())
            // The focus can't stay where the new row is still loading
            assertEquals(1, closestShownRow(state.homeRows, 0))
        }

    @Test
    fun nothingSavedAndNoServerIsAnError() =
        runTest(dispatcher) {
            currentUserDto.value = user
            connection.value = ServerConnection.OFFLINE
            advanceUntilIdle()
            assertTrue(viewModel.state.value.loadingState is LoadingState.Error)
        }

    @Test
    fun anotherUsersRowsAreNotKept() =
        runTest(dispatcher) {
            coEvery { saved.getHome(userId) } returns SavedHome(1, listOf(savedRow))
            currentUserDto.value = user
            runCurrent()
            assertEquals(1, viewModel.state.value.homeRows.size)
            currentUserDto.value = ServerUserConfig(UUID.randomUUID())
            runCurrent()
            assertTrue(viewModel.state.value.homeRows.isEmpty())
        }

    @Test
    fun waitingForSeerrDelaysNoOtherRow() =
        runTest(dispatcher) {
            runCurrent()
            val filled = HomeRowLoadingState.Success(EmptyStringProvider, listOf(item))
            coEvery { data.fetchDataForRow(any(), any(), any(), any(), any(), any(), any(), any()) } coAnswers {
                delay(if (firstArg<HomeRowConfig>() is HomeRowConfig.AvranaRequestedAvailable) 15_000 else 1_000)
                filled
            }
            // As many as may load at the same time, followed by the others
            val configs = List(4) { HomeRowConfig.AvranaRequestedAvailable() } + List(8) { rowConfig }
            val rows = configs.mapIndexed { index, config -> HomeRowConfigDisplay(index, EmptyStringProvider, config) }
            launch { viewModel.loadHomeRows(user, HomePageResolvedSettings(userId, HomePageSettingsSource.LOCAL, rows)) }

            // Still only four of the others at a time
            advanceTimeBy(1_001)
            assertEquals(4, viewModel.state.value.homeRows.count { it is HomeRowLoadingState.Success })
            advanceTimeBy(1_000)
            val states = viewModel.state.value.homeRows
            assertTrue(states.take(4).all { it is HomeRowLoadingState.Pending })
            assertTrue(states.drop(4).all { it is HomeRowLoadingState.Success })
            advanceUntilIdle()
            assertTrue(viewModel.state.value.homeRows.all { it is HomeRowLoadingState.Success })
        }

    @Test
    fun homeIsDrawnOnceARowHasItems() {
        val filled = HomeRowLoadingState.Success(EmptyStringProvider, listOf(item))
        val pending = HomeRowLoadingState.Pending(EmptyStringProvider)
        assertFalse(HomeState.EMPTY.isDrawn)
        assertFalse(HomeState.EMPTY.copy(loadingState = LoadingState.Loading, homeRows = listOf(pending, filled)).isDrawn)
        assertFalse(HomeState.EMPTY.copy(loadingState = LoadingState.Success, homeRows = listOf(dummyRowState)).isDrawn)
        assertTrue(HomeState.EMPTY.copy(loadingState = LoadingState.Success, homeRows = listOf(dummyRowState, filled)).isDrawn)
    }

    @Test
    fun focusMovesToTheClosestRowWithItems() {
        val filled = HomeRowLoadingState.Success(EmptyStringProvider, listOf(item))
        assertEquals(3, closestShownRow(listOf(filled, dummyRowState, dummyRowState, filled), 2))
        assertEquals(null, closestShownRow(listOf(dummyRowState), 0))
    }
}
