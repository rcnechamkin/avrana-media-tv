package com.github.damontecres.wholphin.services

import android.content.Context
import android.os.Process
import android.system.Os
import com.github.damontecres.wholphin.util.WholphinDispatchers
import io.github.peerless2012.ass.Ass
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import kotlin.time.measureTime

/**
 * Avrana: lets libass remember which fonts the TV has.
 *
 * Without a place to keep that, it reads every font of the TV before each video with styled subtitles, even if they are
 * off. That took a Fire TV two to four seconds, during which the video couldn't start.
 */
object SubtitleFonts {
    /** Has to be done before libass looks for fonts */
    fun configure(context: Context) {
        try {
            val config = File(context.filesDir, "fonts.conf")
            val content = fontConfig(cacheDir(context))
            if (!config.exists() || config.readText() != content) config.writeText(content)
            Os.setenv("FONTCONFIG_FILE", config.path, true)
        } catch (ex: Exception) {
            // Then it is just slower
            Timber.w(ex, "Could not configure the subtitle fonts")
        }
    }

    /** Look for the fonts now if that wasn't done yet, so that the first video doesn't have to wait for it either */
    suspend fun prepare(context: Context) =
        withContext(WholphinDispatchers.IO) {
            if (!cacheDir(context).list().isNullOrEmpty()) return@withContext
            configure(context)
            val thread = Process.myTid()
            val priority = Process.getThreadPriority(thread)
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            try {
                val time =
                    measureTime {
                        val ass = Ass()
                        ass.createRender().release()
                        ass.release()
                    }
                Timber.i("Found the subtitle fonts in %s ms", time.inWholeMilliseconds)
            } finally {
                Process.setThreadPriority(thread, priority)
            }
        }

    private fun cacheDir(context: Context) = File(context.cacheDir, "fontconfig")
}

/** The same folders as libass uses by itself on Android, but with somewhere to write */
internal fun fontConfig(cacheDir: File): String =
    """
    <?xml version="1.0"?>
    <!DOCTYPE fontconfig SYSTEM "fonts.dtd">
    <fontconfig>
      <dir>/system/fonts</dir>
      <dir>/product/fonts</dir>
      <cachedir>${cacheDir.path.replace("&", "&amp;").replace("<", "&lt;")}</cachedir>
    </fontconfig>
    """.trimIndent()
