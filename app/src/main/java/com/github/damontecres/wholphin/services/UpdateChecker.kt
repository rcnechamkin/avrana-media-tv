package com.github.damontecres.wholphin.services

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import com.github.damontecres.wholphin.BuildConfig
import com.github.damontecres.wholphin.R
import com.github.damontecres.wholphin.services.UpdateChecker.Companion.ASSET_NAME
import com.github.damontecres.wholphin.services.hilt.StandardOkHttpClient
import com.github.damontecres.wholphin.ui.isNotNullOrBlank
import com.github.damontecres.wholphin.ui.showToast
import com.github.damontecres.wholphin.util.Version
import com.github.damontecres.wholphin.util.WholphinDispatchers
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import timber.log.Timber
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Checks if an app update is available
 */
@Singleton
class UpdateChecker
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
        @param:StandardOkHttpClient private val okHttpClient: OkHttpClient,
    ) {
        companion object {
            val ASSET_NAME = BuildConfig.UPDATE_ASSET_NAME
            val APK_NAME = "$ASSET_NAME.apk"

            /** Default "latest release" URL for this build flavor */
            val DEFAULT_UPDATE_URL = "${BuildConfig.RELEASES_API}/latest"

            /**
             * The update URL to use. A URL saved before this build pointed the updater
             * somewhere else (the upstream Wholphin repo) is replaced with this flavor's default.
             */
            fun effectiveUpdateUrl(saved: String?): String =
                if (saved.isNullOrBlank() ||
                    (BuildConfig.RELEASES_API != UPSTREAM_RELEASES_API && saved.startsWith(UPSTREAM_RELEASES_API))
                ) {
                    DEFAULT_UPDATE_URL
                } else {
                    saved
                }

            private const val UPSTREAM_RELEASES_API = "https://api.github.com/repos/damontecres/Wholphin/releases"

            private const val APK_MIME_TYPE = "application/vnd.android.package-archive"

            private val NOTE_REGEX = Regex("<!-- app-note:(.+) -->")

            private val START_DELAY = 5.seconds

            val ACTIVE = BuildConfig.UPDATING_ENABLED
        }

        /** A release to ask about at app start (UPDATE_PROMPT builds); cleared once answered */
        val updatePrompt = kotlinx.coroutines.flow.MutableStateFlow<Release?>(null)

        /**
         * The automatic check, which first leaves the start of the app some time for itself
         */
        suspend fun checkAfterStart(updateUrl: String) {
            delay(START_DELAY)
            maybeShowUpdateToast(updateUrl)
        }

        /**
         * If the app hasn't recently checked, check for any updates and if there is one, show a toast message
         *
         * This is safe to call many times because it will only show the toast at most once every 12 hours and
         * only ask for the latest release again after a while, see [shouldFetch]
         *
         * @param showNegativeToast the user asked for this check, so always do it and also tell if there is no update
         */
        suspend fun maybeShowUpdateToast(
            updateUrl: String,
            showNegativeToast: Boolean = false,
        ) {
            val pref = PreferenceManager.getDefaultSharedPreferences(context)
            val now = Date()
            val lastFetchedKey = context.getString(R.string.pref_key_update_last_fetched)
            if (!showNegativeToast && !shouldFetch(now.time, pref.getLong(lastFetchedKey, 0))) {
                Timber.v("Skipping update check, the last one was recent")
                return
            }
            val lastUpdateCheckThreshold =
                pref
                    .getLong(context.getString(R.string.pref_key_update_last_check_threshold), 12)
                    .hours
            val lastUpdateCheck =
                pref.getLong(
                    context.getString(R.string.pref_key_update_last_check),
                    0,
                )
            val timeSince = (now.time - lastUpdateCheck).milliseconds
            Timber.v("Last successful update check was $timeSince ago")
            val installedVersion = getInstalledVersion()
            val latestRelease = getLatestRelease(updateUrl)
            if (latestRelease?.downloadUrl != null) {
                // Otherwise it failed or the release's files are still being uploaded, so ask again soon
                pref.edit { putLong(lastFetchedKey, now.time) }
            }
            if (latestRelease != null && latestRelease.version.isGreaterThan(installedVersion)) {
                Timber.v("Update available $installedVersion => ${latestRelease.version}")
                if (latestRelease.downloadUrl == null) {
                    // Such as while the release's files are still being uploaded
                    Timber.w("Skipping update notification, no apk for this device in the release")
                } else if (!shouldNotifyUpdate(timeSince, lastUpdateCheckThreshold)) {
                    Timber.i(
                        "Skipping update notification, threshold is $lastUpdateCheckThreshold",
                    )
                } else {
                    // Only when notifying, or else frequent app starts would postpone the notification forever
                    pref.edit {
                        putLong(context.getString(R.string.pref_key_update_last_check), now.time)
                    }
                    if (BuildConfig.UPDATE_PROMPT) {
                        updatePrompt.value = latestRelease
                    } else {
                        showToast(
                            context,
                            "Update available: $installedVersion => ${latestRelease.version}!",
                            Toast.LENGTH_LONG,
                        )
                    }
                }
            } else {
                Timber.v("No update available for $installedVersion")
                if (showNegativeToast) {
                    showToast(
                        context,
                        "No updates available, $installedVersion is the latest!",
                        Toast.LENGTH_LONG,
                    )
                }
            }
        }

        /**
         * Get the currently installed version
         */
        fun getInstalledVersion(): Version {
            val pkgInfo = context.packageManager.getPackageInfo(context.packageName, 0)
            return Version.fromString(pkgInfo.versionName!!)
        }

        suspend fun getRelease(version: Version): Release? {
            val url =
                "${BuildConfig.RELEASES_API}/tags/${BuildConfig.RELEASE_TAG_PREFIX}${version.major}.${version.minor}.${version.patch}"
            return withContext(WholphinDispatchers.IO) {
                val request =
                    Request
                        .Builder()
                        .url(url)
                        .get()
                        .build()
                getRelease(request)
            }
        }

        /**
         * Get the latest released version
         */
        suspend fun getLatestRelease(updateUrl: String): Release? =
            withContext(WholphinDispatchers.IO) {
                val request =
                    Request
                        .Builder()
                        .url(effectiveUpdateUrl(updateUrl))
                        .get()
                        .build()
                getRelease(request)
            }

        private fun getRelease(request: Request): Release? {
            return okHttpClient.newCall(request).execute().use {
                if (it.isSuccessful) {
                    val result = Json.parseToJsonElement(it.body.string())
                    val name = result.jsonObject["name"]?.jsonPrimitive?.contentOrNull
                    val version = Version.tryFromString(name)
                    val publishedAt =
                        result.jsonObject["published_at"]?.jsonPrimitive?.contentOrNull
                    val body = result.jsonObject["body"]?.jsonPrimitive?.contentOrNull
                    val asset =
                        result.jsonObject["assets"]
                            ?.jsonArray
                            ?.let { assets ->
                                selectReleaseAsset(assets, BuildConfig.DEBUG, Build.SUPPORTED_ABIS.toList(), ASSET_NAME)
                            }
                    val downloadUrl = asset?.get("browser_download_url")?.jsonPrimitive?.contentOrNull
                    val sha256 = parseSha256Digest(asset?.get("digest")?.jsonPrimitive?.contentOrNull)
                    Timber.v("version=$version, downloadUrl=$downloadUrl")
                    if (version != null) {
                        val notes =
                            if (body.isNotNullOrBlank()) {
                                NOTE_REGEX
                                    .findAll(body)
                                    .map { m ->
                                        m.groupValues[1]
                                    }.toList()
                            } else {
                                emptyList()
                            }
                        return@use Release(version, downloadUrl, publishedAt, body, notes, sha256)
                    } else {
                        Timber.w("Update version parsing failed. name=$name")
                    }
                } else {
                    Timber.w("Update check failed ${it.code}: ${it.message}")
                }
                return@use null
            }
        }

        /**
         * Download and install an update
         */
        @SuppressLint("RequestInstallPackagesPolicy")
        suspend fun installRelease(
            release: Release,
            callback: DownloadCallback,
        ) {
            withContext(WholphinDispatchers.IO) {
                cleanup()
                val request =
                    Request
                        .Builder()
                        .url(release.downloadUrl!!)
                        .get()
                        .build()
                okHttpClient.newCall(request).execute().use {
                    if (isTransportDowngrade(request.url.isHttps, it.request.url.isHttps)) {
                        throw IOException("The update download was redirected to a server without https")
                    }
                    if (it.isSuccessful) {
                        Timber.v("Request successful for ${release.downloadUrl}")
                        callback.contentLength(it.body.contentLength())
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            val contentValues =
                                ContentValues().apply {
                                    put(MediaStore.MediaColumns.DISPLAY_NAME, APK_NAME)
                                    put(MediaStore.MediaColumns.MIME_TYPE, APK_MIME_TYPE)
                                    put(
                                        MediaStore.MediaColumns.RELATIVE_PATH,
                                        Environment.DIRECTORY_DOWNLOADS,
                                    )
                                }
                            val resolver = context.contentResolver
                            val uri =
                                resolver.insert(
                                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                                    contentValues,
                                )
                            if (uri != null) {
                                it.body.byteStream().use { input ->
                                    resolver.openOutputStream(uri).use { output ->
                                        copyOrCleanup(input, output!!, release.sha256, callback)
                                    }
                                }

                                val intent = Intent(Intent.ACTION_INSTALL_PACKAGE)
                                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                                intent.data = uri
                                context.startActivity(intent)
                            } else {
                                Timber.e("Resolver URI is null, trying fallback")
//                                showToast(context, "Unable to download the apk")
                                val targetFile = fallbackDownload(it, release.sha256, callback)
                                val intent = Intent(Intent.ACTION_INSTALL_PACKAGE)
                                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                                intent.data =
                                    FileProvider.getUriForFile(
                                        context,
                                        context.packageName + ".provider",
                                        targetFile,
                                    )
                                context.startActivity(intent)
                            }
                        } else {
                            val targetFile = fallbackDownload(it, release.sha256, callback)
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                                val intent = Intent(Intent.ACTION_INSTALL_PACKAGE)
                                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                                intent.data =
                                    FileProvider.getUriForFile(
                                        context,
                                        context.packageName + ".provider",
                                        targetFile,
                                    )
                                context.startActivity(intent)
                            } else {
                                val intent = Intent(Intent.ACTION_VIEW)
                                intent.setDataAndType(Uri.fromFile(targetFile), APK_MIME_TYPE)
                                intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                context.startActivity(intent)
                            }
                        }
                    } else {
                        Timber.v("Request failed for ${release.downloadUrl}: ${it.code}")
                        showToast(context, "Error downloading the apk: ${it.code}")
                    }
                }
            }
        }

        private suspend fun copyOrCleanup(
            input: InputStream,
            output: OutputStream,
            expectedSha256: String?,
            callback: DownloadCallback,
        ) {
            try {
                copyVerified(input, output, expectedSha256, callback)
            } catch (ex: Exception) {
                // Canceled, interrupted or damaged: don't leave the partial apk on the device
                cleanup()
                throw ex
            }
        }

        private suspend fun fallbackDownload(
            response: Response,
            expectedSha256: String?,
            callback: DownloadCallback,
        ): File {
            val downloadDir =
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            downloadDir.mkdirs()
            val targetFile = File(downloadDir, APK_NAME)
            targetFile.outputStream().use { output ->
                response.body.byteStream().use { input ->
                    copyOrCleanup(input, output, expectedSha256, callback)
                }
            }
            return targetFile
        }

        /**
         * Check if the app has permission to write the download
         */
        fun hasPermissions(): Boolean =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ||
                (
                    ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.WRITE_EXTERNAL_STORAGE,
                    ) == PackageManager.PERMISSION_GRANTED &&
                        ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.READ_EXTERNAL_STORAGE,
                        ) == PackageManager.PERMISSION_GRANTED
                )

        /**
         * Delete previously downloaded APKs
         */
        fun cleanup() {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    context.contentResolver
                        .query(
                            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                            arrayOf(
                                MediaStore.MediaColumns._ID,
                                MediaStore.Files.FileColumns.DISPLAY_NAME,
                            ),
                            "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ? AND ${MediaStore.MediaColumns.MIME_TYPE} = ?",
                            arrayOf(context.getString(R.string.app_name) + "%", APK_MIME_TYPE),
                            null,
                        )?.use { cursor ->
                            while (cursor.moveToNext()) {
                                val id = cursor.getString(0)
                                val displayName = cursor.getString(1)
                                Timber.v("id=$id, displayName=$displayName")
                            }
                        }
                    val deletedRows =
                        context.contentResolver.delete(
                            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                            "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ? AND ${MediaStore.MediaColumns.MIME_TYPE} = ?",
                            arrayOf("$ASSET_NAME%", APK_MIME_TYPE),
                        )
                    Timber.i("Deleted $deletedRows rows")
                } else {
                    val downloadDir =
                        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                    val targetFile = File(downloadDir, APK_NAME)
                    if (targetFile.exists()) {
                        targetFile.delete()
                    }
                }
            } catch (ex: Exception) {
                Timber.e(ex, "Exception during cleanup")
            }
        }
    }

