package com.github.damontecres.wholphin.services

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class UpdateInstallerTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun apk(vararg files: Pair<String, ByteArray>): File =
        folder.newFile().also { file ->
            ZipOutputStream(file.outputStream()).use { zip ->
                files.forEach { (name, content) ->
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(content)
                }
            }
        }

    private val profile = "pro\u0000010\u0000the profile".toByteArray()

    @Test
    fun `The profile in the apk ends up next to it`() {
        val found = readStartupProfile(apk("classes.dex" to byteArrayOf(1), "assets/dexopt/baseline.prof" to profile))
        val metadata = folder.newFile()
        writeDexMetadata(found!!, metadata.outputStream())
        ZipFile(metadata).use { zip ->
            assertEquals(listOf("primary.prof"), zip.entries().toList().map { it.name })
            assertArrayEquals(profile, zip.getInputStream(zip.getEntry("primary.prof")).readBytes())
        }
    }

    @Test
    fun `An apk without a profile this Android reads is installed the usual way`() {
        assertNull(readStartupProfile(apk("classes.dex" to byteArrayOf(1))))
        assertNull(readStartupProfile(apk("assets/dexopt/baseline.prof" to ByteArray(0))))
        assertNull(readStartupProfile(apk("assets/dexopt/baseline.prof" to "pro\u0000015\u0000newer".toByteArray())))
    }
}
