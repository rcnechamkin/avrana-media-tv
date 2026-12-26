package com.github.damontecres.wholphin.ui.components

import android.app.Application
import android.content.pm.ActivityInfo
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.requestFocus
import androidx.test.core.app.ApplicationProvider
import com.github.damontecres.wholphin.data.model.DiscoverItem
import com.github.damontecres.wholphin.data.model.SeerrAvailability
import com.github.damontecres.wholphin.data.model.SeerrItemType
import com.github.damontecres.wholphin.services.NextSeasonOffer
import com.github.damontecres.wholphin.services.NextSeasonOfferService
import com.github.damontecres.wholphin.test.TestActivity
import com.github.damontecres.wholphin.ui.nav.Destination
import com.github.damontecres.wholphin.ui.performClickEnter
import com.github.damontecres.wholphin.ui.theme.WholphinTheme
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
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
import java.util.UUID

@HiltAndroidTest
@Config(application = HiltTestApplication::class, sdk = [34], qualifiers = "w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
class NextSeasonOfferDialogTest {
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

    private val series =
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
            jellyfinItemId = UUID.randomUUID(),
        )
    private val offer = NextSeasonOffer(UUID.randomUUID(), series, 3)
    private val service =
        mockk<NextSeasonOfferService>(relaxed = true) {
            every { this@mockk.offer } returns MutableStateFlow(this@NextSeasonOfferDialogTest.offer)
        }
    private var canShow by mutableStateOf(false)
    private val destinations = mutableListOf<Destination>()

    private fun show() =
        rule.setContent {
            WholphinTheme { NextSeasonOfferDialog(service, canShow, navigateTo = { destinations += it }) }
        }

    @Test
    fun `the offer waits for playback to end, and requesting opens the Discover page`() {
        show()
        rule.onNodeWithText("The Series").assertDoesNotExist()
        rule.runOnIdle { canShow = true }
        rule.onNodeWithText("The Series").assertIsDisplayed()
        rule.onNodeWithText("Season 3 isn't in the library yet. Request it?").assertIsDisplayed()
        rule.onNodeWithText("Request").requestFocus().performClickEnter()
        rule.runOnIdle {
            // Not the library's page, although the series is in the library
            assertEquals(listOf(Destination.DiscoveredItem(series)), destinations)
            verify { service.clear(offer) }
        }
    }

    @Test
    fun `not now declines the offer`() {
        canShow = true
        show()
        rule.onNodeWithText("Not now").requestFocus().performClickEnter()
        rule.runOnIdle {
            verify { service.decline(offer) }
            assertEquals(emptyList<Destination>(), destinations)
        }
    }
}
