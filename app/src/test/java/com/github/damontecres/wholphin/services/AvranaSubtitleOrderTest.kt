package com.github.damontecres.wholphin.services

import org.jellyfin.sdk.model.api.MediaStream
import org.jellyfin.sdk.model.api.MediaStreamType
import org.junit.Assert
import org.junit.Test

class AvranaSubtitleOrderTest {
    private fun subtitle(
        index: Int,
        text: Boolean = true,
        hearingImpaired: Boolean = false,
        default: Boolean = false,
        forced: Boolean = false,
    ) = MediaStream(
        type = MediaStreamType.SUBTITLE,
        index = index,
        language = "eng",
        isTextSubtitleStream = text,
        isHearingImpaired = hearingImpaired,
        isDefault = default,
        isForced = forced,
        isOriginal = false,
        isInterlaced = false,
        isExternal = false,
        supportsExternalStream = false,
    )

    private fun order(vararg subtitles: MediaStream) = subtitles.sortedWith(avranaSubtitleOrder).map { it.index }

    @Test
    fun `Text before image, even if the image track is the default`() {
        Assert.assertEquals(listOf(1, 0), order(subtitle(0, text = false, default = true), subtitle(1)))
    }

    @Test
    fun `Regular before hearing impaired`() {
        Assert.assertEquals(listOf(1, 0), order(subtitle(0, hearingImpaired = true), subtitle(1)))
    }

    @Test
    fun `Full image track before forced text`() {
        Assert.assertEquals(listOf(1, 0), order(subtitle(0, forced = true), subtitle(1, text = false)))
    }

    @Test
    fun `Full hearing impaired track before forced`() {
        Assert.assertEquals(listOf(1, 0), order(subtitle(0, forced = true), subtitle(1, hearingImpaired = true)))
    }
}
