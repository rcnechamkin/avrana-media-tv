package com.github.damontecres.wholphin.services

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.Locale
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds

/**
 * Whether to tell the user about an available update, given the time since they were last told
 *
 * A negative time means the device clock was moved back since then, so that time can't be trusted.
 */
fun shouldNotifyUpdate(
    timeSinceLast: Duration,
    threshold: Duration,
): Boolean = timeSinceLast.isNegative() || timeSinceLast > threshold

/**
 * Whether to ask for the latest release again, given when that last succeeded (both in epoch milliseconds)
 *
 * If the device clock was moved back since then, that time can't be trusted.
 */
fun shouldFetch(
    now: Long,
    lastFetched: Long,
    minInterval: Duration = 6.hours,
): Boolean = now < lastFetched || (now - lastFetched).milliseconds >= minInterval

/**
 * Whether an https download was redirected to a server without https
 */
fun isTransportDowngrade(
    requestedHttps: Boolean,
    servedHttps: Boolean,
): Boolean = requestedHttps && !servedHttps

private val SHA256_DIGEST_REGEX = Regex("sha256:([0-9a-fA-F]{64})")

/**
 * Get the hex SHA-256 from a GitHub release asset's `digest`, or null if there isn't one
 */
fun parseSha256Digest(digest: String?): String? =
    digest
        ?.let { SHA256_DIGEST_REGEX.matchEntire(it) }
        ?.groupValues
        ?.get(1)
        ?.lowercase()

/**
 * Copy the download from [input] to [out], throwing if it doesn't match the [expectedSha256] (if known)
 */
suspend fun copyVerified(
    input: InputStream,
    out: OutputStream,
    expectedSha256: String?,
    callback: DownloadCallback,
) {
    val digest = MessageDigest.getInstance("SHA-256")
    copyTo(DigestInputStream(input, digest), out, callback = callback)
    val actual = digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it) }
    if (expectedSha256 != null && !actual.equals(expectedSha256, ignoreCase = true)) {
        throw IOException("The downloaded update is damaged, please try again")
    }
}

/**
 * Choose the release asset for this device: its preferred ABI if there is one, otherwise the universal APK
 */
fun selectReleaseAsset(
    assets: JsonArray,
    debug: Boolean,
    supportedABIs: List<String>,
    assetName: String,
): JsonObject? {
    val abiSuffix = supportedABIs.firstOrNull()?.let { "-$it" } ?: ""
    val releaseSuffix = if (debug) "-debug" else "-release"
    val preferredNames =
        buildList {
            add("$assetName${releaseSuffix}$abiSuffix.apk")
            add("$assetName$releaseSuffix.apk")
            if (!debug) {
                add("$assetName$abiSuffix.apk")
                add("$assetName.apk")
            }
        }
    return preferredNames.firstNotNullOfOrNull { name ->
        assets
            .map { it.jsonObject }
            .firstOrNull { it["name"]?.jsonPrimitive?.contentOrNull == name }
    }
}
