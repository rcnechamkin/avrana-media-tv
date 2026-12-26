package com.github.damontecres.wholphin.services

import com.github.damontecres.wholphin.api.seerr.model.PublicSettings
import com.github.damontecres.wholphin.api.seerr.model.Season
import com.github.damontecres.wholphin.api.seerr.model.TvDetails
import com.github.damontecres.wholphin.api.seerr.model.User
import com.github.damontecres.wholphin.data.CurrentUser
import com.github.damontecres.wholphin.data.ServerRepository
import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.data.model.DiscoverItem
import com.github.damontecres.wholphin.data.model.SeerrAvailability
import com.github.damontecres.wholphin.data.model.SeerrItemType
import com.github.damontecres.wholphin.test.episode
import com.github.damontecres.wholphin.test.item
import com.github.damontecres.wholphin.test.movie
import com.github.damontecres.wholphin.test.server
import com.github.damontecres.wholphin.test.user
import com.github.damontecres.wholphin.ui.successQueryResult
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
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.libraryApi
import org.jellyfin.sdk.api.client.extensions.showApi
import org.jellyfin.sdk.api.operations.LibraryApi
import org.jellyfin.sdk.api.operations.ShowApi
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

private const val REQUEST = 32
private const val REQUEST_4K_TV = 4096

@OptIn(ExperimentalCoroutinesApi::class)
class NextSeasonOfferServiceTest {
    private val dispatcher = StandardTestDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val server = server()
    private val user = user(server.id)
    private val current = MutableStateFlow<CurrentUser?>(CurrentUser(server, user))
    private val repository =
        mockk<ServerRepository> {
            every { current } returns this@NextSeasonOfferServiceTest.current
            every { currentUser } answers {
                this@NextSeasonOfferServiceTest
                    .current.value
                    ?.user
            }
        }
    private val libraryApi = mockk<LibraryApi>()
    private val showApi = mockk<ShowApi>()
    private val api =
        mockk<ApiClient> {
            every { libraryApi } returns this@NextSeasonOfferServiceTest.libraryApi
            every { showApi } returns this@NextSeasonOfferServiceTest.showApi
        }
    private val seerr = MutableStateFlow<CurrentSeerr?>(seerrUser(permissions = REQUEST))
    private val seerrServerRepository =
        mockk<SeerrServerRepository> { every { current } returns this@NextSeasonOfferServiceTest.seerr }
    private val seerrService = mockk<SeerrService>()

    private val series = item(BaseItemKind.SERIES).copy(providerIds = mapOf("Tmdb" to "42"))
    private val seasons = (0..2).map { item(BaseItemKind.SEASON).copy(indexNumber = it) }
    private val episodes = (1..3).map { episode(seriesId = series.id).copy(parentIndexNumber = 2, indexNumber = it) }
    private val special = episode(seriesId = series.id).copy(parentIndexNumber = 0, indexNumber = 9)
    private val tv = TvDetails(id = 42, seasons = (0..3).map { Season(seasonNumber = it) })
    private val discovered =
        DiscoverItem(
            id = 42,
            type = SeerrItemType.TV,
            title = "The Series",
            subtitle = null,
            overview = null,
            availability = SeerrAvailability.PARTIALLY_AVAILABLE,
            releaseDate = null,
            posterUrl = null,
            backDropUrl = null,
            logoUrl = null,
            jellyfinItemId = series.id,
        )
    private lateinit var service: NextSeasonOfferService

    private fun seerrUser(
        permissions: Int,
        series4k: Boolean = false,
    ) = CurrentSeerr(
        mockk(),
        mockk(),
        mockk<User> { every { this@mockk.permissions } returns permissions },
        PublicSettings(series4kEnabled = series4k),
    )

