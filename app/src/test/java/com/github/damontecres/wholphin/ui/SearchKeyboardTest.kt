package com.github.damontecres.wholphin.ui

import android.app.Application
import android.content.pm.ActivityInfo
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.test.core.app.ApplicationProvider
import com.github.damontecres.wholphin.test.TestActivity
import com.github.damontecres.wholphin.ui.search.SearchKeyboard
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
class SearchKeyboardTest {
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

    private var query by mutableStateOf("")
    private val clicked = mutableListOf<String>()

    private fun show() {
        rule.setContent {
            WholphinTheme {
                Row {
                    SearchKeyboard(onEdit = { query = it(query) })
                    SearchSuggestionsRow(
                        SearchSuggestions(titles = listOf(KnownTitle("Dune", true))),
                        onClick = { clicked += it },
                        onClearRecent = {},
                    )
                }
            }
        }
        // The first key gets the focus when coming from elsewhere, whichever one is asked for
        rule.onNodeWithContentDescription("d").requestFocus()
        rule.onNodeWithContentDescription("a").assertIsFocused()
    }

    private fun press(key: String) = rule.onNodeWithContentDescription(key).requestFocus().performClickEnter()

    @Test
    fun `letters are typed with the remote`() {
        show()
        press("Space")
        press("d")
        press("u")
        press("Space")
        press("Space")
        press("2")
        rule.runOnIdle { assertEquals("du 2", query) }
        press("Delete")
        rule.runOnIdle { assertEquals("du ", query) }
        press("Clear")
        press("Delete")
        rule.runOnIdle { assertEquals("", query) }
    }

    @Test
    fun `a suggestion is one press away from the letters`() {
        show()
        rule.onNodeWithContentDescription("f").requestFocus().performKeyInput { pressKey(Key.DirectionRight) }
        rule.onNodeWithText("Dune").assertIsFocused().performClickEnter()
        rule.runOnIdle { assertEquals(listOf("Dune"), clicked) }
        // And back to the letter that was used last
        rule.onNodeWithText("Dune").performKeyInput { pressKey(Key.DirectionLeft) }
        rule.onNodeWithContentDescription("f").assertIsFocused()
    }

    @Test
    fun `a real keyboard types too`() {
        show()
        rule.onNodeWithContentDescription("a").requestFocus().performKeyInput {
            pressKey(Key.X)
            pressKey(Key.Spacebar)
            pressKey(Key.Y)
            pressKey(Key.Backspace)
        }
        rule.runOnIdle { assertEquals("x ", query) }
    }
}
