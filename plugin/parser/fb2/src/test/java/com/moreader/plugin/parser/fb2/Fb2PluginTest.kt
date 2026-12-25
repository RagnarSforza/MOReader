package com.moreader.plugin.parser.fb2

import com.moreader.core.PluginHost
import com.moreader.core.ReaderErrorCode
import com.moreader.core.ReaderException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class Fb2PluginTest {

    private val fakeCoverBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())

    private fun sampleFb2Xml(): String {
        val coverB64 = Base64.getEncoder().encodeToString(fakeCoverBytes)
        return """
            <?xml version="1.0" encoding="utf-8"?>
            <FictionBook xmlns="http://www.gribuser.ru/xml/fictionbook/2.0" xmlns:l="http://www.w3.org/1999/xlink">
              <description>
                <title-info>
                  <genre>sf_fantasy</genre>
                  <genre>litrpg</genre>
                  <author>
                    <first-name>Иван</first-name>
                    <last-name>Петров</last-name>
                  </author>
                  <book-title>Хроники Теста</book-title>
                  <date value="2023-05-01">2023</date>
                  <coverpage><image l:href="#cover.jpg"/></coverpage>
                  <lang>ru</lang>
                  <sequence name="Тестовая серия" number="3"/>
                </title-info>
                <publish-info>
                  <year>2024</year>
                </publish-info>
              </description>
              <body>
                <section>
                  <title><p>Глава первая</p></title>
                  <p>Привет, мир!</p>
                </section>
                <section>
                  <title><p>Глава вторая</p></title>
                  <p>Продолжение текста.</p>
                </section>
              </body>
              <body name="notes">
                <section><p>Примечание, которое не должно попасть в основные главы</p></section>
              </body>
              <binary id="cover.jpg" content-type="image/jpeg">$coverB64</binary>
            </FictionBook>
        """.trimIndent()
    }

    @Test
    fun `parses plain fb2 metadata, series, genres, published year, cover, and chapters`() = runTest {
        val plugin = Fb2Plugin()
        val host = PluginHost()
        host.loadPlugin(plugin)
        assertEquals(plugin, host.getParserForFile("book.fb2"))
        assertEquals(plugin, host.getParserForFile("book.fb2.zip"))

        val doc = plugin.parse(sampleFb2Xml().toByteArray(Charsets.UTF_8))

        assertEquals("Хроники Теста", doc.title)
        assertEquals(listOf("Иван Петров"), doc.rawAuthors)
        assertEquals("ru", doc.language)
        assertEquals("Тестовая серия", doc.series)
        assertEquals("3", doc.seriesIndex)
        assertEquals(listOf("sf_fantasy", "litrpg"), doc.genres)
        assertEquals("2024", doc.publishedDate)
        assertEquals("cover.jpg", doc.coverId)
        assertNotNull(doc.resources["cover.jpg"])
        assertTrue(doc.resources["cover.jpg"]!!.bytes.contentEquals(fakeCoverBytes))

        // 1 cover chapter + 2 body sections (notes body excluded)
        assertEquals(3, doc.chapters.size)
        assertEquals("cover.xhtml", doc.chapters[0].id)
        assertEquals("Глава первая", doc.chapters[1].title)
        assertTrue(doc.chapters[1].htmlBody.contains("Привет, мир!"))
        assertEquals("Глава вторая", doc.chapters[2].title)
    }

    @Test
    fun `parses fb2 inside zip archive`() = runTest {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("book.fb2"))
            zos.write(sampleFb2Xml().toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }

        val doc = Fb2Plugin().parse(baos.toByteArray())
        assertEquals("Хроники Теста", doc.title)
        assertEquals("Тестовая серия", doc.series)
        assertEquals("3", doc.seriesIndex)
    }

    @Test
    fun `throws ReaderException FB2_EMPTY_ARCHIVE for empty zip`() = runTest {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { /* empty zip */ }

        val ex = try {
            Fb2Plugin().parse(baos.toByteArray())
            null
        } catch (e: ReaderException) {
            e
        }

        assertNotNull(ex)
        assertEquals(ReaderErrorCode.FB2_EMPTY_ARCHIVE, ex!!.code)
    }
}
