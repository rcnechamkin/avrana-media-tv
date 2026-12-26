package com.github.damontecres.wholphin.services

import androidx.appcompat.app.AppCompatActivity
import com.github.damontecres.wholphin.data.SeerrServerDao
import com.github.damontecres.wholphin.data.ServerRepository
import com.github.damontecres.wholphin.data.model.JellyfinUser
import com.github.damontecres.wholphin.util.WholphinDispatchers
import com.github.damontecres.wholphin.util.configure
import com.github.damontecres.wholphin.util.reset
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [30])
class UserSwitchListenerTest {
    private val dispatcher = StandardTestDispatcher()
    private val repository = mockk<ServerRepository>(relaxed = true)
    private val homeSettings = mockk<HomeSettingsService>(relaxed = true)
    private val pluginApi = mockk<ServerPluginApi>()
    private val seerrDao = mockk<SeerrServerDao>()
    private val currentUser = MutableStateFlow<JellyfinUser?>(null)
    private val pluginInstalled = MutableStateFlow<Boolean?>(null)

    private fun user() = JellyfinUser(id = UUID.randomUUID(), name = null, serverId = UUID.randomUUID(), accessToken = null)

    @Before
    fun setUp() {
        WholphinDispatchers.configure(dispatcher)
        every { repository.currentUserFlow } returns currentUser
        every { repository.reconnects } returns MutableStateFlow(0)
        every { repository.serverPluginInstalled } returns pluginInstalled
        coEvery { repository.awaitServerPluginInstalled() } coAnswers { pluginInstalled.filterNotNull().first() }
        every { homeSettings.currentSettings } returns MutableStateFlow(HomePageResolvedSettings.EMPTY)
        coEvery { seerrDao.getUsersByJellyfinUser(any()) } returns emptyList()
        coEvery { pluginApi.fetchSeerrSettings() } returns null
        coEvery { pluginApi.checkInstalled() } coAnswers {
            delay(10_000)
            true
        }
        UserSwitchListener(
            context = Robolectric.buildActivity(AppCompatActivity::class.java).get(),
            serverRepository = repository,
            seerrServerRepository = mockk(relaxed = true),
            seerrServerDao = seerrDao,
            seerrApi = mockk(),
            homeSettingsService = homeSettings,
            serverPluginApi = pluginApi,
        )
    }

    @After
    fun tearDown() {
        WholphinDispatchers.reset()
    }

    @Test
    fun `Home settings load during the plugin check and Seerr after it`() =
        runTest(dispatcher) {
            val user = user()
            currentUser.value = user
            advanceTimeBy(5_000)
            coVerify(exactly = 1) { homeSettings.loadCurrentSettings(user) }
            assertNull(pluginInstalled.value)
            coVerify(exactly = 0) { pluginApi.fetchSeerrSettings() }

            advanceUntilIdle()
            assertEquals(true, pluginInstalled.value)
            coVerify(exactly = 1) { pluginApi.fetchSeerrSettings() }
        }

    @Test
    fun `The answer for the previous user's server is forgotten`() =
        runTest(dispatcher) {
            currentUser.value = user()
            advanceUntilIdle()
            assertEquals(true, pluginInstalled.value)
            currentUser.value = user()
            runCurrent()
            assertNull(pluginInstalled.value)
        }

    @Test
    fun `A failed check counts as no plugin`() =
        runTest(dispatcher) {
            coEvery { pluginApi.checkInstalled() } throws IllegalStateException("failed")
            currentUser.value = user()
            advanceUntilIdle()
            assertEquals(false, pluginInstalled.value)
        }
}
