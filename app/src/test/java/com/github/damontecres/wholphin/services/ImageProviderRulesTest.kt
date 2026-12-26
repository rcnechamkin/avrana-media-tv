package com.github.damontecres.wholphin.services

import com.github.damontecres.wholphin.services.tvprovider.MAX_IMAGE_BYTES
import com.github.damontecres.wholphin.services.tvprovider.allowedRedirect
import com.github.damontecres.wholphin.services.tvprovider.fetchImage
import com.github.damontecres.wholphin.services.tvprovider.isAllowedImageUrl
import io.mockk.every
import io.mockk.mockk
import okhttp3.Headers.Companion.headersOf
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.asResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.imageApi
import org.jellyfin.sdk.api.operations.ImageApi
import org.jellyfin.sdk.model.UUID
import org.jellyfin.sdk.model.api.ImageType
import org.junit.Assert
import org.junit.Test
import java.io.IOException

class ImageProviderRulesTest {
    private val image = "/Items/$ID/Images/Primary"

    private fun allowed(
        url: String,
        vararg saved: String = arrayOf("http://tv.example:8096"),
    ) = isAllowedImageUrl(url, saved.toList())

    @Test
    fun `Images of saved servers are allowed`() {
        listOf(
            "http://tv.example:8096$image",
            "http://tv.example:8096$image?quality=96&tag=abc",
            "http://TV.example:8096$image/0",
            "http://tv.example:8096/Items/${ID.replace("-", "")}/Images/Thumb",
        ).forEach { Assert.assertTrue(it, allowed(it)) }
    }

    @Test
    fun `The addresses this app gives the launcher are allowed`() {
        listOf("http://tv.example:8096", "http://tv.example:8096/", "https://tv.example/jellyfin", "https://tv.example/jellyfin/").forEach {
            val api = mockk<ApiClient>()
            every { api.baseUrl } returns it
            every { api.createUrl(any(), any(), any(), any()) } answers { callOriginal() }
            every { api.imageApi } returns ImageApi(api)
            val url = ImageUrlService(api).getItemImageUrl(UUID.fromString(ID), ImageType.THUMB, tag = "abc", imageIndex = 1)!!
            Assert.assertTrue(url, allowed(url, it))
        }
    }

    @Test
    fun `Everything else is refused`() {
        listOf(
            "",
            "not a url",
            "file:///data/data/secret",
            "content://other/Items/$ID/Images/Primary",
            "ftp://tv.example:8096$image",
            // Another scheme, host or port
            "https://tv.example:8096$image",
            "http://other.example:8096$image",
            "http://tv.example.evil.example:8096$image",
            "http://192.168.1.1:8096$image",
            "http://tv.example$image",
            "http://tv.example:8097$image",
            // User info
            "http://user@tv.example:8096$image",
            "http://user:pass@tv.example:8096$image",
            "http://:pass@tv.example:8096$image",
            "http://tv.example:8096@other.example$image",
            // Another path
            "http://tv.example:8096/",
            "http://tv.example:8096/System/Info",
            "http://tv.example:8096/?x=$image",
            "http://tv.example:8096/#$image",
            "http://tv.example:8096/other$image",
            "http://tv.example:8096/Items/$ID",
            "http://tv.example:8096/Items/$ID/Images",
            "http://tv.example:8096/Items/$ID/Images/",
            "http://tv.example:8096/Items/$ID/Download/Primary",
            "http://tv.example:8096/Items/not-an-id/Images/Primary",
            "http://tv.example:8096/Users/$ID/Images/Primary",
            // Path traversal
            "http://tv.example:8096/Items/$ID/Images/../../../System/Info",
            "http://tv.example:8096/Items/$ID/Images/%2e%2e/%2e%2e/%2e%2e/System/Info",
            "http://tv.example:8096/Items/$ID/Images/..%2f..%2f..%2fSystem%2fInfo",
            "http://tv.example:8096/Items/$ID/Images/..%5c..%5cSystem",
            "http://tv.example:8096/Items/$ID/Images/%252e%252e/System",
            "http://tv.example:8096/Items/../Images/Primary",
        ).forEach { Assert.assertFalse(it, allowed(it)) }
    }