    @Before
    fun setUp() {
        WholphinDispatchers.configure(dispatcher)
        coEvery { libraryApi.getItem(series.id, user.id) } returns successResponse(series)
        coEvery { showApi.getSeasons(seriesId = series.id, userId = user.id, isMissing = false) } returns
            successQueryResult(seasons)
        coEvery {
            showApi.getEpisodes(seriesId = series.id, userId = user.id, seasonId = seasons[2].id, isMissing = false)
        } returns successQueryResult(episodes + special)
        coEvery { seerrService.getTvSeries(any()) } returns tv
        coEvery { seerrService.createDiscoverItem(any<TvDetails>()) } returns discovered
        service = NextSeasonOfferService(api, repository, seerrServerRepository, seerrService, scope)
    }

    @After
    fun tearDown() {
        scope.cancel()
        WholphinDispatchers.reset()
    }

    private fun TestScope.offerAfter(item: BaseItemDto): NextSeasonOffer? {
        service.onEpisodeFinished(BaseItem(item))
        advanceUntilIdle()
        return service.offer.value
    }

    @Test
    fun `The next season is offered after the library's last episode`() =
        runTest(dispatcher) {
            assertEquals(NextSeasonOffer(user.id, discovered, 3), offerAfter(episodes.last()))
        }

    @Test
    fun `Nothing left to play is no offer if the library has more`() =
        runTest(dispatcher) {
            assertNull(offerAfter(episodes[1]))
            assertNull(offerAfter(episodes.last().copy(parentIndexNumber = 1)))
            assertNull(offerAfter(special))
            assertNull(offerAfter(movie()))
            coVerify(exactly = 0) { seerrService.getTvSeries(any()) }
        }

    @Test
    fun `Nobody is asked without Seerr or the permission to request`() =
        runTest(dispatcher) {
            seerr.value = null
            assertNull(offerAfter(episodes.last()))
            seerr.value = seerrUser(permissions = 0)
            assertNull(offerAfter(episodes.last()))
            coVerify(exactly = 0) { showApi.getSeasons(seriesId = any(), userId = any(), isMissing = any()) }
        }

    @Test
    fun `A failing or slow answer is no offer`() =
        runTest(dispatcher) {
            coEvery { seerrService.getTvSeries(any()) } throws java.io.IOException()
            assertNull(offerAfter(episodes.last()))
            coEvery { seerrService.getTvSeries(any()) } returns null
            assertNull(offerAfter(episodes.last()))
            coEvery { seerrService.getTvSeries(any()) } coAnswers {
                delay(5_100)
                tv
            }
            assertNull(offerAfter(episodes.last()))
            coEvery { seerrService.getTvSeries(any()) } coAnswers {
                delay(4_000)
                tv
            }
            assertNotNull(offerAfter(episodes.last()))
        }

    @Test
    fun `Changing the user removes the offer, also one still being looked for`() =
        runTest(dispatcher) {
            assertNotNull(offerAfter(episodes.last()))
            current.value = CurrentUser(server, user(server.id))
            advanceUntilIdle()
            assertNull(service.offer.value)

            current.value = CurrentUser(server, user)
            coEvery { seerrService.getTvSeries(any()) } coAnswers {
                delay(1_000)
                tv
            }
            service.onEpisodeFinished(BaseItem(episodes.last()))
            advanceTimeBy(500)
            current.value = CurrentUser(server, user(server.id))
            advanceUntilIdle()
            coVerify(exactly = 2) { seerrService.getTvSeries(any()) }
            assertNull(service.offer.value)
        }

    @Test
    fun `A declined season isn't offered again, but another one is`() =
        runTest(dispatcher) {
            service.decline(offerAfter(episodes.last())!!)
            assertNull(service.offer.value)
            assertNull(offerAfter(episodes.last()))

            coEvery { seerrService.getTvSeries(any()) } returns tv.copy(seasons = listOf(Season(seasonNumber = 4)))
            assertEquals(4, offerAfter(episodes.last())?.season)
        }

    @Test
    fun `The permission for 4K is only enough if the server has it`() =
        runTest(dispatcher) {
            seerr.value = seerrUser(permissions = REQUEST_4K_TV)
            assertNull(offerAfter(episodes.last()))
            seerr.value = seerrUser(permissions = REQUEST_4K_TV, series4k = true)
            assertNotNull(offerAfter(episodes.last()))
        }
}
