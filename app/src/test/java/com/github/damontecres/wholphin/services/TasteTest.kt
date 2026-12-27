package com.github.damontecres.wholphin.services

import com.github.damontecres.wholphin.data.CurrentUser
import com.github.damontecres.wholphin.data.ServerRepository
import com.github.damontecres.wholphin.test.episode
import com.github.damontecres.wholphin.test.movie
import com.github.damontecres.wholphin.test.server
import com.github.damontecres.wholphin.test.user
import com.github.damontecres.wholphin.ui.successQueryResult
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.libraryApi
import org.jellyfin.sdk.api.operations.LibraryApi
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.ItemFilter
import org.jellyfin.sdk.model.api.request.GetItemsRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

class TasteTest {
    private fun show(
        name: String,
        vararg genres: String,
        rating: Float? = 7f,
    ) = TasteTitle(UUID.randomUUID(), name, true, genres.toSet(), rating)

    private val sitcom = show("Sitcom", "comedy", "family")
    private val drama = show("Drama", "drama", "crime")
    private val watched = List(6) { show("Watched $it", "comedy", "family") }
    private val taste = Taste(watched, listOf(sitcom, drama))

    @Test
    fun `What is like the watched shows is picked more often, but not always`() {
        val random = Random(1)
        val picks = List(1_000) { taste.pick(emptySet(), random)!!.id }.groupingBy { it }.eachCount()
        assertTrue("$picks", picks.getValue(sitcom.id) > 2 * picks.getValue(drama.id))
        assertTrue("$picks", picks.getValue(drama.id) > 50)
    }

    @Test
    fun `Genre counts less for films, and rating for both`() {
        val film = sitcom.copy(id = UUID.randomUUID(), isSeries = false)
        val better = drama.copy(id = UUID.randomUUID(), rating = 9f)
        val unrated = drama.copy(id = UUID.randomUUID(), rating = null)
        val taste = Taste(watched, listOf(sitcom, drama, film, better, unrated))
        assertTrue(taste.weight(film) < taste.weight(sitcom))
        assertTrue(taste.weight(better) > taste.weight(drama))
        assertTrue(taste.weight(unrated).isFinite())
    }

    @Test
    fun `The reason is the last watched title with about the same genres, or none`() {
        assertEquals("Watched 0", taste.because(sitcom))
        assertNull(taste.because(drama))
        assertEquals("Watched 0", taste.because(sitcom.copy(isSeries = false)))
        val film = watched[0].copy(name = "Film", isSeries = false)
        assertEquals("Watched 1", Taste(listOf(film) + watched.drop(1), listOf(sitcom, drama)).because(sitcom))
        assertNull(taste.because(show("Other", "comedy", "war", "history", "music")))
    }

    @Test
    fun `Films and shows have the same genres`() {
        assertEquals(listOf("sci-fi", "fantasy"), sharedGenres("Sci-Fi & Fantasy"))
        assertEquals(listOf("sci-fi"), sharedGenres("Science Fiction"))
        assertEquals(listOf("comedy"), sharedGenres("Comedy"))
    }

    @Test
    fun `Titles without genres or ratings, and an empty library, are no failure`() {
        val bare = show("Bare", rating = null)
        assertEquals(bare.id, Taste(watched, listOf(bare)).pick(emptySet())?.id)
        assertNull(Taste(watched, emptyList()).pick(emptySet()))
        assertNull(taste.pick(setOf(sitcom.id, drama.id)))
    }

    private fun service(
        films: List<BaseItemDto>,
        episodes: List<BaseItemDto>,
        unwatched: List<BaseItemDto>,
        requests: MutableList<GetItemsRequest> = mutableListOf(),
        scope: CoroutineScope = CoroutineScope(Dispatchers.Unconfined),
        slowness: Duration = Duration.ZERO,
    ): Pair<TasteService, UUID> {
        val server = server()
        val user = user(server.id)
        val libraryApi = mockk<LibraryApi>()
        coEvery { libraryApi.getItems(capture(requests)) } coAnswers {
            delay(slowness)
            val request = firstArg<GetItemsRequest>()
            successQueryResult(
                when {
                    request.ids?.isNotEmpty() == true ->
                        request.ids!!.map { movie(id = it, name = "Show").copy(type = BaseItemKind.SERIES, genres = listOf("Comedy")) }

                    request.filters?.contains(ItemFilter.IS_UNPLAYED) == true -> unwatched

                    request.includeItemTypes?.contains(BaseItemKind.EPISODE) == true -> episodes

                    else -> films
                },
            )
        }
        val repository =
            mockk<ServerRepository> {
                every { current } returns MutableStateFlow(CurrentUser(server, user))
                every { currentUser } returns user
            }
        val api = mockk<ApiClient> { every { this@mockk.libraryApi } returns libraryApi }
        return TasteService(api, repository, scope) to user.id
    }

    @Test
    fun `A show in progress isn't picked, and everything is looked up once`() =
        runTest {
            val started = UUID.randomUUID()
            val fresh = movie()
            val requests = mutableListOf<GetItemsRequest>()
            val (service, userId) =
                service(
                    films = List(3) { movie() },
                    episodes = List(2) { episode(seriesId = started) },
                    unwatched = listOf(movie(id = started).copy(type = BaseItemKind.SERIES), fresh),
                    requests = requests,
                )
            repeat(5) { assertEquals(fresh.id, service.pick(userId, emptySet())?.id) }
            assertNull(service.pick(userId, setOf(fresh.id)))
            assertEquals(4, requests.size)
        }

    @Test
    fun `Somebody new gets no tips`() =
        runTest {
            // One episode was a try, so this is two titles
            val episodes = listOf(episode(seriesId = UUID.randomUUID()))
            val (service, userId) = service(List(2) { movie() }, episodes, listOf(movie()))
            assertNull(service.pick(userId, emptySet()))
            val (other, otherId) = service(List(3) { movie() }, episodes, listOf(movie()))
            assertNotNull(other.pick(otherId, emptySet()))
        }

    @Test
    fun `A slow server is asked once, and its answer is used for a later pick`() =
        runTest {
            val requests = mutableListOf<GetItemsRequest>()
            val film = movie()
            val (service, userId) =
                service(List(3) { movie() }, emptyList(), listOf(film), requests, backgroundScope, 10.seconds)
            assertNull(service.pick(userId, emptySet()))
            assertEquals(film.id, service.pick(userId, emptySet())?.id)
            assertEquals(3, requests.size)
            assertTrue(requests.all { it.enableUserData == false })
        }
}
