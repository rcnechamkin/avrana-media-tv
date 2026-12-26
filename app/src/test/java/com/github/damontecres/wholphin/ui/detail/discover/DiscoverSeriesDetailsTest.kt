package com.github.damontecres.wholphin.ui.detail.discover

import android.app.Application
import android.content.pm.ActivityInfo
import android.os.Looper
import androidx.activity.ComponentDialog
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.test.core.app.ApplicationProvider
import com.github.damontecres.wholphin.api.seerr.RequestApi
import com.github.damontecres.wholphin.api.seerr.model.MediaInfo
import com.github.damontecres.wholphin.api.seerr.model.MediaRequest
import com.github.damontecres.wholphin.api.seerr.model.PublicSettings
import com.github.damontecres.wholphin.api.seerr.model.Season
import com.github.damontecres.wholphin.api.seerr.model.TvDetails
import com.github.damontecres.wholphin.api.seerr.model.User
import com.github.damontecres.wholphin.data.model.DiscoverItem
import com.github.damontecres.wholphin.data.model.RequestStatus
import com.github.damontecres.wholphin.data.model.SeerrAvailability
import com.github.damontecres.wholphin.data.model.SeerrItemType
import com.github.damontecres.wholphin.preferences.AppPreferences
import com.github.damontecres.wholphin.preferences.UserPreferences
import com.github.damontecres.wholphin.services.CurrentSeerr
import com.github.damontecres.wholphin.services.SeerrServerRepository
import com.github.damontecres.wholphin.services.SeerrService
import com.github.damontecres.wholphin.services.nextSeasonOffer
import com.github.damontecres.wholphin.services.seerrSeasons
import com.github.damontecres.wholphin.test.TestActivity
import com.github.damontecres.wholphin.ui.LocalImageUrlService
import com.github.damontecres.wholphin.ui.nav.Destination
import com.github.damontecres.wholphin.ui.theme.WholphinTheme
import com.github.damontecres.wholphin.util.successValue
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

private const val REQUEST = 32

