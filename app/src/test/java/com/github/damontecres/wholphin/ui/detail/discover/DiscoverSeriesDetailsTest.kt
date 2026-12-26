package com.github.damontecres.wholphin.ui.detail.discover

import android.app.Application
import android.content.pm.ActivityInfo
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.test.core.app.ApplicationProvider
import com.github.damontecres.wholphin.api.seerr.model.MediaInfo
import com.github.damontecres.wholphin.api.seerr.model.PublicSettings
import com.github.damontecres.wholphin.api.seerr.model.Season
import com.github.damontecres.wholphin.api.seerr.model.TvDetails
import com.github.damontecres.wholphin.api.seerr.model.User
import com.github.damontecres.wholphin.data.model.DiscoverItem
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
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import io.mockk.coEvery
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

    private fun show(tv: TvDetails) {
        val seerrService = mockk<SeerrService>(relaxed = true)
        coEvery { seerrService.api.tvApi.tvTvIdGet(tvId = 42) } returns tv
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
            viewModel.state.value.let { it.seasons.isNotEmpty() && it.availability == SeerrAvailability.AVAILABLE }
        }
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
}
