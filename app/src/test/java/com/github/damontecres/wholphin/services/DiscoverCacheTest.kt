package com.github.damontecres.wholphin.services

import android.content.Context
import com.github.damontecres.wholphin.data.model.DiscoverItem
import com.github.damontecres.wholphin.data.model.SeerrAvailability
import com.github.damontecres.wholphin.data.model.SeerrItemType
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDate
import java.util.UUID

class DiscoverCacheTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val user = UUID.randomUUID()
    private val row =
        CachedDiscoverRow(
            items =
                listOf(
                    DiscoverItem(
                        id = 1,
                        type = SeerrItemType.MOVIE,
                        title = "Title",
                        subtitle = null,
                        overview = "Overview",
                        availability = SeerrAvailability.AVAILABLE,
                        releaseDate = LocalDate.of(2026, 1, 2),
                        posterUrl = "https://example.com/p.jpg",
                        backDropUrl = null,
                        logoUrl = null,
                        jellyfinItemId = UUID.randomUUID(),
                    ),
                ),
            genres = listOf(CachedDiscoverGenre(28, "Action", null)),
        )

    /** A new cache each time, as after an app restart */
    private fun cache() = DiscoverCache(mockk<Context> { every { cacheDir } returns folder.root })

    @Test
    fun `rows survive a restart and stay with their user`() =
        runBlocking {
            cache().put(user, "trending", row)
            assertEquals(row, cache().get(user, "trending"))
            assertNull(cache().get(user, "tv"))
            assertNull(cache().get(UUID.randomUUID(), "trending"))
        }

    @Test
    fun `old and broken files are ignored`() =
        runBlocking {
            cache().put(user, "trending", row)
            val file = folder.root.walk().single { it.isFile }
            file.setLastModified(System.currentTimeMillis() - 8L * 24 * 3600 * 1000)
            assertNull(cache().get(user, "trending"))
            file.writeText("{ not json")
            assertNull(cache().get(user, "trending"))
        }
}
