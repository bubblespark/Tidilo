package me.bubblespark.tidilo.data

import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import me.bubblespark.tidilo.parser.OpmlFormatException
import me.bubblespark.tidilo.parser.OpmlParser
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

/** The OPML DOCTYPE refusal on Android's own SAX parser, which the JVM tests do not reach. */
class OpmlParserDeviceTest {
    @Test fun doctypeInUtf16WithoutBom_isRejectedWithoutOpeningEntities() {
        val dir = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val missing = File(dir, "opml-entity-${System.nanoTime()}.txt")
        val xml = """<?xml version="1.0" encoding="UTF-16"?><!DOCTYPE opml [<!ENTITY x SYSTEM "${missing.toURI()}">]>
            <opml version="2.0"><head><title>&x;</title></head><body><outline xmlUrl="https://example.com/a"/></body></opml>"""
        listOf(Charsets.UTF_16LE, Charsets.UTF_16BE, Charsets.UTF_8).forEach { charset ->
            try {
                OpmlParser.parse(xml.toByteArray(charset).inputStream())
                fail("Expected NOT_OPML for $charset")
            } catch (e: OpmlFormatException) {
                assertEquals(OpmlFormatException.Reason.NOT_OPML, e.reason)
            }
        }
    }
}
