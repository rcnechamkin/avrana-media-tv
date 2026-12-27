package com.github.damontecres.wholphin.ui.pick

import com.github.damontecres.wholphin.data.CurrentUser
import com.github.damontecres.wholphin.data.ServerRepository
import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.services.Candidate
import com.github.damontecres.wholphin.services.CandidateKind
import com.github.damontecres.wholphin.services.FitsInLibrary
import com.github.damontecres.wholphin.services.FitsInService
import com.github.damontecres.wholphin.services.NavigationManager
import com.github.damontecres.wholphin.services.SurpriseService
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class PickViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val server = server()
    private val user = user(server.id)
    private val current = MutableStateFlow<CurrentUser?>(CurrentUser(server, user))
    private val repository =
        mockk<ServerRepository>(relaxed = true) {
            every { current } returns this@PickViewModelTest.current
            every { currentUser } answers {
                this@PickViewModelTest
                    .current.value
                    ?.user
            }
        }
    private val surprise = mockk<SurpriseService> { every { because(any(), any()) } returns null }
    private val fitsIn = mockk<FitsInService>()
    private val navigation = mockk<NavigationManager>(relaxed = true)

    private val items = List(3) { BaseItem(movie(name = "Film $it")) }

    private val state get() = viewModel.state.value
    private lateinit var viewModel: PickViewModel

    private fun create() {
        viewModel = PickViewModel(repository, surprise, fitsIn, navigation, mockk(relaxed = true))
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
        unwatched(items)
        coEvery { fitsIn.load(any()) } coAnswers {
            delay(1_000)
            library(15, 35, 85)
        }
    }

    @After
    fun tearDown() = WholphinDispatchers.reset()

    private fun unwatched(items: List<BaseItem>) =
        coEvery { surprise.pick(any(), any()) } coAnswers {
            delay(1_000)
            items.firstOrNull { it.id !in secondArg<Set<UUID>>() }
        }

    @Test
    fun `Shows a pick after loading, and loads nothing else`() =
        runTest(dispatcher) {
            create()
            runCurrent()
            assertEquals(DataLoadingState.Loading, state.pick)
            advanceUntilIdle()
            assertEquals(items[0], state.pick.successValue)
            assertFalse(state.onlyOne)
            coVerify(exactly = 1) { surprise.pick(user.id, emptySet()) }
            coVerify(exactly = 0) { fitsIn.load(any()) }
        }

    @Test
    fun `Another one shows everything before it starts over`() =
        runTest(dispatcher) {
            create()
            advanceUntilIdle()
            val shown =
                List(4) {
                    val item = state.pick.successValue
                    viewModel.anotherOne()
                    // Pressing it again while waiting does nothing, and the pick stays on the screen
                    viewModel.anotherOne()
                    runCurrent()
                    assertEquals(item, state.pick.successValue)
                    advanceUntilIdle()
                    item
                }
            assertEquals(items + items[0], shown)
        }

    @Test
    fun `The reason belongs to the pick`() =
        runTest(dispatcher) {
            every { surprise.because(user.id, items[0].id) } returns "Watched Film"
            create()
            advanceUntilIdle()
            assertEquals("Watched Film", state.because)
            viewModel.anotherOne()
            advanceUntilIdle()
            assertNull(state.because)
        }

    @Test
    fun `The only one stays`() =
        runTest(dispatcher) {
            unwatched(items.take(1))
            create()
            advanceUntilIdle()
            viewModel.anotherOne()
            advanceUntilIdle()
            assertEquals(items[0], state.pick.successValue)
            assertTrue(state.onlyOne)
        }

    @Test
    fun `Everything watched is no error`() =
        runTest(dispatcher) {
            unwatched(emptyList())
            create()
            advanceUntilIdle()
            assertEquals(DataLoadingState.Success(null), state.pick)
        }

    @Test
    fun `An error can be retried`() =
        runTest(dispatcher) {
            coEvery { surprise.pick(any(), any()) } throws IllegalStateException("down")
            coEvery { fitsIn.load(any()) } throws IllegalStateException("down")
            create()
            advanceUntilIdle()
            assertTrue(state.pick is DataLoadingState.Error)
            viewModel.selectMinutes(20)
            advanceUntilIdle()
            assertTrue(state.fits is DataLoadingState.Error)

            unwatched(items)
            coEvery { fitsIn.load(any()) } returns library(15)
            viewModel.anotherOne()
            viewModel.loadFits()
            assertEquals(DataLoadingState.Loading, state.pick)
            assertEquals(DataLoadingState.Loading, state.fits)
            advanceUntilIdle()
            assertEquals(items[0], state.pick.successValue)
            assertEquals(listOf(items[0]), state.fits.successValue)
        }

    @Test
    fun `The choices of time share one list`() =
        runTest(dispatcher) {
            create()
            advanceUntilIdle()
            viewModel.selectMinutes(20)
            assertEquals(DataLoadingState.Loading, state.fits)
            // Changed before the list was there
            viewModel.selectMinutes(40)
            advanceUntilIdle()
            assertEquals(listOf(items[1], items[0]), state.fits.successValue)
            viewModel.selectMinutes(90)
            assertEquals(items.reversed(), state.fits.successValue)
            viewModel.selectMinutes(null)
            assertNull(state.minutes)
            coVerify(exactly = 1) { fitsIn.load(user.id) }
        }

    @Test
    fun `Coming back refreshes what is shown`() =
        runTest(dispatcher) {
            create()
            advanceUntilIdle()
            viewModel.selectMinutes(90)
            advanceUntilIdle()
            viewModel.onShown()
            advanceUntilIdle()
            coVerify(exactly = 1) { fitsIn.load(any()) }

            val watched = items[0].copy(data = items[0].data.copy(name = "Refreshed"))
            coEvery { surprise.refresh(user.id, items[0]) } returns watched
            coEvery { fitsIn.load(any()) } returns library(15)
            val destination = items[0].destination()
            viewModel.navigateTo(destination)
            verify { navigation.navigateTo(destination) }
            viewModel.onShown()
            // The old list stays until the new one is there
            assertEquals(3, state.fits.successValue?.size)
            advanceUntilIdle()
            assertEquals(watched, state.pick.successValue)
            assertEquals(1, state.fits.successValue?.size)
        }

    @Test
    fun `Another user sees nothing of the last one`() =
        runTest(dispatcher) {
            create()
            advanceUntilIdle()
            viewModel.selectMinutes(90)
            advanceUntilIdle()
            // Still loading while the user is switched
            viewModel.anotherOne()
            runCurrent()

            current.value = null
            advanceUntilIdle()
            assertEquals(PickState(), state)

            val other = user(server.id)
            current.value = CurrentUser(server, other)
            advanceUntilIdle()
            assertEquals(items[0], state.pick.successValue)
            coVerify(exactly = 1) { surprise.pick(other.id, emptySet()) }
            viewModel.selectMinutes(90)
            advanceUntilIdle()
            coVerify(exactly = 1) { fitsIn.load(other.id) }
        }
}
