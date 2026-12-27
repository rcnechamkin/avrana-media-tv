package com.github.damontecres.wholphin.services

import com.github.damontecres.wholphin.data.CurrentUser
import com.github.damontecres.wholphin.data.ServerRepository
import com.github.damontecres.wholphin.test.movie
import com.github.damontecres.wholphin.test.server
import com.github.damontecres.wholphin.test.user
import com.github.damontecres.wholphin.ui.successQueryResult
import com.github.damontecres.wholphin.util.WholphinDispatchers
import com.github.damontecres.wholphin.util.configure
import com.github.damontecres.wholphin.util.reset
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.libraryApi
import org.jellyfin.sdk.api.operations.LibraryApi
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.ItemFilter
import org.jellyfin.sdk.model.api.ItemSortBy
import org.jellyfin.sdk.model.api.UserItemDataDto
import org.jellyfin.sdk.model.api.request.GetItemsRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class SurpriseServiceTest {
    private fun watchedData(id: UUID) =
        UserItemDataDto(
            playbackPositionTicks = 0,
            playCount = 1,
            isFavorite = false,
            played = true,
            key = "",
            itemId = id,
        )

    private val dispatcher = StandardTestDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val server = server()
    private val user = user(server.id)
    private val current = MutableStateFlow<CurrentUser?>(CurrentUser(server, user))
    private val repository =
        mockk<ServerRepository> {
            every { current } returns this@SurpriseServiceTest.current
            every { currentUser } answers {
                this@SurpriseServiceTest
                    .current.value
                    ?.user
            }
        }
    private val libraryApi = mockk<LibraryApi>()
    private val api = mockk<ApiClient> { every { libraryApi } returns this@SurpriseServiceTest.libraryApi }
    private val requests = mutableListOf<GetItemsRequest>()
    private var unwatched = emptyList<BaseItemDto>()
    private val taste = mockk<TasteService> { coEvery { pick(any(), any()) } returns null }
    private lateinit var service: SurpriseService

    @Before
    fun setUp() {
        WholphinDispatchers.configure(dispatcher)
        coEvery { libraryApi.getItems(capture(requests)) } answers {
            val request = requests.last()
            successQueryResult(
                unwatched.filter { it.id !in request.excludeItemIds.orEmpty() }.shuffled().take(request.limit ?: 100),
            )
        }
        service = SurpriseService(api, repository, taste, scope)
    }

    @After
    fun tearDown() {
        scope.cancel()
        WholphinDispatchers.reset()
    }

    private suspend fun pickId(exclude: Set<UUID> = emptySet()) = service.pick(user.id, exclude)?.id

    @Test
    fun `Asks for the user's unwatched films and series in random order`() =
        runTest(dispatcher) {
            unwatched = listOf(movie())
            pickId()
            val request = requests.single()
            assertEquals(user.id, request.userId)
            assertEquals(true, request.recursive)
            assertEquals(listOf(BaseItemKind.MOVIE, BaseItemKind.SERIES), request.includeItemTypes?.toList())
            assertEquals(listOf(ItemFilter.IS_UNPLAYED), request.filters?.toList())
            assertEquals(listOf(ItemSortBy.RANDOM), request.sortBy?.toList())
        }

    @Test
    fun `Something they may like comes first, with the reason, unless it was watched meanwhile`() =
        runTest(dispatcher) {
            val watched = movie().let { it.copy(userData = watchedData(it.id)) }
            val liked = movie()
            coEvery { taste.pick(any(), any()) } answers {
                val exclude = secondArg<Set<UUID>>()
                listOf(watched, liked).firstOrNull { it.id !in exclude }?.let { TastePick(it.id, "Seen") }
            }
            coEvery { libraryApi.getItems(match<GetItemsRequest> { it.ids?.isNotEmpty() == true }) } answers {
                val ids = firstArg<GetItemsRequest>().ids!!
                successQueryResult(listOf(watched, liked).filter { it.id in ids })
            }
            assertEquals(liked.id, pickId())
            assertEquals("Seen", service.because(user.id, liked.id))
            assertNull(service.because(user.id, watched.id))
            // Nothing else they may like, so anything else
            unwatched = listOf(movie())
            assertEquals(unwatched.single().id, pickId(setOf(liked.id, watched.id)))
        }

    @Test
    fun `Nobody sees why something was picked for somebody else`() =
        runTest(dispatcher) {
            val film = movie()
            unwatched = listOf(film)
            coEvery { taste.pick(user.id, any()) } returns TastePick(film.id, "Seen")
            assertEquals(film.id, pickId())
            assertEquals("Seen", service.because(user.id, film.id))
            val other = UUID.randomUUID()
            assertNull(service.because(other, film.id))
            assertEquals(film.id, service.pick(other, emptySet())?.id)
            assertNull(service.because(other, film.id))
        }

    @Test
    fun `Nothing is picked twice until everything was`() =
        runTest(dispatcher) {
            unwatched = List(25) { movie() }
            val picks = List(25) { pickId() }
            assertEquals(unwatched.map { it.id }.toSet(), picks.toSet())
            // Then it starts over
            assertNotNull(pickId())
        }

    @Test
    fun `Only the last 30 picks are remembered`() =
        runTest(dispatcher) {
            unwatched = List(31) { movie() }
            val picks = List(31) { pickId() }
            assertEquals(31, picks.toSet().size)
            // Everything but the first pick is recent
            assertEquals(picks.first(), pickId())
        }

    @Test
    fun `Excluded items are never picked, not even when starting over`() =
        runTest(dispatcher) {
            unwatched = List(3) { movie() }
            val excluded = unwatched.first().id
            repeat(10) { assertTrue(pickId(setOf(excluded)) != excluded) }
            assertNull(pickId(unwatched.map { it.id }.toSet()))
        }

    @Test
    fun `More excluded items than fit in a request are still not picked`() =
        runTest(dispatcher) {
            unwatched = List(110) { movie() }
            val excluded = unwatched.take(109).map { it.id }.toSet()
            assertEquals(unwatched.last().id, pickId(excluded))
            assertEquals(100, requests.last().excludeItemIds?.size)
        }

    @Test
    fun `Nothing unwatched is no failure`() =
        runTest(dispatcher) {
            assertNull(pickId())
            assertEquals(1, requests.size)
        }

    @Test
    fun `Recent picks are forgotten when the user changes`() =
        runTest(dispatcher) {
            unwatched = List(2) { movie() }
            val first = pickId()
            advanceUntilIdle()
            pickId()
            assertEquals(listOf(first), requests.last().excludeItemIds?.toList())

            val other = user(server.id)
            current.value = CurrentUser(server, other)
            advanceUntilIdle()
            service.pick(other.id, emptySet())
            assertTrue(requests.last().excludeItemIds!!.isEmpty())
            // An answer that arrives late isn't remembered for whoever left
            pickId()

            current.value = CurrentUser(server, user)
            advanceUntilIdle()
            pickId()
            assertTrue(requests.last().excludeItemIds!!.isEmpty())
        }

    @Test
    fun `Something new is found however many were picked before`() =
        runTest(dispatcher) {
            unwatched = List(300) { movie() }
            val excluded = unwatched.take(299).map { it.id }.toSet()
            repeat(10) { assertEquals(unwatched.last().id, pickId(excluded)) }
        }
}
