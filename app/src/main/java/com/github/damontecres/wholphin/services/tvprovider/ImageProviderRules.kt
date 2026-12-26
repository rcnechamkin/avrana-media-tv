package com.github.damontecres.wholphin.services.tvprovider

import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import okhttp3.Response
import java.io.IOException

/** The most redirects to follow for one image */
internal const val MAX_IMAGE_REDIRECTS = 3

/** The largest image to load, in bytes */
internal const val MAX_IMAGE_BYTES = 8L * 1024 * 1024

private val ITEM_ID_REGEX = Regex("[0-9a-fA-F]{32}|[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")

/** Without '/', '\' or '%', which some servers would decode into another path */
private val IMAGE_SEGMENT_REGEX = Regex("[A-Za-z0-9_-]+(\\.[A-Za-z0-9_-]+)*")

/**
 * Whether the [url] is the image of an item (`/Items/{id}/Images/...`) on one of the servers saved on this device
 *
 * Any app can ask [ImageProvider] for any address, so everything else is refused.
 */
fun isAllowedImageUrl(
    url: String,
    savedServerUrls: List<String>,
): Boolean {
    // Parsing also resolves "..", so this checks the path that would be requested
    val image = url.toHttpUrlOrNull() ?: return false
    if (image.hasUserInfo) return false
    return savedServerUrls.any { saved ->
        val server = saved.toHttpUrlOrNull() ?: return@any false
        val basePath = server.pathSegments.dropLastWhile { it.isEmpty() }
        image.scheme == server.scheme &&
            image.host == server.host &&
            image.port == server.port &&
            image.pathSegments.take(basePath.size) == basePath &&
            isItemImagePath(image.pathSegments.drop(basePath.size))
    }
}

private fun isItemImagePath(segments: List<String>): Boolean =
    segments.size > 3 &&
        segments[0] == "Items" &&
        ITEM_ID_REGEX.matches(segments[1]) &&
        segments[2] == "Images" &&
        segments.drop(3).all { IMAGE_SEGMENT_REGEX.matches(it) }

/**
 * Get where a redirect leads, or null if it shouldn't be followed
 *
 * Only the same host is allowed, though it may switch from http to https (and so to another port).
 */
fun allowedRedirect(
    from: HttpUrl,
    location: String?,
): HttpUrl? =
    location
        ?.let { from.resolve(it) }
        ?.takeIf { it.host == from.host && !it.hasUserInfo && (it.isHttps || !from.isHttps) }

private val HttpUrl.hasUserInfo: Boolean get() = username.isNotEmpty() || password.isNotEmpty()

/**
 * Download an image, following only the redirects that [allowedRedirect] accepts
 *
 * @param client must not follow redirects by itself
 */
@Throws(IOException::class)
internal fun fetchImage(
    client: Call.Factory,
    url: HttpUrl,
): ByteArray {
    var current = url
    var redirects = 0
    while (true) {
        client.newCall(Request.Builder().url(current).build()).execute().use { response ->
            if (!response.isRedirect) return readImage(response)
            if (++redirects > MAX_IMAGE_REDIRECTS) throw IOException("Too many redirects")
            current =
                allowedRedirect(current, response.header("Location"))
                    ?: throw IOException("Redirect not allowed")
        }
    }
}

private fun readImage(response: Response): ByteArray {
    if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
    val body = response.body
    if (body.contentType()?.type != "image") throw IOException("Not an image")
    // The length isn't always known in advance, so also count while reading
    if (body.contentLength() > MAX_IMAGE_BYTES || body.source().request(MAX_IMAGE_BYTES + 1)) {
        throw IOException("Image too large")
    }
    return body.source().readByteArray()
}
