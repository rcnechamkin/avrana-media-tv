package com.github.damontecres.wholphin.services

import android.content.Context
import com.github.damontecres.wholphin.R
import com.github.damontecres.wholphin.data.ServerRepository
import com.github.damontecres.wholphin.data.model.HomePageSettings
import com.github.damontecres.wholphin.data.model.HomeRowConfig
import com.github.damontecres.wholphin.data.model.JellyfinUser
import com.github.damontecres.wholphin.data.model.SUPPORTED_HOME_PAGE_SETTINGS_VERSION
import com.github.damontecres.wholphin.test.InMemoryPreferences
import com.github.damontecres.wholphin.ui.main.settings.Library
import com.github.damontecres.wholphin.ui.successResponse
import com.github.damontecres.wholphin.ui.util.ResArgStringProvider
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.libraryApi
import org.jellyfin.sdk.api.operations.LibraryApi
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.CollectionType
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class HomeSettingsServiceTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val context = mockk<Context>()
    private val api = mockk<ApiClient>()
    private val libraryApi = mockk<LibraryApi>()
    private val repository = mockk<ServerRepository>(relaxed = true)
    private val displayPreferences = mockk<DisplayPreferencesService>()
    private val pluginApi = mockk<ServerPluginApi>()
    private val savedState = mockk<SavedStateStore>()
    private val nav = mockk<NavDrawerService>()
    private val pluginInstalled = MutableStateFlow<Boolean?>(null)

    private val user =
        JellyfinUser(id = UUID.randomUUID(), name = "user", serverId = UUID.randomUUID(), accessToken = "token")

    private val service by lazy {
        HomeSettingsService(
            context = context,
            api = api,
            serverRepository = repository,
            navDrawerService = nav,
            displayPreferencesService = displayPreferences,
            serverPluginApi = pluginApi,
            serverDao = mockk(),
            keyValueService = KeyValueService(InMemoryPreferences()),
            savedStateStore = savedState,
        )
    }

    private fun settingsOf(vararg rows: HomeRowConfig) = HomePageSettings(rows.toList(), SUPPORTED_HOME_PAGE_SETTINGS_VERSION)

    private val pluginSettings = settingsOf(HomeRowConfig.NextUp(), HomeRowConfig.ContinueWatching())

    @Before
    fun setUp() {
        every { context.filesDir } returns folder.root
        every { api.libraryApi } returns libraryApi
        every { repository.currentUser } returns user
        every { repository.serverPluginInstalled } returns pluginInstalled
        coEvery { repository.awaitServerPluginInstalled() } coAnswers { pluginInstalled.filterNotNull().first() }
        coEvery { displayPreferences.getDisplayPreferences(any(), any()) } returns
            mockk { every { customPrefs } returns emptyMap() }
        coEvery { pluginApi.fetchHomePageSettings() } returns pluginSettings
        coEvery { savedState.getLibraries(any()) } returns null
        coEvery { nav.getFilteredUserLibraries(any(), any()) } returns emptyList()
    }

    @Test
    fun `The plugin's layout is waited for instead of showing the default one`() =
        runTest {
            launch { service.loadCurrentSettings(user) }
            advanceTimeBy(20_000)
            runCurrent()
            assertSame(HomePageResolvedSettings.EMPTY, service.currentSettings.value)

            pluginInstalled.value = true
            advanceUntilIdle()
            val settings = service.currentSettings.value
            assertEquals(HomePageSettingsSource.PLUGIN, settings.source)
            assertEquals(pluginSettings.rows, settings.rows.map { it.config })
            coVerify(exactly = 0) { nav.getFilteredUserLibraries(any(), any()) }
        }

    @Test
    fun `The default is used once there turns out to be no plugin`() =
        runTest {
            launch { service.loadCurrentSettings(user) }
            advanceUntilIdle()
            pluginInstalled.value = false
            advanceUntilIdle()
            assertEquals(HomePageSettingsSource.DEFAULT, service.currentSettings.value.source)
            coVerify(exactly = 0) { pluginApi.fetchHomePageSettings() }
        }

    @Test
    fun `Saved settings don't wait for the plugin check`() =
        runTest {
            service.saveToLocal(user.id, pluginSettings)
            service.loadCurrentSettings(user)
            assertEquals(HomePageSettingsSource.LOCAL, service.currentSettings.value.source)
            assertEquals(0, currentTime)
        }

    @Test
    fun `Settings from the server profile don't wait for the plugin check`() =
        runTest {
            val json = HomeSettingsService.jsonParser.encodeToString(pluginSettings)
            coEvery { displayPreferences.getDisplayPreferences(any(), any()) } returns
                mockk { every { customPrefs } returns mapOf(HomeSettingsService.CUSTOM_PREF_ID to json) }
            coEvery { displayPreferences.updateDisplayPreferences(any(), any(), any(), any()) } returns Unit
            service.loadCurrentSettings(user)
            assertEquals(HomePageSettingsSource.SERVER_PROFILE, service.currentSettings.value.source)
            assertEquals(0, currentTime)
        }

    private suspend fun resolvedTitles(ids: List<UUID>): List<String> {
        coEvery { pluginApi.fetchHomePageSettings() } returns
            settingsOf(*ids.map { HomeRowConfig.RecentlyAdded(it) }.toTypedArray())
        val rows = service.fetchSettingsFor(user.id, HomePageSettingsSource.PLUGIN)!!.rows
        assertEquals(ids, rows.map { (it.config as HomeRowConfig.RecentlyAdded).parentId })
        assertEquals(ids.indices.toList(), rows.map { it.id })
        return rows.map {
            val title = it.title as ResArgStringProvider
            assertEquals(R.string.recently_added_in, title.stringResId)
            title.args.single()
        }
    }

    @Test
    fun `Names are looked up at the same time and rows stay in order`() =
        runTest {
            val ids = List(4) { UUID.randomUUID() }
            coEvery { libraryApi.getItem(any(), any()) } coAnswers {
                val index = ids.indexOf(firstArg<UUID>())
                // The first one is the slowest
                delay(1_000L - index * 100)
                successResponse(mockk { every { name } returns "Library $index" })
            }
            assertArrayEquals(Array(4) { "Library $it" }, resolvedTitles(ids).toTypedArray())
            assertEquals(1_000, currentTime)
        }

    @Test
    fun `Known libraries aren't looked up`() =
        runTest {
            val (known, nameless, unknown) = List(3) { UUID.randomUUID() }

            fun library(
                id: UUID,
                name: String,
            ) = Library(id, name, BaseItemKind.COLLECTION_FOLDER, CollectionType.MOVIES, false)
            coEvery { savedState.getLibraries(user.id) } returns listOf(library(known, "Films"), library(nameless, ""))
            coEvery { libraryApi.getItem(any(), any()) } returns successResponse(mockk { every { name } returns "Asked" })
            assertEquals(listOf("Films", "Asked", "Asked"), resolvedTitles(listOf(known, nameless, unknown)))
            coVerify(exactly = 0) { libraryApi.getItem(known, any()) }
        }
}
