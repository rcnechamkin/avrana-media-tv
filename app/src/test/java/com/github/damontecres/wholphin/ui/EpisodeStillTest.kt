package com.github.damontecres.wholphin.ui

import com.github.damontecres.wholphin.data.model.HomeRowViewOptions
import com.github.damontecres.wholphin.ui.cards.fitsEpisodeStill
import com.github.damontecres.wholphin.ui.main.settings.HomeRowPresets
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EpisodeStillTest {
    @Test
    fun `posters and squares keep their art`() {
        assertFalse(fitsEpisodeStill(AspectRatios.TALL))
        assertFalse(fitsEpisodeStill(AspectRatios.SQUARE))
        assertFalse(fitsEpisodeStill(HomeRowViewOptions().episodeAspectRatio.ratio))
    }

    @Test
    fun `wide cards show the still`() {
        assertTrue(fitsEpisodeStill(AspectRatios.WIDE))
        assertTrue(fitsEpisodeStill(AspectRatios.FOUR_THREE))
        assertTrue(fitsEpisodeStill(HomeRowPresets.SeriesThumbs.continueWatching.episodeAspectRatio.ratio))
    }
}
