package com.github.damontecres.wholphin.ui

import com.github.damontecres.wholphin.WholphinApplication
import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.ui.components.isConnectionProblem
import com.github.damontecres.wholphin.ui.search.SearchResult
import com.github.damontecres.wholphin.ui.search.firstResultsIndex
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import org.jellyfin.sdk.model.UUID
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.ConnectException

class OdditiesTest {
    @Before
    fun setup() {
        // Items format their runtime with the app's resources
        mockkObject(WholphinApplication.Companion)
        every { WholphinApplication.instance } returns mockk(relaxed = true)
    }

    @After
    fun tearDown() {
        unmockkObject(WholphinApplication.Companion)
    }

    private fun item(
        type: BaseItemKind,
        name: String,
    ) = BaseItem(
        BaseItemDto(
            id = UUID(0, 1),
            type = type,
            name = name,
            seriesName = "The Show",
            parentIndexNumber = 1,
            indexNumber = 3,
            runTimeTicks = 27_000_000_000,
        ),
    )

    private val found by lazy { SearchResult.Success(listOf(item(BaseItemKind.MOVIE, "A"))) }
    private val nothing = SearchResult.Success(emptyList())

    @Test
    fun `search focuses the first type with results`() {
        assertEquals(1, firstResultsIndex(listOf(nothing, found, found)))
        assertEquals(1, firstResultsIndex(listOf(SearchResult.Error(Exception()), found)))
        assertNull(firstResultsIndex(listOf(nothing, SearchResult.Searching, found)))
        assertNull(firstResultsIndex(listOf(nothing, SearchResult.SuccessSeerr(emptyList()), null)))
    }

    @Test
    fun `an episode is named in full, other items only by title`() {
        val title = item(BaseItemKind.EPISODE, "Pilot").fullTitle
        assertTrue(title, title.startsWith("The Show - ") && title.endsWith("Pilot"))
        assertEquals("A Movie", item(BaseItemKind.MOVIE, "A Movie").fullTitle)
    }

    @Test
    fun `only something that plays has an end time`() {
        assertNotNull(item(BaseItemKind.MOVIE, "A").timeRemainingOrRuntime)
        assertNotNull(item(BaseItemKind.EPISODE, "A").timeRemainingOrRuntime)
        assertNull(item(BaseItemKind.SERIES, "A").timeRemainingOrRuntime)
        assertNull(item(BaseItemKind.SEASON, "A").timeRemainingOrRuntime)
    }

    @Test
    fun `connection problems are found inside other exceptions`() {
        assertTrue(RuntimeException("x", ConnectException("refused")).isConnectionProblem())
        assertFalse(RuntimeException("x").isConnectionProblem())
        assertFalse(null.isConnectionProblem())
    }
}
