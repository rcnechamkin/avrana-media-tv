package com.github.damontecres.wholphin.services

import com.github.damontecres.wholphin.WholphinApplication
import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.preferences.AppPreferences
import com.github.damontecres.wholphin.preferences.HomePagePreferences
import com.github.damontecres.wholphin.services.CandidateKind.FILM
import com.github.damontecres.wholphin.services.CandidateKind.NEXT_UP
import com.github.damontecres.wholphin.services.CandidateKind.RESUME
import com.github.damontecres.wholphin.test.episode
import com.github.damontecres.wholphin.test.movie
import com.github.damontecres.wholphin.ui.successQueryResult
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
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
import org.jellyfin.sdk.model.extensions.inWholeTicks
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.UUID
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class FitsInTest {
    private val userId = UUID.randomUUID()
    private val api = mockk<ApiClient>()
    private val libraryApi = mockk<LibraryApi>()
    private val nextUpService = mockk<LatestNextUpService>()
    private val preferencesService = mockk<UserPreferencesService>()
    private val service = FitsInService(api, nextUpService, preferencesService)

    private val requests = mutableListOf<GetItemsRequest>()

    /** What the server has, in the order of its runtime */
    private var films = emptyList<BaseItemDto>()

    @Before
    fun setUp() {
        mockkObject(WholphinApplication.Companion)
        every { WholphinApplication.instance } returns mockk(relaxed = true)
        every { api.libraryApi } returns libraryApi
        coEvery { libraryApi.getItems(capture(requests)) } answers {
            val request = requests.last()
            successQueryResult(films.drop(request.startIndex!!).take(request.limit!!))
        }
        coEvery { preferencesService.getCurrent() } returns
            mockk {
                every { appPreferences } returns
                    AppPreferences
                        .newBuilder()
                        .setHomePagePreferences(HomePagePreferences.newBuilder().setMaxDaysNextUp(7))
                        .build()
            }
        started()
    }

    @After
    fun tearDown() = unmockkObject(WholphinApplication.Companion)

    private fun started(
        resume: List<BaseItemDto> = emptyList(),
        nextUp: List<BaseItemDto> = emptyList(),
    ) {
        coEvery { nextUpService.getResume(userId, any(), true, any()) } returns resume.map { BaseItem(it) }
        coEvery { nextUpService.getNextUp(userId, any(), any(), false, any(), any(), any()) } returns nextUp.map { BaseItem(it) }
    }

    private fun candidate(
        minutes: Int?,
        kind: CandidateKind = FILM,
        id: UUID = UUID.randomUUID(),
    ) = Candidate(id, minutes, kind)

    private fun film(
        runtime: Duration?,
        position: Duration = Duration.ZERO,
        id: UUID = UUID.randomUUID(),
    ) = movie(id).copy(
        runTimeTicks = runtime?.inWholeTicks,
        userData =
            UserItemDataDto(
                playbackPositionTicks = position.inWholeTicks,
                playCount = 0,
                isFavorite = false,
                played = false,
                key = "",
                itemId = id,
            ),
    )

    private fun List<BaseItem>.ids() = map { it.id }

    @Test
    fun `The closest to the limit comes first, and nothing is longer`() {
        val candidates = listOf(9, 41, 38, 40, 90).map { candidate(it) }
        assertEquals(listOf(40, 38, 9), fitsIn(candidates, 40).map { it.minutes })
    }

    @Test
    fun `Unknown runtimes are left out`() {
        assertTrue(fitsIn(listOf(candidate(null), candidate(null, RESUME)), 90).isEmpty())
    }

    @Test
    fun `Started things come before new films of the same length`() {
        val candidates = listOf(candidate(30), candidate(30, NEXT_UP), candidate(30, RESUME), candidate(31))
        assertEquals(listOf(FILM, RESUME, NEXT_UP, FILM), fitsIn(candidates, 40).map { it.kind })
    }

    @Test
    fun `Something listed twice counts as the one to resume`() {
        val id = UUID.randomUUID()
        val unknown = UUID.randomUUID()
        val candidates =
            listOf(candidate(80, FILM, id), candidate(15, RESUME, id), candidate(10, FILM, unknown), candidate(null, RESUME, unknown))
        assertEquals(listOf(candidate(15, RESUME, id)), fitsIn(candidates, 90))
    }

    @Test
    fun `Resumed items count with their remaining time`() =
        runTest {
            val resumed = film(120.minutes, 85.minutes)
            val next = episode(seriesId = UUID.randomUUID()).copy(runTimeTicks = 22.minutes.inWholeTicks)
            val short = film(39.minutes)
            films = listOf(short, film(40.minutes + 1.seconds), resumed)
            started(resume = listOf(resumed, film(null, 5.minutes)), nextUp = listOf(next))

            val library = service.load(userId, false)
            assertEquals(listOf(films[1].id, short.id, resumed.id), library.fitsIn(60).ids())
            assertEquals(listOf(short.id, resumed.id), library.fitsIn(40).ids())
            assertTrue(library.fitsIn(20).isEmpty())
            // One request for all of the choices
            assertEquals(1, requests.size)

            // Neither the films nor a request for them
            assertEquals(listOf(next.id), service.load(userId, true).fitsIn(60).ids())
            assertEquals(1, requests.size)
            coVerify(exactly = 1) { nextUpService.getNextUp(userId, any(), any(), false, 7, any(), any()) }
        }

    @Test
    fun `Films near 90 minutes are found behind hundreds of short ones`() =
        runTest {
            films = List(450) { film(5.minutes) } + film(89.minutes) + List(400) { film(95.minutes) }
            val library = service.load(userId, false)
            assertEquals(films[450].id, library.fitsIn(90).first().id)
            assertEquals(451, library.fitsIn(90).size)
            // The third page ends with a film that is too long, so there is no fourth
            assertEquals(listOf(0, 200, 400), requests.map { it.startIndex })
            requests.forEach {
                assertEquals(userId, it.userId)
                assertEquals(listOf(BaseItemKind.MOVIE), it.includeItemTypes?.toList())
                assertEquals(listOf(ItemFilter.IS_UNPLAYED), it.filters?.toList())
                assertEquals(ItemSortBy.RUNTIME, it.sortBy?.first())
                assertEquals(false, it.collapseBoxSetItems)
            }
        }

    @Test
    fun `Paging stops at the end of the list`() =
        runTest {
            films = List(400) { film(5.minutes) }
            assertEquals(400, service.load(userId, false).fitsIn(20).size)
            assertEquals(3, requests.size)
        }

    @Test
    fun `Paging stops after 2000 films, even if their runtime is unknown`() =
        runTest {
            films = List(2_500) { film(null) }
            assertTrue(service.load(userId, false).fitsIn(90).isEmpty())
            assertEquals(10, requests.size)
        }
}
