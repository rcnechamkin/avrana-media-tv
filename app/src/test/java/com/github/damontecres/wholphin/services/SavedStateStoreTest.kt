package com.github.damontecres.wholphin.services

import android.content.Context
import com.github.damontecres.wholphin.R
import com.github.damontecres.wholphin.WholphinApplication
import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.data.model.HomeRowConfig
import com.github.damontecres.wholphin.data.model.ServerUserConfig
import com.github.damontecres.wholphin.data.model.createGenreDestination
import com.github.damontecres.wholphin.ui.main.settings.Library
import com.github.damontecres.wholphin.ui.util.ResStringProvider
import com.github.damontecres.wholphin.util.HomeRowLoadingState
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.runBlocking
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.CollectionType
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.UUID

class SavedStateStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val userId = UUID.randomUUID()
    private val config = HomeRowConfig.ContinueWatching()

    /** A new store each time, as after an app restart */
    private fun store() = SavedStateStore(mockk<Context> { every { noBackupFilesDir } returns folder.root })

    @Before
    fun setUp() {
        mockkObject(WholphinApplication.Companion)
        every { WholphinApplication.instance } returns mockk(relaxed = true)
    }

    @After
    fun tearDown() = unmockkObject(WholphinApplication.Companion)

    private fun item(name: String) =
        BaseItem(BaseItemDto(id = UUID.randomUUID(), type = BaseItemKind.MOVIE, name = name, people = emptyList()))

    private fun row(vararg items: BaseItem?) =
        HomeRowLoadingState.Success(ResStringProvider(R.string.continue_watching), items.toList(), rowType = config)

    @Test
    fun `the home page survives a restart and stays with its user`() =
        runBlocking {
            val movie = item("Dune")
            val genre =
                item("Drama").copy(
                    destinationOverride =
                        createGenreDestination(UUID.randomUUID(), "Drama", userId, "Movies", null, CollectionType.MOVIES),
                )
            store().saveHome(
                userId,
                listOf(
                    config to row(movie, null, genre),
                    HomeRowConfig.NextUp() to HomeRowLoadingState.Error(ResStringProvider(R.string.next_up)),
                ),
            )

            val saved = store().getHome(userId)!!.rows.single()
            assertEquals(config, saved.config)
            assertEquals(ResStringProvider(R.string.continue_watching), saved.title)
            assertEquals(listOf("Dune", "Drama"), saved.items.map { it.name })
            assertEquals(movie.id, saved.items[0].id)
            assertNull(saved.items[0].data.people)
            assertEquals(genre.destinationOverride, saved.items[1].destinationOverride)
            assertNull(store().getHome(UUID.randomUUID()))
        }

    @Test
    fun `only as many items as are needed are kept`() =
        runBlocking {
            store().saveHome(userId, listOf(config to row(*Array(40) { item("$it") })))
            assertEquals(SavedStateStore.ITEMS_PER_ROW, store().getHome(userId)!!.rows.single().items.size)
        }

    @Test
    fun `user and libraries are kept until the user is removed`() =
        runBlocking {
            val user = ServerUserConfig(userId, "name")
            val libraries = listOf(Library(UUID.randomUUID(), "Movies", BaseItemKind.COLLECTION_FOLDER, CollectionType.MOVIES, false))
            store().saveUserConfig(user)
            store().saveLibraries(userId, libraries)
            assertEquals(user, store().getUserConfig(userId))
            assertEquals(libraries, store().getLibraries(userId))
            store().remove(userId)
            assertNull(store().getUserConfig(userId))
            assertNull(store().getLibraries(userId))
        }

    @Test
    fun `broken files are ignored`() =
        runBlocking {
            store().saveUserConfig(ServerUserConfig(userId, "name"))
            folder.root.walk().single { it.isFile }.writeText("{ not json")
            assertNull(store().getUserConfig(userId))
        }
}
