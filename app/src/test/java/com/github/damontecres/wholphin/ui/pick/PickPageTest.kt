package com.github.damontecres.wholphin.ui.pick

import android.app.Application
import android.content.pm.ActivityInfo
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.test.core.app.ApplicationProvider
import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.test.TestActivity
import com.github.damontecres.wholphin.test.movie
import com.github.damontecres.wholphin.ui.LocalImageUrlService
import com.github.damontecres.wholphin.ui.nav.Destination
import com.github.damontecres.wholphin.ui.performClickEnter
import com.github.damontecres.wholphin.ui.theme.WholphinTheme
import com.github.damontecres.wholphin.util.DataLoadingState
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.net.UnknownHostException

@HiltAndroidTest
@Config(application = HiltTestApplication::class, sdk = [34], qualifiers = "w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
@OptIn(ExperimentalTestApi::class)
class PickPageTest {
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

    private var state by mutableStateOf(PickState())
    private var onPage by mutableStateOf(true)
    private var anotherOne = 0
    private var retries = 0
    private val destinations = mutableListOf<Destination>()
    private val film = BaseItem(movie(name = "Dune"))

    /** The tabs can't be focused on a touch screen, which is what a test has otherwise */
    private val remote =
        object : InputModeManager {
            override val inputMode = InputMode.Keyboard

            override fun requestInputMode(inputMode: InputMode) = inputMode == InputMode.Keyboard
        }

    private fun show(initial: PickState) {
        state = initial
        rule.setContent {
            CompositionLocalProvider(
                LocalImageUrlService provides mockk(relaxed = true),
                LocalInputModeManager provides remote,
            ) {
                WholphinTheme {
                    // As the app's navigation does it
                    val pages = rememberSaveableStateHolder()
                    if (onPage) {
                        pages.SaveableStateProvider("pick") {
                            PickContent(
                                state = state,
                                showClock = false,
                                showLogo = false,
                                onSelectMinutes = { state = state.copy(minutes = it) },
                                onAnotherOne = { anotherOne++ },
                                onRetryFits = { retries++ },
                                navigateTo = { destinations += it },
                            )
                        }
                    }
                }
            }
        }
    }

    @Test
    fun `the pick can be played, opened or replaced with the remote`() {
        show(PickState())
        state = state.copy(pick = DataLoadingState.Success(film))
        rule.onNodeWithText("Dune").assertIsDisplayed()
        rule.onNodeWithText("Play").assertIsFocused().performClickEnter()
        rule.onNodeWithText("Play").performKeyInput { pressKey(Key.DirectionRight) }
        rule.onNodeWithText("Details").assertIsFocused().performClickEnter()
        rule.onNodeWithText("Details").performKeyInput { pressKey(Key.DirectionRight) }
        rule.onNodeWithText("Another one").assertIsFocused().performClickEnter()
        rule.runOnIdle {
            assertEquals(listOf(Destination.Playback(film), Destination.MediaItem(film)), destinations)
            assertEquals(1, anotherOne)
            // The button keeps the focus for the next press
            state = state.copy(pick = DataLoadingState.Success(BaseItem(movie(name = "Heat"))))
        }
        rule.onNodeWithText("Heat").assertIsDisplayed()
        rule.onNodeWithText("Another one").assertIsFocused()
    }

    @Test
    fun `a choice of time shows its results below, and choosing one opens it`() {
        show(PickState(pick = DataLoadingState.Success(film), fits = DataLoadingState.Success(listOf(film))))
        rule.onNodeWithText("Play").performKeyInput { pressKey(Key.DirectionUp) }
        rule.onNodeWithText("Surprise me").assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
        rule.onNodeWithText("Fits in 20 min").assertIsFocused().performClickEnter()
        rule.runOnIdle { assertEquals(20, state.minutes) }
        // The other choices can still be tried
        rule.onNodeWithText("Fits in 20 min").assertIsFocused().performKeyInput {
            pressKey(Key.DirectionDown)
            pressKey(Key.DirectionCenter)
        }
        rule.runOnIdle {
            assertEquals(listOf(Destination.MediaItem(film)), destinations)
            onPage = false
        }
        rule.runOnIdle { onPage = true }
        // Back on the page, the same card has the focus
        rule.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        rule.runOnIdle { assertEquals(2, destinations.size) }
        rule.onRoot().performKeyInput { pressKey(Key.DirectionUp) }
        rule.onNodeWithText("Fits in 20 min").assertIsFocused()
    }

    @Test
    fun `nothing to show is explained`() {
        show(PickState(pick = DataLoadingState.Success(null), fits = DataLoadingState.Success(emptyList())))
        rule.onNodeWithText("Nothing unwatched to pick from").assertIsDisplayed()
        rule.onNodeWithText("Surprise me").assertIsFocused()
        rule.onNodeWithText("Fits in 90 min").requestFocus().performClickEnter()
        rule.onNodeWithText("Nothing fits in 90 minutes").assertIsDisplayed()
        rule.onNodeWithText("Fits in 90 min").assertIsFocused()
    }

    @Test
    fun `retrying keeps the focus on the content`() {
        show(PickState(pick = DataLoadingState.Success(film), because = "Other Film", fits = DataLoadingState.Loading))
        rule.onNodeWithText("Because You Watched Other Film").assertIsDisplayed()
        rule.onNodeWithText("Play").performKeyInput {
            pressKey(Key.DirectionUp)
            pressKey(Key.DirectionRight)
            pressKey(Key.DirectionCenter)
        }
        rule.runOnIdle { assertEquals(20, state.minutes) }
        rule.runOnIdle { state = state.copy(fits = DataLoadingState.Error(UnknownHostException())) }
        rule.onNodeWithText("Retry").assertIsFocused().performClickEnter()
        rule.runOnIdle {
            assertEquals(1, retries)
            state = state.copy(fits = DataLoadingState.Loading)
        }
        rule.onNode(isFocused()).assertExists()
        rule.runOnIdle { state = state.copy(fits = DataLoadingState.Success(listOf(film))) }
        rule.waitForIdle()
        rule.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        rule.runOnIdle { assertEquals(listOf(Destination.MediaItem(film)), destinations) }
    }

    @Test
    fun `the last card takes the focus if the focused one is gone after coming back`() {
        val films = List(4) { BaseItem(movie(name = "Film $it")) }
        show(PickState(minutes = 20, fits = DataLoadingState.Success(films)))
        rule.waitForIdle()
        rule.onRoot().performKeyInput {
            repeat(3) { pressKey(Key.DirectionRight) }
            pressKey(Key.DirectionCenter)
        }
        rule.runOnIdle {
            assertEquals(Destination.MediaItem(films[3]), destinations.single())
            onPage = false
        }
        rule.runOnIdle { onPage = true }
        rule.onNodeWithText("4 / 4").assertIsDisplayed()
        listOf(3, 1).forEach { left ->
            rule.runOnIdle { state = state.copy(fits = DataLoadingState.Success(films.take(left))) }
            rule.onNodeWithText("$left / $left").assertIsDisplayed()
            rule.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
            rule.runOnIdle { assertEquals(Destination.MediaItem(films[left - 1]), destinations.last()) }
        }
    }

    @Test
    fun `a shorter list doesn't take the focus from the choices`() {
        val films = List(4) { BaseItem(movie(name = "Film $it")) }
        show(PickState(minutes = 20, fits = DataLoadingState.Success(films)))
        rule.waitForIdle()
        rule.onRoot().performKeyInput { repeat(3) { pressKey(Key.DirectionRight) } }
        rule.onRoot().performKeyInput { pressKey(Key.DirectionUp) }
        rule.onNodeWithText("Fits in 20 min").assertIsFocused()
        rule.runOnIdle { state = state.copy(fits = DataLoadingState.Success(films.take(3))) }
        rule.onNodeWithText("3 / 3").assertIsDisplayed()
        rule.onNodeWithText("Fits in 20 min").assertIsFocused()
    }
}
