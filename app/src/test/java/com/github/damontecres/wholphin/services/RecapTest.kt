package com.github.damontecres.wholphin.services

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.UUID

class RecapTest {
    private fun season(
        season: Int?,
        played: IntRange,
        count: Int = 10,
    ) = (1..count).map { entry(season, it, it in played) }

    private fun entry(
        season: Int?,
        number: Int?,
        played: Boolean = true,
        overview: String? = "What happened",
    ) = RecapEntry(UUID.randomUUID(), season, number, "Title", overview, played)

    private fun List<RecapEntry>.before(
        season: Int,
        number: Int,
        limit: Int = RECAP_LIMIT,
    ) = recapBefore(this, first { it.season == season && it.number == number }.id, limit).map { it.season to it.number }

    @Test
    fun `Only what was watched is told, wherever the focus is`() {
        val episodes = season(1, played = 1..3)
        assertEquals(listOf(1 to 1, 1 to 2, 1 to 3), episodes.before(1, 8))
        // Neither the focused episode nor a later one, although they were watched
        assertEquals(listOf(1 to 1), episodes.before(1, 2))
    }

    @Test
    fun `The first episode has no story before it`() {
        assertEquals(emptyList<Any>(), season(1, played = 1..10).before(1, 1))
        assertEquals(emptyList<Any>(), season(1, played = IntRange.EMPTY).before(1, 5))
    }

    @Test
    fun `The most recent episodes come from both seasons in the order they aired`() {
        val episodes = (season(2, played = 1..10) + season(1, played = 1..10)).shuffled()
        assertEquals(listOf(1 to 8, 1 to 9, 1 to 10, 2 to 1, 2 to 2), episodes.before(2, 3))
        assertEquals(listOf(2 to 1, 2 to 2), episodes.before(2, 3, limit = 2))
    }

    @Test
    fun `Episodes without an overview are skipped and don't count`() {
        val episodes = season(1, played = 1..10).map { if (it.number in listOf(7, 8)) it.copy(overview = " ") else it }
        assertEquals(listOf(2, 3, 4, 5, 6).map { 1 to it }, episodes.before(1, 9))
        assertEquals(emptyList<Any>(), episodes.map { it.copy(overview = null) }.before(1, 9))
    }

    @Test
    fun `Specials and episodes without a number are left out`() {
        val episodes = season(1, played = 1..2) + season(0, played = 1..5) + entry(null, 1) + entry(1, null)
        assertEquals(listOf(1 to 1, 1 to 2), episodes.before(1, 4))
        assertEquals(emptyList<Any>(), episodes.before(0, 5))
    }

    @Test
    fun `Nothing is told for an episode that isn't in the list`() {
        assertEquals(emptyList<Any>(), recapBefore(season(1, played = 1..10), UUID.randomUUID()))
    }
}
