package com.github.damontecres.wholphin.services

import com.github.damontecres.wholphin.api.seerr.model.MediaInfo
import com.github.damontecres.wholphin.api.seerr.model.MediaRequest
import com.github.damontecres.wholphin.api.seerr.model.Season
import com.github.damontecres.wholphin.api.seerr.model.TvDetails
import com.github.damontecres.wholphin.data.model.SeerrAvailability
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NextSeasonOfferTest {
    private fun offer(
        finished: Int,
        library: List<Int>,
        vararg seerr: SeerrSeason,
    ) = nextSeasonOffer(finished, library, seerr.toList())

    @Test
    fun `The season after the last one in the library is offered`() {
        assertEquals(3, offer(2, listOf(1, 2), SeerrSeason(1), SeerrSeason(2), SeerrSeason(4), SeerrSeason(3)))
        assertEquals(3, offer(2, listOf(1, 2), SeerrSeason(3, SeerrAvailability.DELETED)))
    }

    @Test
    fun `Nothing is offered while the library has a later season`() {
        assertNull(offer(1, listOf(1, 2), SeerrSeason(3)))
    }

    @Test
    fun `Nothing is offered that is on its way, there or refused`() {
        assertNull(offer(2, listOf(2), SeerrSeason(3, requested = true)))
        listOf(
            SeerrAvailability.PENDING,
            SeerrAvailability.PROCESSING,
            SeerrAvailability.PARTIALLY_AVAILABLE,
            SeerrAvailability.AVAILABLE,
            SeerrAvailability.BLOCKLISTED,
        ).forEach { assertNull(it.name, offer(2, listOf(2), SeerrSeason(3, it))) }
    }

    @Test
    fun `Specials neither lead to an offer nor are offered`() {
        assertNull(offer(0, listOf(0), SeerrSeason(1)))
        assertNull(offer(1, listOf(0, 1), SeerrSeason(0), SeerrSeason(1)))
    }

    @Test
    fun `Nothing is offered without a later season`() {
        assertNull(offer(2, listOf(1, 2), SeerrSeason(1), SeerrSeason(2)))
        assertNull(offer(2, listOf(1, 2)))
        assertNull(offer(2, emptyList(), SeerrSeason(3)))
    }

    @Test
    fun `Seerr's answer is read from the series, its availability and its requests`() {
        val tv =
            TvDetails(
                seasons = (0..6).map { Season(seasonNumber = it, episodeCount = if (it == 6) 0 else 8) },
                mediaInfo =
                    MediaInfo(
                        seasons =
                            listOf(
                                Season(seasonNumber = 1, status = 5, status4k = 1),
                                Season(seasonNumber = 2, status = 1, status4k = 4),
                                Season(seasonNumber = 3, status = 1),
                            ),
                        requests =
                            listOf(
                                MediaRequest(id = 1, status = 1, seasons = listOf(Season(seasonNumber = 4))),
                                MediaRequest(id = 2, status = 2, is4k = true, seasons = listOf(Season(seasonNumber = 5))),
                            ),
                    ),
            )
        assertEquals(
            listOf(
                SeerrSeason(0),
                SeerrSeason(1, SeerrAvailability.AVAILABLE),
                SeerrSeason(2, SeerrAvailability.PARTIALLY_AVAILABLE),
                SeerrSeason(3),
                SeerrSeason(4, requested = true),
                SeerrSeason(5, requested = true),
            ),
            tv.seerrSeasons(),
        )
    }
}
