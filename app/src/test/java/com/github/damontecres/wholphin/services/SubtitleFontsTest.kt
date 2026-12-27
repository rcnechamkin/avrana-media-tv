package com.github.damontecres.wholphin.services

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class SubtitleFontsTest {
    @Test
    fun `The config is valid xml that starts right away`() {
        val config = fontConfig(File("/data/a & b/cache/fontconfig"))
        assertTrue(config.startsWith("<?xml"))
        val builder = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        builder.setEntityResolver { _, _ -> org.xml.sax.InputSource("".reader()) }
        val root: Element = builder.parse(config.byteInputStream()).documentElement
        val cache = root.getElementsByTagName("cachedir").item(0).textContent
        assertEquals("/data/a & b/cache/fontconfig", cache.replace('\\', '/'))
        assertEquals(2, root.getElementsByTagName("dir").length)
    }
}