    @Test
    fun `The path has to be under the base path`() {
        listOf("https://tv.example/media/jellyfin", "https://tv.example/media/jellyfin/").forEach { saved ->
            Assert.assertTrue(allowed("https://tv.example/media/jellyfin$image", saved))
            Assert.assertFalse(allowed("https://tv.example$image", saved))
            Assert.assertFalse(allowed("https://tv.example/media$image", saved))
            Assert.assertFalse(allowed("https://tv.example/media/jellyfin2$image", saved))
            Assert.assertFalse(allowed("https://tv.example/media/jellyfin/..$image", saved))
        }
    }

    @Test
    fun `Any saved server will do, but there has to be one`() {
        val url = "https://second.example$image"
        Assert.assertTrue(allowed(url, "http://tv.example:8096", "https://second.example"))
        Assert.assertTrue(allowed(url, "damaged", "https://second.example/"))
        Assert.assertFalse(allowed(url, "damaged"))
        Assert.assertFalse(isAllowedImageUrl(url, emptyList()))
    }

    @Test
    fun `Redirects stay on the host and don't drop https`() {
        val http = "http://tv.example:8096$image".toHttpUrl()
        val https = "https://tv.example$image".toHttpUrl()
        Assert.assertEquals(https, allowedRedirect(http, "https://tv.example$image"))
        Assert.assertEquals("http://tv.example:8096/web$image".toHttpUrl(), allowedRedirect(http, "/web$image"))
        Assert.assertNull(allowedRedirect(http, "https://other.example$image"))
        Assert.assertNull(allowedRedirect(http, "//192.168.1.1$image"))
        Assert.assertNull(allowedRedirect(http, "https://user@tv.example$image"))
        Assert.assertNull(allowedRedirect(http, "file:///etc/hosts"))
        Assert.assertNull(allowedRedirect(http, null))
        Assert.assertNull(allowedRedirect(https, "http://tv.example$image"))
    }

    private fun picture(content: String = "picture") = FakeAnswer(200, content.toResponseBody("image/webp".toMediaType()))

    private fun redirect(location: String) = FakeAnswer(302, "".toResponseBody(), headersOf("Location", location))

    private fun fetch(http: FakeHttp) = fetchImage(http.client, "http://tv.example$image".toHttpUrl())

    private fun assertRefused(
        http: FakeHttp,
        message: String,
    ) = Assert.assertEquals(message, Assert.assertThrows(IOException::class.java) { fetch(http) }.message)

    @Test
    fun `A redirect to https is followed`() {
        val http = FakeHttp { if (it.url.isHttps) picture() else redirect("https://tv.example$image") }
        Assert.assertEquals("picture", String(fetch(http)))
        Assert.assertEquals(listOf("http://tv.example$image", "https://tv.example$image"), http.requests)
    }

    @Test
    fun `A redirect to another host is never requested`() {
        val http = FakeHttp { redirect("http://192.168.1.1/") }
        assertRefused(http, "Redirect not allowed")
        Assert.assertEquals(1, http.requests.size)
    }

    @Test
    fun `At most 3 redirects are followed`() {
        fun redirecting(times: Int): FakeHttp {
            var left = times
            return FakeHttp { if (left-- > 0) redirect("/$left") else picture() }
        }
        Assert.assertEquals("picture", String(fetch(redirecting(3))))
        val tooMany = redirecting(4)
        assertRefused(tooMany, "Too many redirects")
        Assert.assertEquals(4, tooMany.requests.size)
    }

    @Test
    fun `Only images are accepted`() {
        assertRefused(FakeHttp { FakeAnswer(200, "<html>".toResponseBody("text/html".toMediaType())) }, "Not an image")
        assertRefused(FakeHttp { FakeAnswer(200, "?".toResponseBody()) }, "Not an image")
        assertRefused(FakeHttp { FakeAnswer(404, "".toResponseBody()) }, "HTTP 404")
    }

    @Test
    fun `Large images are refused with or without a known length`() {
        fun sized(
            size: Long,
            knownLength: Boolean,
        ) = FakeHttp {
            FakeAnswer(
                200,
                Buffer()
                    .write(ByteArray(size.toInt()))
                    .asResponseBody("image/png".toMediaType(), if (knownLength) size else -1),
            )
        }
        listOf(true, false).forEach { knownLength ->
            Assert.assertEquals(MAX_IMAGE_BYTES, fetch(sized(MAX_IMAGE_BYTES, knownLength)).size.toLong())
            assertRefused(sized(MAX_IMAGE_BYTES + 1, knownLength), "Image too large")
        }
    }

    companion object {
        private const val ID = "0f1e2d3c-4b5a-6978-8796-a5b4c3d2e1f0"
    }
}
