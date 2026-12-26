package com.github.damontecres.wholphin.services

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds

class UpdateRulesTest {
    private val callback =
        object : DownloadCallback {
            override fun contentLength(contentLength: Long) = Unit

            override fun bytesDownloaded(bytes: Long) = Unit
        }

    private fun assets(vararg names: String): JsonArray = buildJsonArray { names.forEach { addJsonObject { put("name", it) } } }

    private fun select(
        assets: JsonArray,
        vararg abis: String,
    ): String? = selectReleaseAsset(assets, false, abis.toList(), "AvranaMediaTV")?.get("name")?.jsonPrimitive?.contentOrNull

    @Test
    fun `Notify only after the threshold`() {
        Assert.assertFalse(shouldNotifyUpdate(1.hours, 12.hours))
        Assert.assertFalse(shouldNotifyUpdate(12.hours, 12.hours))
        Assert.assertTrue(shouldNotifyUpdate(12.hours + 1.milliseconds, 12.hours))
    }

    @Test
    fun `Notify if the clock was moved back`() {
        Assert.assertTrue(shouldNotifyUpdate((-1).hours, 12.hours))
    }

    @Test
    fun `Fetch again after the interval`() {
        val now = 1_000_000_000_000L
        Assert.assertTrue(shouldFetch(now, 0))
        Assert.assertFalse(shouldFetch(now, now))
        Assert.assertFalse(shouldFetch(now, now - 6.hours.inWholeMilliseconds + 1))
        Assert.assertTrue(shouldFetch(now, now - 6.hours.inWholeMilliseconds))
        Assert.assertFalse(shouldFetch(now, now - 6.hours.inWholeMilliseconds, minInterval = 7.hours))
    }

    @Test
    fun `Fetch if the clock was moved back`() {
        Assert.assertTrue(shouldFetch(now = 1_000, lastFetched = 1_001))
    }

    @Test
    fun `Only https to http is a downgrade`() {
        Assert.assertTrue(isTransportDowngrade(requestedHttps = true, servedHttps = false))
        Assert.assertFalse(isTransportDowngrade(requestedHttps = true, servedHttps = true))
        Assert.assertFalse(isTransportDowngrade(requestedHttps = false, servedHttps = false))
    }

    @Test
    fun `Parse digest`() {
        val hex = "7dafe480de037e413702ccc38dbed6463b74ff4576b37e6fc003133eb12ae732"
        Assert.assertEquals(hex, parseSha256Digest("sha256:$hex"))
        Assert.assertEquals(hex, parseSha256Digest("sha256:${hex.uppercase()}"))
        Assert.assertNull(parseSha256Digest(null))
        Assert.assertNull(parseSha256Digest("sha256:abc"))
        Assert.assertNull(parseSha256Digest("sha512:$hex"))
    }

    @Test
    fun `Select the device's abi and fall back to universal`() {
        val assets =
            assets(
                "SHA256SUMS.txt",
                "AvranaMediaTV-release.apk",
                "AvranaMediaTV-release-armeabi-v7a.apk",
                "AvranaMediaTV-release-arm64-v8a.apk",
            )
        Assert.assertEquals("AvranaMediaTV-release-arm64-v8a.apk", select(assets, "arm64-v8a", "armeabi-v7a"))
        Assert.assertEquals("AvranaMediaTV-release-armeabi-v7a.apk", select(assets, "armeabi-v7a"))
        Assert.assertEquals("AvranaMediaTV-release.apk", select(assets, "x86"))
        Assert.assertEquals("AvranaMediaTV-release.apk", select(assets))
    }

    @Test
    fun `Select nothing from a release without matching assets`() {
        Assert.assertNull(select(assets(), "arm64-v8a"))
        Assert.assertNull(select(assets("Wholphin-release-arm64-v8a.apk"), "arm64-v8a"))
    }

    @Test
    fun `Copy accepts matching or unknown digest`() =
        runBlocking {
            // SHA-256 of "abc"
            val sha256 = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
            listOf(sha256, null).forEach {
                val out = ByteArrayOutputStream()
                copyVerified("abc".byteInputStream(), out, it, callback)
                Assert.assertEquals("abc", out.toString())
            }
        }

    @Test
    fun `Copy rejects a different digest`() {
        Assert.assertThrows(IOException::class.java) {
            runBlocking { copyVerified("abd".byteInputStream(), ByteArrayOutputStream(), "0".repeat(64), callback) }
        }
    }

    @Test(timeout = 10_000)
    fun `Canceling stops the copy`() {
        // Never ends by itself
        val endless =
            object : InputStream() {
                override fun read(): Int = 0

                override fun read(
                    b: ByteArray,
                    off: Int,
                    len: Int,
                ): Int = len
            }
        val discard =
            object : OutputStream() {
                override fun write(b: Int) = Unit

                override fun write(
                    b: ByteArray,
                    off: Int,
                    len: Int,
                ) = Unit
            }
        runBlocking {
            val job = async { copyVerified(endless, discard, null, callback) }
            delay(50)
            job.cancel()
            Assert.assertThrows(CancellationException::class.java) { runBlocking { job.await() } }
        }
    }
}
