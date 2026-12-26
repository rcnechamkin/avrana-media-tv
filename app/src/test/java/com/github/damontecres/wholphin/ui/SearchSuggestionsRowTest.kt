package com.github.damontecres.wholphin.ui

import android.app.Application
import android.content.pm.ActivityInfo
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.test.core.app.ApplicationProvider
import com.github.damontecres.wholphin.test.TestActivity
import com.github.damontecres.wholphin.ui.search.SearchSuggestions
import com.github.damontecres.wholphin.ui.search.SearchSuggestionsRow
import com.github.damontecres.wholphin.ui.theme.WholphinTheme
import com.github.damontecres.wholphin.util.KnownTitle
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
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
class SearchSuggestionsRowTest {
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

    private val clicked = mutableListOf<String>()

    private fun show(suggestions: SearchSuggestions) =
        rule.setContent {
            WholphinTheme {
                SearchSuggestionsRow(suggestions, onClick = { clicked += it }, onClearRecent = { clicked += "CLEAR" })
            }
        }

    @Test
    fun `a suggestion can be chosen with the remote and shows whether it can be played`() {
        show(SearchSuggestions(titles = listOf(KnownTitle("Dune", true), KnownTitle("Dune: Part Two", false))))
        rule.onAllNodesWithContentDescription("In your library", useUnmergedTree = true).assertCountEquals(1)
        rule.onAllNodesWithContentDescription("Not in your library", useUnmergedTree = true).assertCountEquals(1)
        // The best guess gets the focus first, and the next one is a press to the right
        rule.onNodeWithText("Dune").requestFocus().performKeyInput { pressKey(Key.DirectionRight) }
        rule.onNodeWithText("Dune: Part Two").assertIsDisplayed().assertIsFocused().performClickEnter()
        rule.runOnIdle { assertEquals(listOf("Dune: Part Two"), clicked) }
    }

    @Test
    fun `recent searches can be repeated and cleared`() {
        show(SearchSuggestions(recent = listOf("heat")))
        rule.onNodeWithText("heat").requestFocus().performClickEnter()
        rule.onNodeWithText("Clear recent searches").requestFocus().performClickEnter()
        rule.runOnIdle { assertEquals(listOf("heat", "CLEAR"), clicked) }
    }
}