@Serializable
data class Release(
    val version: Version,
    val downloadUrl: String?,
    val publishedAt: String?,
    val body: String?,
    val notes: List<String>,
    val sha256: String? = null,
) {
    val content =
        "# ${version}\n" +
            (
                (notes.joinToString("\n").takeIf { it.isNotNullOrBlank() } ?: "") +
                    (body ?: "")
            ).replace(
                Regex("https://github.com/\\w*/\\w+/pull/(\\d+)"),
                "#$1",
            )
                // Remove the last line for full changelog since it's just a link
                .replace(Regex("\\*\\*Full Changelog\\*\\*.*"), "")
}

interface DownloadCallback {
    fun contentLength(contentLength: Long)

    fun bytesDownloaded(bytes: Long)
}

suspend fun copyTo(
    input: InputStream,
    out: OutputStream,
    bufferSize: Int = 64 * 1024,
    callback: DownloadCallback,
): Long =
    withContext(WholphinDispatchers.IO) {
        var bytesCopied: Long = 0
        val buffer = ByteArray(bufferSize)
        var bytes = input.read(buffer)
        while (bytes >= 0) {
            ensureActive()
            out.write(buffer, 0, bytes)
            bytesCopied += bytes
            callback.bytesDownloaded(bytesCopied)
            bytes = input.read(buffer)
        }
        return@withContext bytesCopied
    }

fun getDownloadUrl(
    assets: JsonArray,
    debug: Boolean,
    supportedABIs: List<String> = Build.SUPPORTED_ABIS.toList(),
): String? =
    selectReleaseAsset(assets, debug, supportedABIs, ASSET_NAME)
        ?.get("browser_download_url")
        ?.jsonPrimitive
        ?.contentOrNull
