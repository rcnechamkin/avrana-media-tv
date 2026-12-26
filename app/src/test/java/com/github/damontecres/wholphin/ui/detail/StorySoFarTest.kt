package com.github.damontecres.wholphin.ui.detail

import android.app.Application
import android.content.pm.ActivityInfo
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.test.core.app.ApplicationProvider
import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.preferences.AppPreferences
import com.github.damontecres.wholphin.preferences.UserPreferences
import com.github.damontecres.wholphin.services.RecapEntry
import com.github.damontecres.wholphin.test.TestActivity
import com.github.damontecres.wholphin.test.episode
import com.github.damontecres.wholphin.ui.detail.series.FocusedEpisodeFooter
import com.github.damontecres.wholphin.ui.detail.series.StorySoFarDialog
import com.github.damontecres.wholphin.ui.performClickEnter
import com.github.damontecres.wholphin.ui.theme.WholphinTheme
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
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
@OptIn(ExperimentalTestApi::class)
class StorySoFarTest {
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

    private val recap =
        listOf(RecapEntry(UUID.randomUUID(), 1, 4, "The Letter", "Somebody writes a letter.", true))

    @Test
    fun `the button is only there with something to tell, and opens a dialog`() {
        var hasRecap by mutableStateOf(false)
        var open by mutableStateOf(false)
        rule.setContent {
            WholphinTheme {
                FocusedEpisodeFooter(
                    preferences = UserPreferences(AppPreferences.getDefaultInstance(), null),
                    ep = BaseItem(episode(seriesId = UUID.randomUUID())),
                    chosenStreams = null,
                    playOnClick = {},
                    moreOnClick = {},
                    watchOnClick = {},
                    favoriteOnClick = {},
                    canDelete = false,
                    onConfirmDelete = {},
                    onChooseVersion = {},
                    storySoFarOnClick = if (hasRecap) ({ open = true }) else null,
                )
                if (open) StorySoFarDialog(recap, onDismissRequest = { open = false })
            }
        }
        // Buttons only show their name while they have the focus
        rule.onAllNodes(hasClickAction()).onFirst().requestFocus()
        rule.onNodeWithText("Play").performKeyInput { repeat(3) { pressKey(Key.DirectionRight) } }
        rule.onNodeWithText("More").assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
        rule.onNodeWithText("Story so far").assertDoesNotExist()

        hasRecap = true
        rule.onNodeWithText("More").assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
        rule.onNodeWithText("Story so far").assertIsFocused().performClickEnter()
        rule.onNodeWithText("S1 E4 - The Letter").assertIsDisplayed()
        rule.onNodeWithText("Somebody writes a letter.").assertIsDisplayed()
    }
}
