package com.github.damontecres.wholphin.services

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.github.damontecres.wholphin.data.ServerRepository
import com.github.damontecres.wholphin.data.model.DiscoverItem
import com.github.damontecres.wholphin.data.model.JellyfinUser
import com.github.damontecres.wholphin.data.model.SeerrAvailability
import com.github.damontecres.wholphin.data.model.SeerrItemType
import com.github.damontecres.wholphin.ui.search.missingTitle
import com.github.damontecres.wholphin.ui.successQueryResult
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.libraryApi
import org.jellyfin.sdk.api.operations.LibraryApi
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.request.GetItemsRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.UUID

class SearchSuggestionServiceTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val library = mockk<LibraryApi>()
    private val api = mockk<ApiClient> { every { libraryApi } returns library }
    private val repository = mockk<ServerRepository>()

    // The real one can't replace its file on Windows
    private val dataStore =
        object : DataStore<Preferences> {
            override val data = MutableStateFlow(emptyPreferences())

            override suspend fun updateData(transform: suspend (Preferences) -> Preferences) =
                transform(data.value).also { data.value = it }
        }

    private fun service() =
        mockk<Context> { every { cacheDir } returns folder.root }.let {
            SearchSuggestionService(it, api, repository, DiscoverCache(it), KeyValueService(dataStore))
        }

    private fun signIn(id: UUID) {
        every { repository.currentUser } returns JellyfinUser(rowId = 1, id = id, serverId = UUID.randomUUID(), name = "name", accessToken = "token", pin = null)
    }

    private fun discovered(
        title: String,
        inLibrary: Boolean = false,
    ) = DiscoverItem(
        id = title.hashCode(),
        type = SeerrItemType.MOVIE,
        title = title,
        subtitle = null,
        overview = null,
        availability = SeerrAvailability.UNKNOWN,
        releaseDate = null,
        posterUrl = null,
        backDropUrl = null,
        logoUrl = null,
        jellyfinItemId = if (inLibrary) UUID.randomUUID() else null,
    )

    @Before
    fun setUp() {
        signIn(UUID.randomUUID())
        coEvery { library.getItems(any<GetItemsRequest>()) } returns
            successQueryResult(listOf(BaseItemDto(id = UUID.randomUUID(), type = BaseItemKind.MOVIE, name = "Heat")))
    }

    @Test
    fun `library titles are saved, so the next start needs no request`() =
        runBlocking {
            service().prepare()
            val restarted = service()
            restarted.prepare()
            assertEquals(listOf("Heat"), restarted.suggest("he").map { it.name })
            coVerify(exactly = 1) { library.getItems(any<GetItemsRequest>()) }
        }

    @Test
    fun `an unreachable server still leaves titles found online`() =
        runBlocking {
            coEvery { library.getItems(any<GetItemsRequest>()) } throws java.net.ConnectException()
            val service = service()
            service.prepare()
            service.addOnline(listOf(discovered("Heathers")))
            assertEquals(listOf("Heathers"), service.suggest("he").map { it.name })
            assertEquals(emptyList<String>(), service.suggest("he", includeOnline = false).map { it.name })
        }

    @Test
    fun `titles and recent searches stay with their user`() =
        runBlocking {
            val service = service()
            service.prepare()
            service.addOnline(listOf(discovered("Heathers")))
            service.addRecentSearch("heat")
            signIn(UUID.randomUUID())
            assertEquals(emptyList<String>(), service.suggest("he").map { it.name })
            assertEquals(emptyList<String>(), service.recentSearches().first())
        }

    @Test
    fun `recent searches are newest first without repeats, and can be cleared`() =
        runBlocking {
            val service = service()
            listOf("heat", "dune", "Heat ", "x", "").forEach { service.addRecentSearch(it) }
            assertEquals(listOf("Heat", "dune"), service.recentSearches().first())
            service.clearRecentSearches()
            assertEquals(emptyList<String>(), service.recentSearches().first())
        }

    @Test
    fun `similar titles are only looked up for a title the library lacks`() {
        val dune = discovered("Dune")
        assertEquals(dune, missingTitle("dune", listOf(discovered("Other"), dune)))
        assertNull(missingTitle("dune", listOf(dune, discovered("Dune: Part Two", inLibrary = true))))
        assertNull(missingTitle("dun", listOf(dune)))
        assertNull(missingTitle("something", listOf(dune)))
    }
}
