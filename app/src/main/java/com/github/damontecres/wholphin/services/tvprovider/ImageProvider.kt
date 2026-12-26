package com.github.damontecres.wholphin.services.tvprovider

import android.content.ContentProvider
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.annotation.VisibleForTesting
import com.github.damontecres.wholphin.BuildConfig
import com.github.damontecres.wholphin.data.JellyfinServerDao
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import timber.log.Timber
import java.io.FileNotFoundException
import java.io.IOException

/**
 * Loads artwork for the TV launcher, so it is open to other apps: see [isAllowedImageUrl] for what they can ask for
 */
class ImageProvider : ContentProvider() {
    override fun onCreate() = true

    override fun getType(uri: Uri) = null

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ) = null

    override fun insert(
        uri: Uri,
        values: ContentValues?,
    ) = null

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ) = 0

    override fun delete(
        uri: Uri,
        selection: String?,
        selectionArgs: Array<out String>?,
    ) = 0

    /** Gives a provider, which can't be injected and may be called before anything else runs, the saved servers */
    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface ImageProviderEntryPoint {
        fun serverDao(): JellyfinServerDao
    }

    // Redirects are followed by fetchImage, which checks where they lead
    @VisibleForTesting
    internal var client: Call.Factory =
        OkHttpClient
            .Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .build()

    /**
     * Get the address to load, or throw if it isn't an image of a server saved on this device
     */
    private fun requireAllowedSource(uri: Uri): HttpUrl {
        val src = uri.getQueryParameter("src") ?: throw FileNotFoundException("No image given")
        val serverUrls =
            try {
                EntryPointAccessors
                    .fromApplication<ImageProviderEntryPoint>(requireNotNull(context))
                    .serverDao()
                    .getServerUrls()
            } catch (ex: Exception) {
                Timber.w(ex, "Could not read the saved servers")
                emptyList()
            }
        if (!isAllowedImageUrl(src, serverUrls)) throw FileNotFoundException("Not an image of a saved server")
        return src.toHttpUrl()
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun openFile(
        uri: Uri,
        mode: String,
    ): ParcelFileDescriptor? {
        val src = requireAllowedSource(uri)
        val (read, write) = ParcelFileDescriptor.createReliablePipe()

        scope.launch {
            try {
                val image = fetchImage(client, src)
                val bitmap =
                    BitmapFactory.decodeByteArray(image, 0, image.size)
                        ?: throw IOException("Undecodable image")
                ParcelFileDescriptor.AutoCloseOutputStream(write).use { out ->
                    bitmap.compress(webpFormat, COMPRESSION_QUALITY, out)
                }
                bitmap.recycle()
            } catch (e: Throwable) {
                // Throwable on purpose: also catches OutOfMemoryError
                runCatching { write.closeWithError(e.message) }
            }
        }
        return read
    }

    @Suppress("DEPRECATION")
    private val webpFormat =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Bitmap.CompressFormat.WEBP_LOSSY
        } else {
            Bitmap.CompressFormat.WEBP
        }

    companion object {
        private const val COMPRESSION_QUALITY = 95

        /**
         * Get a [Uri] that uses the [ImageProvider] to load an image. The input should be a valid
         * Jellyfin image URL created using the SDK.
         */
        fun getImageUri(src: String): Uri =
            Uri
                .Builder()
                .scheme("content")
                .authority("${BuildConfig.APPLICATION_ID}.services.tvprovider.ImageProvider")
                .appendQueryParameter("src", src)
                .appendQueryParameter("v", BuildConfig.VERSION_NAME)
                .build()
    }
}
