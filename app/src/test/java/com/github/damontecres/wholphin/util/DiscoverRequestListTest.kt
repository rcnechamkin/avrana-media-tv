package com.github.damontecres.wholphin.util

import com.github.damontecres.wholphin.data.model.DiscoverItem
import com.github.damontecres.wholphin.data.model.SeerrAvailability
import com.github.damontecres.wholphin.data.model.SeerrItemType
import com.github.damontecres.wholphin.services.SeerrApi
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

class DiscoverRequestListTest {
    private val job = Job()
    private val requested = CopyOnWriteArrayList<Int>()

    @After
    fun tearDown() = job.cancel()

    /** [page] gives the ids the server kept on a page after its rules */
    private fun list(
        total: Int,
        page: (Int) -> List<Int>,
    ) = DiscoverRequestList(
        api = mockk<SeerrApi>(),
        requestHandler =
            object : DiscoverRequestHandler<Int> {
                override suspend fun execute(
                    api: SeerrApi,
                    pageNumber: Int,
                ): QueryResult<Int> {
                    requested.add(pageNumber)
                    return QueryResult(page(pageNumber), total)
                }
            },
        transform = ::item,
        scope = CoroutineScope(job + Dispatchers.Default),
        hideBlocklistedItems = false,
    )

    private fun item(id: Int) =
        DiscoverItem(
            id = id,
            type = SeerrItemType.MOVIE,
            title = "$id",
            subtitle = null,
            overview = null,
            availability = SeerrAvailability.UNKNOWN,
            releaseDate = null,
            posterUrl = null,
            backDropUrl = null,
            logoUrl = null,
            jellyfinItemId = null,
        )

    private fun eightPerPage(page: Int) = List(8) { page * 100 + it }

    @Test
    fun `slots the server's rules left empty get filled`() =
        runBlocking {
            val list = list(total = 5000, page = ::eightPerPage).init()
            assertEquals(8 + DiscoverRequestList.LOADING_ITEMS, list.size)
            // Within the first page of 20, but the server only kept 8
            assertNull(list[15])
            withTimeout(5_000) { while (list[15] == null) delay(10) }
            assertEquals((0..15).map { list[it]!!.id }.distinct().size, 16)
        }

    @Test
    fun `loading cards go away at the end`() =
        runBlocking {
            val list = list(total = 60, page = ::eightPerPage).init()
            assertNull(list.getBlocking(1000))
            assertEquals(24, list.size)
            assertTrue(list.all { it != null })
        }

    @Test
    fun `gives up when the rules drop everything`() =
        runBlocking {
            val list = list(total = 10_000) { emptyList() }.init()
            assertEquals(0, list.size)
            assertTrue(requested.size < 15)
        }

    @Test
    fun `failing pages do not load forever`() =
        runBlocking {
            val list = list(total = 5000) { if (it == 1) eightPerPage(1) else error("server down") }.init()
            assertNull(list[10])
            withTimeout(15_000) { while (list.size > 8) delay(20) }
            assertNotNull(list[7])
        }

    @Test
    fun `an earlier index does not fetch pages again`() =
        runBlocking {
            val list = list(total = 5000, page = ::eightPerPage).init()
            list.getBlocking(40)
            val before = requested.size
            assertNotNull(list.getBlocking(3))
            assertEquals(before, requested.size)
            assertEquals(requested.size, requested.distinct().size)
        }
}