@HiltAndroidTest
@Config(application = HiltTestApplication::class, sdk = [34], qualifiers = "w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
@OptIn(ExperimentalTestApi::class)
class DiscoverSeriesDetailsTest {
    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val addActivity =
        object : TestWatcher() {
            override fun starting(description: Description?) {
                val context: Application = ApplicationProvider.getApplicationContext()
                shadowOf(context.packageManager).addOrUpdateActivity(
                    ActivityInfo().apply {
                        name = TestActivity::class.java.name
                        packageName = context.packageName
                    },
                )
            }
        }

    @get:Rule(order = 2)
    val rule = createAndroidComposeRule<TestActivity>()

    private val item =
        DiscoverItem(
            id = 42,
            type = SeerrItemType.TV,
            title = "The Series",
            subtitle = null,
            overview = null,
            availability = SeerrAvailability.AVAILABLE,
            releaseDate = null,
            posterUrl = null,
            backDropUrl = null,
            logoUrl = null,
            jellyfinItemId = null,
        )

    /** The buttons can't be focused on a touch screen, which is what a test has otherwise */
    private val remote =
        object : InputModeManager {
            override val inputMode = InputMode.Keyboard

            override fun requestInputMode(inputMode: InputMode) = inputMode == InputMode.Keyboard
        }

    /** All of the first two seasons are in the library */
    private fun series(vararg newSeasons: Season) =
        TvDetails(
            id = 42,
            name = "The Series",
            seasons = listOf(Season(seasonNumber = 1), Season(seasonNumber = 2)) + newSeasons,
            mediaInfo =
                MediaInfo(
                    status = SeerrAvailability.AVAILABLE.status,
                    seasons = (1..2).map { Season(seasonNumber = it, status = SeerrAvailability.AVAILABLE.status) },
                ),
        )

    private val requestApi = mockk<RequestApi>(relaxed = true)

    /** What the server answers, which can change while the page is open */
    @Volatile
    private var serverSeries = TvDetails()

    private fun TvDetails.withRequests(vararg requests: MediaRequest) = copy(mediaInfo = mediaInfo?.copy(requests = requests.toList()))

    private fun request(
        id: Int,
        userId: Int,
        status: RequestStatus = RequestStatus.PENDING,
    ) = MediaRequest(
        id = id,
        status = status.status,
        requestedBy = User(id = userId),
        is4k = false,
        seasons = listOf(Season(seasonNumber = 3, status = status.status)),
    )

    private fun show(
        tv: TvDetails,
        availability: SeerrAvailability = SeerrAvailability.AVAILABLE,
    ): DiscoverSeriesViewModel {
        serverSeries = tv
        val seerrService = mockk<SeerrService>(relaxed = true)
        coEvery { seerrService.api.tvApi.tvTvIdGet(tvId = 42) } answers { serverSeries }
        every { seerrService.api.requestApi } returns requestApi
        coEvery { seerrService.createDiscoverItem(any<TvDetails>()) } returns item
        val seerr = CurrentSeerr(mockk(), mockk(), User(id = 1, permissions = REQUEST), PublicSettings())
        val seerrServerRepository =
            mockk<SeerrServerRepository>(relaxed = true) {
                every { current } returns MutableStateFlow(seerr)
                every { currentUserId } returns MutableStateFlow(1)
            }
        val viewModel =
            DiscoverSeriesViewModel(
                api = mockk(relaxed = true),
                context = ApplicationProvider.getApplicationContext(),
                navigationManager = mockk(relaxed = true),
                backdropService = mockk(relaxed = true),
                serverRepository = mockk(relaxed = true),
                seerrService = seerrService,
                seerrServerRepository = seerrServerRepository,
                item = item,
            )
        rule.setContent {
            CompositionLocalProvider(
                LocalImageUrlService provides mockk(relaxed = true),
                LocalInputModeManager provides remote,
            ) {
                WholphinTheme {
                    DiscoverSeriesDetails(
                        preferences = UserPreferences(AppPreferences.getDefaultInstance(), null),
                        destination = Destination.DiscoveredItem(item),
                        viewModel = viewModel,
                    )
                }
            }
        }
        rule.waitUntil(5_000) {
            viewModel.state.value.let { it.seasons.isNotEmpty() && it.availability == availability }
        }
        return viewModel
    }

    @Test
    fun `a new season of an available series can be requested`() {
        val tv = series(Season(seasonNumber = 3, episodeCount = 8))
        assertEquals(3, nextSeasonOffer(2, listOf(1, 2), tv.seerrSeasons()))
        show(tv)
        rule.onNodeWithText("Go To").assertIsDisplayed()
        rule.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        rule.onNodeWithText("Request").assertIsDisplayed()
    }

    @Test
    fun `there is nothing to request if every season with episodes is available`() {
        show(series(Season(seasonNumber = 3, episodeCount = 0)))
        rule.onNodeWithText("Go To").assertIsDisplayed()
        rule.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        rule.onNodeWithText("Request").assertDoesNotExist()
    }

    private val newSeason = Season(seasonNumber = 3, episodeCount = 8)

    private fun press(key: Key) = rule.onRoot().performKeyInput { pressKey(key) }

    /** Also lets the main thread show messages meanwhile */
    private fun waitFor(condition: () -> Boolean) =
        rule.waitUntil(5_000) {
            shadowOf(Looper.getMainLooper()).idle()
            condition.invoke()
        }

    /** Opens the dialog for requesting seasons */
    private fun openRequestDialog() {
        press(Key.DirectionRight)
        rule.onNodeWithText("Request").assertIsDisplayed()
        press(Key.DirectionCenter)
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Submit").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun `the remote keeps a focused button after requesting the only new season`() {
        val viewModel = show(series(newSeason))
        openRequestDialog()
        serverSeries = series(newSeason).withRequests(request(id = 7, userId = 1))
        rule.onNodeWithText("Season 3", substring = true).performSemanticsAction(SemanticsActions.OnClick)
        rule.onNodeWithText("Submit").performSemanticsAction(SemanticsActions.OnClick)
        waitFor { viewModel.state.value.ownPendingRequestId == 7 }
        rule.onNodeWithText("Request").assertDoesNotExist()
        rule.onNodeWithText("Go To").assertIsDisplayed()
        rule.onNode(isFocused()).assertExists()
        press(Key.DirectionRight)
        rule.onNodeWithText("Cancel").assertIsDisplayed()
    }

    @Test
    fun `the remote keeps a focused button after closing the request dialog`() {
        show(series(newSeason))
        openRequestDialog()
        rule.runOnUiThread { (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed() }
        rule.onNodeWithText("Submit").assertDoesNotExist()
        rule.onNodeWithText("Go To").assertIsDisplayed()
        rule.onNode(isFocused()).assertExists()
        press(Key.DirectionRight)
        rule.onNodeWithText("Request").assertIsDisplayed()
    }

    @Test
    fun `cancelling for an available series deletes only the member's own pending request`() {
        val others = arrayOf(request(id = 5, userId = 2), request(id = 6, userId = 1, status = RequestStatus.APPROVED))
        val viewModel = show(series(newSeason).withRequests(*others, request(id = 7, userId = 1)))
        press(Key.DirectionRight)
        rule.onNodeWithText("Cancel").assertIsDisplayed()
        coEvery { requestApi.requestRequestIdDelete(any()) } answers {
            serverSeries = series(newSeason).withRequests(*others)
        }
        press(Key.DirectionCenter)
        waitFor { viewModel.state.value.ownPendingRequestId == null }
        coVerify(exactly = 1) { requestApi.requestRequestIdDelete(any()) }
        coVerify(exactly = 1) { requestApi.requestRequestIdDelete("7") }
        rule.onNode(isFocused()).assertExists()
    }

    @Test
    fun `cancelling for a partially available series leaves an older request of someone else alone`() {
        fun partly(vararg requests: MediaRequest) =
            series(newSeason).withRequests(*requests).let {
                it.copy(mediaInfo = it.mediaInfo?.copy(status = SeerrAvailability.PARTIALLY_AVAILABLE.status))
            }
        val older = request(id = 5, userId = 2)
        val viewModel = show(partly(older, request(id = 7, userId = 1)), SeerrAvailability.PARTIALLY_AVAILABLE)
        coEvery { requestApi.requestRequestIdDelete(any()) } answers { serverSeries = partly(older) }
        viewModel.cancelRequest(42)
        waitFor { viewModel.state.value.ownPendingRequestId == null }
        coVerify(exactly = 1) { requestApi.requestRequestIdDelete(any()) }
        coVerify(exactly = 1) { requestApi.requestRequestIdDelete("7") }
    }

    @Test
    fun `a request approved meanwhile isn't deleted`() {
        val viewModel = show(series(newSeason).withRequests(request(id = 7, userId = 1)))
        assertEquals(7, viewModel.state.value.ownPendingRequestId)
        serverSeries = series(newSeason).withRequests(request(id = 7, userId = 1, status = RequestStatus.APPROVED))
        viewModel.cancelRequest(42)
        waitFor { viewModel.state.value.ownPendingRequestId == null }
        coVerify(exactly = 0) { requestApi.requestRequestIdDelete(any()) }
    }

    @Test
    fun `there is nothing to cancel for an available series without exactly one own pending request`() {
        val viewModel =
            show(
                series(newSeason).withRequests(
                    request(id = 5, userId = 2),
                    request(id = 6, userId = 1, status = RequestStatus.APPROVED),
                ),
            )
        assertEquals(null, viewModel.state.value.ownPendingRequestId)
        rule.onNodeWithText("Go To").assertIsDisplayed()
        press(Key.DirectionRight)
        rule.onNodeWithText("Cancel").assertDoesNotExist()

        serverSeries = series(newSeason).withRequests(request(id = 7, userId = 1), request(id = 8, userId = 1))
        rule.runOnIdle { viewModel.init() }
        rule.waitUntil(5_000) {
            viewModel.state.value.tvSeries.successValue
                ?.mediaInfo
                ?.requests
                ?.any { it.id == 8 } == true
        }
        viewModel.cancelRequest(42)
        rule.waitForIdle()
        assertEquals(null, viewModel.state.value.ownPendingRequestId)
        coVerify(exactly = 0) { requestApi.requestRequestIdDelete(any()) }
    }
}
