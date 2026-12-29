package com.github.damontecres.wholphin.ui.fits

import com.github.damontecres.wholphin.data.CurrentUser
import com.github.damontecres.wholphin.data.ServerRepository
import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.services.Candidate
import com.github.damontecres.wholphin.services.CandidateKind
import com.github.damontecres.wholphin.services.FitsInLibrary
import com.github.damontecres.wholphin.services.FitsInService
import com.github.damontecres.wholphin.services.NavigationManager
import com.github.damontecres.wholphin.test.movie
import com.github.damontecres.wholphin.test.server
import com.github.damontecres.wholphin.test.user
import com.github.damontecres.wholphin.util.DataLoadingState
import com.github.damontecres.wholphin.util.WholphinDispatchers
import com.github.damontecres.wholphin.util.configure
import com.github.damontecres.wholphin.util.reset
import com.github.damontecres.wholphin.util.successValue
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FitsViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val server = server()
    private val user = user(server.id)
    private val current = MutableStateFlow<CurrentUser?>(CurrentUser(server, user))
    private val repository =
        mockk<ServerRepository>(relaxed = true) {
            every { current } returns this@FitsViewModelTest.current
            every { currentUser } answers {
                this@FitsViewModelTest
                    .current.value
                    ?.user
            }
        }
    private val fitsIn = mockk<FitsInService>()
    private val navigation = mockk<NavigationManager>(relaxed = true)

    private val items = List(3) { BaseItem(movie(name = "Film $it")) }

    private val state get() = viewModel.state.value
    private lateinit var viewModel: FitsViewModel

    private fun create(series: Boolean = false) {
        viewModel = FitsViewModel(repository, fitsIn, navigation, mockk(relaxed = true), series)
    }

    private fun library(vararg minutes: Int) =
        minutes.zip(items).let { pairs ->
            FitsInLibrary(
                pairs.map { (time, item) -> Candidate(item.id, time, CandidateKind.FILM) },
                pairs.associate { (_, item) -> item.id to item },
            )
        }

    @Before
    fun setUp() {
        WholphinDispatchers.configure(dispatcher)
        coEvery { fitsIn.load(any(), any()) } coAnswers {
            delay(1_000)
            library(15, 35, 85)
        }
    }

    @After
    fun tearDown() = WholphinDispatchers.reset()

    @Test
    fun `Films open with the longest choice`() =
        runTest(dispatcher) {
            create()
            runCurrent()
            assertEquals(FitsState(90, DataLoadingState.Loading), state)
            advanceUntilIdle()
            assertEquals(items.reversed(), state.fits.successValue)
            coVerify(exactly = 1) { fitsIn.load(user.id, false) }
        }

    @Test
    fun `Opened from TV, it is about episodes`() =
        runTest(dispatcher) {
            create(series = true)
            advanceUntilIdle()
            assertEquals(60, state.minutes)
            assertEquals(listOf(items[1], items[0]), state.fits.successValue)
            coVerify(exactly = 1) { fitsIn.load(user.id, true) }
        }

    @Test
    fun `An error can be retried`() =
        runTest(dispatcher) {
            coEvery { fitsIn.load(any(), any()) } throws IllegalStateException("down")
            create()
            advanceUntilIdle()
            assertTrue(state.fits is DataLoadingState.Error)

            coEvery { fitsIn.load(any(), any()) } returns library(15)
            viewModel.loadFits()
            assertEquals(DataLoadingState.Loading, state.fits)
            advanceUntilIdle()
            assertEquals(listOf(items[0]), state.fits.successValue)
        }

    @Test
    fun `The choices of time share one list`() =
        runTest(dispatcher) {
            create()
            runCurrent()
            // Changed before the list was there
            viewModel.selectMinutes(40)
            assertEquals(DataLoadingState.Loading, state.fits)
            advanceUntilIdle()
            assertEquals(listOf(items[1], items[0]), state.fits.successValue)
            viewModel.selectMinutes(20)
            assertEquals(listOf(items[0]), state.fits.successValue)
            coVerify(exactly = 1) { fitsIn.load(user.id, false) }
        }

    @Test
    fun `Coming back refreshes what is shown`() =
        runTest(dispatcher) {
            create()
            advanceUntilIdle()
            viewModel.onShown()
            advanceUntilIdle()
            coVerify(exactly = 1) { fitsIn.load(any(), any()) }

            coEvery { fitsIn.load(any(), any()) } returns library(15)
            val destination = items[0].destination()
            viewModel.navigateTo(destination)
            verify { navigation.navigateTo(destination) }
            viewModel.onShown()
            // The old list stays until the new one is there
            assertEquals(3, state.fits.successValue?.size)
            advanceUntilIdle()
            assertEquals(1, state.fits.successValue?.size)
        }

    @Test
    fun `Another user sees nothing of the last one`() =
        runTest(dispatcher) {
            create()
            advanceUntilIdle()
            viewModel.selectMinutes(20)
            // Still loading while the user is switched
            viewModel.loadFits()
            runCurrent()

            current.value = null
            advanceUntilIdle()
            assertEquals(FitsState(90), state)

            val other = user(server.id)
            current.value = CurrentUser(server, other)
            advanceUntilIdle()
            assertEquals(items.reversed(), state.fits.successValue)
            coVerify(exactly = 1) { fitsIn.load(other.id, false) }
        }
}
