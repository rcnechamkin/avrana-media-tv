package com.github.damontecres.wholphin.ui.discover

import android.app.Application
import android.content.pm.ActivityInfo
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.github.damontecres.wholphin.data.model.DiscoverItem
import com.github.damontecres.wholphin.data.model.SeerrAvailability
import com.github.damontecres.wholphin.data.model.SeerrItemType
import com.github.damontecres.wholphin.test.TestActivity
import com.github.damontecres.wholphin.ui.LocalImageUrlService
import com.github.damontecres.wholphin.ui.theme.WholphinTheme
import com.github.damontecres.wholphin.util.DataLoadingState
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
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

@HiltAndroidTest
@Config(application = HiltTestApplication::class, sdk = [34], qualifiers = "w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
@OptIn(ExperimentalTestApi::class)
class SeerrRequestsPageTest {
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

    private val state = MutableStateFlow(films(5))
    private var position = -1

    private fun films(count: Int) =
        SeerrRequestsState(
            DataLoadingState.Success(
                List(count) {
                    RequestGridItem(
                        it,
                        DiscoverItem(it, SeerrItemType.MOVIE, "Film $it", null, null, SeerrAvailability.AVAILABLE, null, null, null, null, null),
                    )
                },
            ),
        )

    private fun show() {
        val viewModel = mockk<SeerrRequestsViewModel>(relaxed = true) { every { state } returns this@SeerrRequestsPageTest.state }
        val tab = FocusRequester()
        rule.setContent {
            CompositionLocalProvider(
                LocalImageUrlService provides mockk(relaxed = true),
                // Robolectric starts in touch mode, in which cards can't be focused
                LocalInputModeManager provides
                    object : InputModeManager {
                        override val inputMode = InputMode.Keyboard

                        override fun requestInputMode(inputMode: InputMode) = true
                    },
            ) {
                WholphinTheme {
                    Column {
                        Box(Modifier.size(10.dp).testTag("tab").focusRequester(tab).focusable())
                        SeerrRequestsPage(tab, { _, newPosition -> position = newPosition }, viewModel = viewModel)
                    }
                }
            }
        }
        rule.waitForIdle()
    }

    @Test
    fun `The focus stays in the list when it is replaced`() {
        show()
        repeat(4) { rule.onRoot().performKeyInput { pressKey(Key.DirectionRight) } }
        rule.waitForIdle()
        assertEquals(4, position)
        state.value = films(6)
        rule.waitForIdle()
        rule.onNode(isFocused()).assertExists()
        assertEquals(4, position)

        // The focused one is gone
        state.value = films(3)
        rule.waitForIdle()
        rule.onNode(isFocused()).assertExists()
        assertEquals(2, position)

        state.value = films(0)
        rule.waitForIdle()
        rule.onNodeWithTag("tab").assertIsFocused()
    }
}
