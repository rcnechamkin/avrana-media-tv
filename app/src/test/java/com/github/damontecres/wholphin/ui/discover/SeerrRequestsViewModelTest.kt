package com.github.damontecres.wholphin.ui.discover

import android.content.Context
import com.github.damontecres.wholphin.api.seerr.model.MediaInfo
import com.github.damontecres.wholphin.api.seerr.model.MediaRequest
import com.github.damontecres.wholphin.api.seerr.model.MovieDetails
import com.github.damontecres.wholphin.api.seerr.model.UserUserIdRequestsGet200Response
import com.github.damontecres.wholphin.data.ServerRepository
import com.github.damontecres.wholphin.data.model.DiscoverItem
import com.github.damontecres.wholphin.data.model.SeerrAvailability
import com.github.damontecres.wholphin.data.model.SeerrItemType
import com.github.damontecres.wholphin.services.DiscoverCache
import com.github.damontecres.wholphin.services.SeerrServerRepository
import com.github.damontecres.wholphin.services.SeerrService
import com.github.damontecres.wholphin.services.SeerrState
import com.github.damontecres.wholphin.test.server
import com.github.damontecres.wholphin.test.user
import com.github.damontecres.wholphin.util.DataLoadingState
import com.github.damontecres.wholphin.util.WholphinDispatchers
import com.github.damontecres.wholphin.util.configure
import com.github.damontecres.wholphin.util.reset
import com.github.damontecres.wholphin.util.successValue
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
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
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class SeerrRequestsViewModelTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val dispatcher = StandardTestDispatcher()
    private var user = user(server().id)
    private val repository = mockk<ServerRepository> { every { currentUser } answers { this@SeerrRequestsViewModelTest.user } }
    private val seerr = mockk<SeerrService>()
    private val connection = MutableStateFlow(SeerrState())

    /** The ids of the films requested. The request ids are 100 more. */
    private var films = listOf(1, 2, 3)
    private var down = emptySet<Int>()

    @Before
    fun setUp() {
        WholphinDispatchers.configure(dispatcher)
        coEvery { seerr.api.requestApi.requestGet(any(), any(), any(), any(), any(), any(), any()) } coAnswers {
            delay(1_000)
            check(films.isNotEmpty()) { "down" }
            UserUserIdRequestsGet200Response(
                results = films.map { MediaRequest(id = 100 + it, status = 2, media = MediaInfo(tmdbId = it), type = "movie") },
            )
        }
        coEvery { seerr.api.moviesApi.movieMovieIdGet(any(), any()) } answers {
            val film = firstArg<Int>()
            check(film !in down) { "down" }
            mockk<MovieDetails> { every { id } returns film }
        }
        coEvery { seerr.createDiscoverItem(any<MovieDetails>()) } answers { item(firstArg<MovieDetails>().id!!) }
    }

    @After
    fun tearDown() = WholphinDispatchers.reset()

    private fun item(id: Int) =
        DiscoverItem(id, SeerrItemType.MOVIE, "Film $id", null, null, SeerrAvailability.AVAILABLE, null, null, null, null, null)

    /** As after opening the page again */
    private fun create() =
        SeerrRequestsViewModel(
            mockk<Context> { every { cacheDir } returns folder.root },
            repository,
            mockk<SeerrServerRepository> { every { connection } returns this@SeerrRequestsViewModelTest.connection },
            seerr,
            DiscoverCache(mockk<Context> { every { cacheDir } returns folder.root }),
            mockk(relaxed = true),
            mockk(relaxed = true),
        )

    private val SeerrRequestsViewModel.shown get() =
        state.value.requests.successValue
            ?.map { it.item.id }

    @Test
    fun `The page opens with what it showed last time, then updates`() =
        runTest(dispatcher) {
            val first = create()
            runCurrent()
            assertEquals(DataLoadingState.Loading, first.state.value.requests)
            advanceUntilIdle()
            assertEquals(listOf(1, 2, 3), first.shown)

            films = listOf(4, 1, 2)
            val second = create()
            runCurrent()
            assertEquals(listOf(1, 2, 3), second.shown)
            advanceUntilIdle()
            assertEquals(listOf(4, 1, 2), second.shown)
        }

    @Test
    fun `A failure doesn't take away what is shown`() =
        runTest(dispatcher) {
            create()
            advanceUntilIdle()
            down = setOf(2)
            val oneDown = create()
            advanceUntilIdle()
            assertEquals(listOf(1, 2, 3), oneDown.shown)

            films = emptyList()
            val allDown = create()
            advanceUntilIdle()
            assertEquals(listOf(1, 2, 3), allDown.shown)
        }

    @Test
    fun `Another user sees nothing of it`() =
        runTest(dispatcher) {
            create()
            advanceUntilIdle()
            user = user(server().id)
            films = emptyList()
            val other = create()
            runCurrent()
            assertEquals(DataLoadingState.Loading, other.state.value.requests)
            advanceUntilIdle()
            assertTrue(other.state.value.requests is DataLoadingState.Error)
        }
}
