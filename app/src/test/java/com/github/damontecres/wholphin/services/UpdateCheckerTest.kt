package com.github.damontecres.wholphin.services

import android.content.Context
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import com.github.damontecres.wholphin.BuildConfig
import com.github.damontecres.wholphin.R
import com.github.damontecres.wholphin.util.WholphinDispatchers
import com.github.damontecres.wholphin.util.configure
import com.github.damontecres.wholphin.util.reset
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
@Config(application = android.app.Application::class, sdk = [34])
@RunWith(RobolectricTestRunner::class)
class UpdateCheckerTest {
    private val dispatcher = StandardTestDispatcher()
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val prefs = PreferenceManager.getDefaultSharedPreferences(context)
    private val fetchedKey = context.getString(R.string.pref_key_update_last_fetched)
    private val promptedKey = context.getString(R.string.pref_key_update_last_check)

    private val apk = UpdateChecker.ASSET_NAME + (if (BuildConfig.DEBUG) "-debug" else "-release") + ".apk"
    private val http = FakeHttp { release(apk) }
    private val checker = UpdateChecker(context, http.client)

    private fun release(vararg files: String) =
        FakeAnswer(
            200,
            files
                .joinToString(",") { """{"name":"$it","browser_download_url":"https://files.example/$it"}""" }
                .let { """{"name":"v99.0.0","assets":[$it]}""" }
                .toResponseBody(),
        )

    private fun test(block: suspend TestScope.() -> Unit) = runTest(dispatcher) { block() }

    private suspend fun check() = checker.maybeShowUpdateToast("")

    private fun setAge(
        key: String,
        hours: Int,
    ) = prefs.edit { putLong(key, System.currentTimeMillis() - hours.hours.inWholeMilliseconds) }

    @Before
    fun setup() {
        WholphinDispatchers.configure(dispatcher)
    }

    @After
    fun tearDown() {
        WholphinDispatchers.reset()
    }

    @Test
    fun `Asks again only after the interval`() =
        test {
            check()
            check()
            Assert.assertEquals(1, http.requests.size)

            setAge(fetchedKey, 7)
            check()
            Assert.assertEquals(2, http.requests.size)
        }

    @Test
    fun `A check by the user always asks`() =
        test {
            check()
            checker.maybeShowUpdateToast("", showNegativeToast = true)
            Assert.assertEquals(2, http.requests.size)
            // As the install page does
            Assert.assertNotNull(checker.getLatestRelease(""))
            Assert.assertEquals(3, http.requests.size)
        }

    @Test
    fun `A failure or a release without a file doesn't start the interval`() =
        test {
            http.answer = { FakeAnswer(503, "".toResponseBody()) }
            check()
            http.answer = { release() }
            check()
            Assert.assertFalse(prefs.contains(fetchedKey))
            Assert.assertFalse(prefs.contains(promptedKey))
            check()
            Assert.assertEquals(3, http.requests.size)
        }

    @Test
    fun `A clock that was moved back doesn't block checks`() =
        test {
            setAge(fetchedKey, -100)
            check()
            Assert.assertEquals(1, http.requests.size)
        }

    @Test
    fun `Fetching doesn't postpone the prompt`() =
        test {
            setAge(promptedKey, 11)
            val prompted = prefs.getLong(promptedKey, 0)
            check()
            Assert.assertTrue(prefs.contains(fetchedKey))
            Assert.assertEquals(prompted, prefs.getLong(promptedKey, 0))
            Assert.assertNull(checker.updatePrompt.value)

            setAge(promptedKey, 13)
            setAge(fetchedKey, 7)
            check()
            Assert.assertTrue(prefs.getLong(promptedKey, 0) > prompted)
            if (BuildConfig.UPDATE_PROMPT) {
                Assert.assertEquals(
                    "99.0.0",
                    checker.updatePrompt.value
                        ?.version
                        .toString()
                        .removePrefix("v"),
                )
            }
        }

    @Test
    fun `The automatic check waits a few seconds`() =
        test {
            val job = launch { checker.checkAfterStart("") }
            advanceTimeBy(4.seconds)
            Assert.assertEquals(0, http.requests.size)
            advanceTimeBy(2.seconds)
            runCurrent()
            job.join()
            Assert.assertEquals(1, http.requests.size)
        }
}
