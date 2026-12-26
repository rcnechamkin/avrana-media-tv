package com.github.damontecres.wholphin.services

import com.github.damontecres.wholphin.services.hilt.isSameServer
import com.github.damontecres.wholphin.services.tvprovider.hiddenFromWatchNext
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerRulesTest {
    @Test
    fun `only the user's own server gets the token`() {
        val server = "https://watch.example.com/jellyfin".toHttpUrl()
        assertTrue("https://watch.example.com/Items/1/Images/Primary".toHttpUrl().isSameServer(server))
        assertFalse("https://image.tmdb.org/t/p/w500/a.jpg".toHttpUrl().isSameServer(server))
        assertFalse("http://watch.example.com/Items".toHttpUrl().isSameServer(server))
        assertFalse("https://watch.example.com:8920/Items".toHttpUrl().isSameServer(server))
    }

    @Test
    fun `an item hidden from the launcher stays hidden until more of it is watched`() {
        val first = hiddenFromWatchNext(emptySet(), setOf("a"), mapOf("a" to 5L, "b" to 0L))
        assertEquals(setOf("a|5"), first)
        // The hidden row is gone from the launcher by now
        assertEquals(first, hiddenFromWatchNext(first, emptySet(), mapOf("a" to 5L, "b" to 0L)))
        assertEquals(emptySet<String>(), hiddenFromWatchNext(first, emptySet(), mapOf("a" to 9L)))
        assertEquals(emptySet<String>(), hiddenFromWatchNext(first, emptySet(), mapOf("b" to 0L)))
    }
}
