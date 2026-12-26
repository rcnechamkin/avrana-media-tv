package com.github.damontecres.wholphin.ui.detail

import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.services.FavoriteWatchManager
import com.github.damontecres.wholphin.test.episode
import com.github.damontecres.wholphin.test.item
import com.github.damontecres.wholphin.ui.detail.series.EpisodeList
import com.github.damontecres.wholphin.ui.detail.series.SeasonEpisodeIds
import com.github.damontecres.wholphin.ui.detail.series.SeriesPageType
import com.github.damontecres.wholphin.ui.detail.series.SeriesViewModel
import com.github.damontecres.wholphin.ui.successQueryResult
import com.github.damontecres.wholphin.ui.successResponse
import com.github.damontecres.wholphin.util.WholphinDispatchers
import com.github.damontecres.wholphin.util.configure
import com.github.damontecres.wholphin.util.reset
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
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
import org.jellyfin.sdk.model.api.UserItemDataDto
import org.jellyfin.sdk.model.api.request.GetEpisodesRequest
import org.jellyfin.sdk.model.api.request.GetItemsRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [30])
@OptIn(ExperimentalCoroutinesApi::class)
class SeriesRecapViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val libraryApi = mockk<LibraryApi>(relaxed = true)
    private val showApi = mockk<ShowApi>()
    private val api =
        mockk<ApiClient>(relaxed = true) {
            every { libraryApi } returns this@SeriesRecapViewModelTest.libraryApi
            every { showApi } returns this@SeriesRecapViewModelTest.showApi
        }
    private val series = item(BaseItemKind.SERIES)
    private val seasons = (0..3).map { item(BaseItemKind.SEASON).copy(indexNumber = it) }
    private val episodes = mutableMapOf<UUID, List<BaseItemDto>>()
    private val asked = mutableListOf<Int>()
    private val favoriteWatchManager = mockk<FavoriteWatchManager>(relaxed = true)

    @Before
    fun setUp() {
        WholphinDispatchers.configure(dispatcher)
        coEvery { libraryApi.getItem(series.id) } returns successResponse(series)
        coEvery { libraryApi.getItems(any<GetItemsRequest>()) } returns successQueryResult(seasons)
        coEvery { showApi.getEpisodes(any<GetEpisodesRequest>()) } answers {
            val request = firstArg<GetEpisodesRequest>()
            asked += seasons.indexOfFirst { it.id == request.seasonId }
            val all = episodes.getValue(request.seasonId!!)
            val start = request.startIndex ?: 0
            successQueryResult(all.drop(start).take(request.limit ?: all.size), all.size)
        }
    }

    @After
    fun tearDown() = WholphinDispatchers.reset()

    private fun season(
        number: Int,
        played: IntRange,
        count: Int = 10,
    ) {
        episodes[seasons[number].id] =
            (1..count).map {
                val id = UUID.randomUUID()
                episode(id = id, seriesId = series.id).copy(
                    indexNumber = it,
                    parentIndexNumber = number,
                    parentId = seasons[number].id,
                    overview = "Overview",
                    userData =
                        UserItemDataDto(
                            playbackPositionTicks = 0,
                            playCount = 0,
                            isFavorite = false,
                            played = it in played,
                            key = "",
                            itemId = id,
                        ),
                )
            }
    }

    private fun TestScope.open(season: Int): SeriesViewModel {
        val viewModel =
            SeriesViewModel(
                api = api,
                context = mockk(relaxed = true),
                serverRepository = mockk(relaxed = true),
                navigationManager = mockk(relaxed = true),
                itemPlaybackRepository = mockk(relaxed = true),
                themeSongPlayer = mockk(relaxed = true),
                favoriteWatchManager = favoriteWatchManager,
                peopleFavorites = mockk(relaxed = true),
                trailerService = mockk(relaxed = true),
                extrasService = mockk(relaxed = true),
                streamChoiceService = mockk(relaxed = true),
                serverReportService = mockk(relaxed = true),
                userPreferencesService = mockk(relaxed = true),
                backdropService = mockk(relaxed = true),
                seerrService = mockk(relaxed = true),
                mediaManagementService = mockk(relaxed = true),
                seriesId = series.id,
                seasonEpisodeIds = SeasonEpisodeIds(seasons[season].id, season, null, null),
                seriesPageType = SeriesPageType.OVERVIEW,
            )
        advanceUntilIdle()
        assertTrue(viewModel.state.value.episodes is EpisodeList.Success)
        asked.clear()
        return viewModel
    }

    private fun TestScope.recap(
        viewModel: SeriesViewModel,
        season: Int,
        number: Int,
    ): List<Pair<Int?, Int?>> {
        val focused = episodes.getValue(seasons[season].id)[number - 1]
        viewModel.lookUpRecap(BaseItem(focused), number - 1)
        advanceUntilIdle()
        val recap = viewModel.state.value.recap
        assertEquals(focused.id, recap.itemId)
        return recap.episodes.map { it.season to it.number }
    }

    @Test
    fun `The previous season is only asked for if this one isn't enough, and once`() =
        runTest(dispatcher) {
            season(1, played = 1..10)
            season(2, played = 1..10)
            val viewModel = open(season = 2)

            assertEquals((3..7).map { 2 to it }, recap(viewModel, 2, 8))
            assertEquals(emptyList<Int>(), asked)

            assertEquals(listOf(1 to 7, 1 to 8, 1 to 9, 1 to 10, 2 to 1), recap(viewModel, 2, 2))
            assertEquals((6..10).map { 1 to it }, recap(viewModel, 2, 1))
            assertEquals(listOf(1), asked)
        }

    @Test
    fun `The first season has nothing before it, not even specials`() =
        runTest(dispatcher) {
            season(1, played = 1..3)
            val viewModel = open(season = 1)
            assertEquals(emptyList<Any>(), recap(viewModel, 1, 1))
            assertEquals((1..3).map { 1 to it }, recap(viewModel, 1, 8))
            assertEquals(emptyList<Int>(), asked)
        }

    @Test
    fun `A long season is only loaded as far back as needed`() =
        runTest(dispatcher) {
            season(1, played = 1..350, count = 400)
            val viewModel = open(season = 1)
            assertEquals((346..350).map { 1 to it }, recap(viewModel, 1, 380))
            assertEquals(1, asked.size)
        }

    @Test
    fun `Marking an episode as watched updates the recap of the one focused meanwhile`() =
        runTest(dispatcher) {
            season(1, played = IntRange.EMPTY)
            val viewModel = open(season = 1)
            val first = episodes.getValue(seasons[1].id).first()
            coEvery { libraryApi.getItem(first.id) } returns
                successResponse(first.copy(userData = first.userData!!.copy(played = true)))
            coEvery { favoriteWatchManager.setWatched(first.id, true) } coAnswers {
                delay(1_000)
                mockk()
            }
            viewModel.setWatched(first.id, true, 0)
            val second = BaseItem(episodes.getValue(seasons[1].id)[1])
            viewModel.lookUpRecap(second, 1)
            advanceTimeBy(500)
            assertEquals(second.id, viewModel.state.value.recap.itemId)
            assertEquals(0, viewModel.state.value.recap.episodes.size)

            advanceUntilIdle()
            assertEquals(second.id, viewModel.state.value.recap.itemId)
            assertEquals(listOf(1), viewModel.state.value.recap.episodes.map { it.number })
        }
}
