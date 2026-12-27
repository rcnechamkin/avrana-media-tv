package com.github.damontecres.wholphin.services

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.core.content.IntentCompat
import timber.log.Timber
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

private const val PROFILE_IN_APK = "assets/dexopt/baseline.prof"

/** Android 9 to 11 read this version of profiles, which is also the one in apks */
private val PROFILE_HEADER = "pro\u0000010\u0000".toByteArray()

/**
 * Avrana: installs an update along with its startup profile.
 *
 * With the profile, Android prepares the app while installing it. Otherwise it only does that some night later, and
 * until then the app starts two to three times slower.
 */
object UpdateInstaller {
    /** Newer versions of Android need the profile converted. With this, the app closes without offering to open it again. */
    val isSupported = Build.VERSION.SDK_INT in Build.VERSION_CODES.P..Build.VERSION_CODES.R

    /**
     * @param apk the verified download
     * @return false if this device can't do this, so the apk has to be installed the usual way
     */
    fun install(
        context: Context,
        apk: Uri,
    ): Boolean {
        if (!isSupported) return false
        val copy = File(context.cacheDir, "update.apk")
        val installer = context.packageManager.packageInstaller
        var sessionId: Int? = null
        try {
            context.contentResolver.openInputStream(apk)!!.use { input -> copy.outputStream().use(input::copyTo) }
            val profile = readStartupProfile(copy) ?: return false
            // Left behind if the user didn't answer or allow it the last time
            installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            params.setAppPackageName(context.packageName)
            params.setSize(copy.length())
            val id = installer.createSession(params)
            sessionId = id
            installer.openSession(id).use { session ->
                copy.inputStream().use { session.write("base.apk", copy.length(), it) }
                val metadata = File(context.cacheDir, "update.dm")
                try {
                    metadata.outputStream().use { writeDexMetadata(profile, it) }
                    metadata.inputStream().use { session.write("base.dm", metadata.length(), it) }
                } finally {
                    metadata.delete()
                }
                val status = Intent(context, UpdateStatusActivity::class.java).setData(apk)
                session.commit(
                    PendingIntent
                        .getActivity(context, id, status, PendingIntent.FLAG_UPDATE_CURRENT)
                        .intentSender,
                )
            }
            return true
        } catch (ex: Exception) {
            Timber.w(ex, "Could not install the update with its profile")
            sessionId?.let { runCatching { installer.abandonSession(it) } }
            return false
        } finally {
            copy.delete()
        }
    }

    private fun PackageInstaller.Session.write(
        name: String,
        length: Long,
        input: InputStream,
    ) = openWrite(name, 0, length).use { output ->
        input.copyTo(output)
        fsync(output)
    }

    /** The usual way, which every device has */
    fun installWithoutProfile(
        context: Context,
        apk: Uri,
    ) {
        val intent = Intent(Intent.ACTION_INSTALL_PACKAGE)
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        intent.data = apk
        context.startActivity(intent)
    }
}

/**
 * @return null if the apk has none that Android 9 to 11 can read
 */
fun readStartupProfile(apk: File): ByteArray? =
    ZipFile(apk).use { zip ->
        zip
            .getEntry(PROFILE_IN_APK)
            ?.let { entry -> zip.getInputStream(entry).use { it.readBytes() } }
            ?.takeIf { it.size > PROFILE_HEADER.size && it.copyOf(PROFILE_HEADER.size).contentEquals(PROFILE_HEADER) }
    }

/** The file next to an apk that tells Android how to prepare it */
fun writeDexMetadata(
    profile: ByteArray,
    output: OutputStream,
) = ZipOutputStream(output).use {
    it.putNextEntry(ZipEntry("primary.prof"))
    it.write(profile)
    it.closeEntry()
}

/**
 * Avrana: an invisible page that Android tells how the installation by [UpdateInstaller] goes
 */
class UpdateStatusActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        Timber.i("Update status %s: %s", status, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
        try {
            when (status) {
                PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                    startActivity(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java))
                }

                // This is the new version already, which Android doesn't let come to the front by itself
                PackageInstaller.STATUS_SUCCESS -> {}

                // The user said no
                PackageInstaller.STATUS_FAILURE_ABORTED -> {}

                else -> {
                    intent.data?.let { UpdateInstaller.installWithoutProfile(this, it) }
                }
            }
        } catch (ex: Exception) {
            Timber.e(ex, "Could not continue the update")
        }
        finish()
    }
}
