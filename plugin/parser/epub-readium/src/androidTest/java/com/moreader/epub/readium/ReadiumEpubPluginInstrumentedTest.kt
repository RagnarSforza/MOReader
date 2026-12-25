package com.moreader.epub.readium

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.moreader.core.ReaderErrorCode
import com.moreader.core.ReaderException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(AndroidJUnit4::class)
class ReadiumEpubPluginInstrumentedTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun buildMinimalEpubBytes(): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            // 1. Uncompressed mimetype must be first entry per EPUB spec
            val mimetypeBytes = "application/epub+zip".toByteArray(Charsets.US_ASCII)
            val mimetypeEntry = ZipEntry("mimetype").apply {
                method = ZipEntry.STORED
                size = mimetypeBytes.size.toLong()
                compressedSize = mimetypeBytes.size.toLong()
                crc = CRC32().apply { update(mimetypeBytes) }.value
            }
            zos.putNextEntry(mimetypeEntry)
            zos.write(mimetypeBytes)
            zos.closeEntry()

            fun addTextEntry(path: String, content: String) {
                zos.putNextEntry(ZipEntry(path))
                zos.write(content.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }

            addTextEntry(
                "META-INF/container.xml",
                """
                <?xml version="1.0" encoding="UTF-8"?>
                <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                  <rootfiles>
                    <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
                  </rootfiles>
                </container>
                """.trimIndent()
            )

            addTextEntry(
                "OEBPS/content.opf",
                """
                <?xml version="1.0" encoding="UTF-8"?>
                <package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="uid">
                  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                    <dc:identifier id="uid">urn:uuid:12345678-1234-1234-1234-1234567890ab</dc:identifier>
                    <dc:title>Test EPUB Novel</dc:title>
                    <dc:creator>Ada Lovelace</dc:creator>
                    <dc:language>en</dc:language>
                    <dc:subject>Sci-Fi</dc:subject>
                    <dc:date>2024-05-01</dc:date>
                    <meta property="dcterms:modified">2024-05-01T00:00:00Z</meta>
                    <meta property="belongs-to-collection" id="c1">Chronicles</meta>
                    <meta refines="#c1" property="collection-type">series</meta>
                    <meta refines="#c1" property="group-position">2</meta>
                  </metadata>
                  <manifest>
                    <item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
                    <item id="ch1" href="ch1.xhtml" media-type="application/xhtml+xml"/>
                    <item id="cover-img" href="images/cover.png" media-type="image/png" properties="cover-image"/>
                  </manifest>
                  <spine>
                    <itemref idref="ch1"/>
                  </spine>
                </package>
                """.trimIndent()
            )

            addTextEntry(
                "OEBPS/nav.xhtml",
                """
                <?xml version="1.0" encoding="UTF-8"?>
                <html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops">
                  <head><title>TOC</title></head>
                  <body>
                    <nav epub:type="toc">
                      <ol><li><a href="ch1.xhtml">Chapter One</a></li></ol>
                    </nav>
                  </body>
                </html>
                """.trimIndent()
            )

            addTextEntry(
                "OEBPS/ch1.xhtml",
                """
                <?xml version="1.0" encoding="UTF-8"?>
                <html xmlns="http://www.w3.org/1999/xhtml">
                  <head><title>Chapter One</title></head>
                  <body><h1>Chapter One</h1><p>Hello from Readium EPUB test!</p></body>
                </html>
                """.trimIndent()
            )

            // Minimal valid 1x1 transparent PNG
            val png1x1 = byteArrayOf(
                0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
                0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
                0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01,
                0x08, 0x06, 0x00, 0x00, 0x00, 0x1F, 0x15, 0xC4.toByte(),
                0x89.toByte(), 0x00, 0x00, 0x00, 0x0A, 0x49, 0x44, 0x41,
                0x54, 0x78, 0x9C.toByte(), 0x63, 0x00, 0x01, 0x00, 0x00,
                0x05, 0x00, 0x01, 0x0D, 0x0A, 0x2D, 0xB4.toByte(),
                0x00, 0x00, 0x00, 0x00, 0x49, 0x45, 0x4E, 0x44,
                0xAE.toByte(), 0x42, 0x60, 0x82.toByte()
            )
            zos.putNextEntry(ZipEntry("OEBPS/images/cover.png"))
            zos.write(png1x1)
            zos.closeEntry()
        }
        return out.toByteArray()
    }

    @Test
    fun parseExtractsMetadataChaptersCoverAndResources() = runBlocking {
        val plugin = ReadiumEpubPlugin(context)
        assertTrue(plugin.canParse("epub"))
        assertTrue(plugin.canParse("EPUB"))

        val doc = plugin.parse(buildMinimalEpubBytes())

        assertEquals("Test EPUB Novel", doc.title)
        assertEquals(listOf("Ada Lovelace"), doc.rawAuthors)
        assertEquals("en", doc.language)
        assertEquals("Chronicles", doc.series)
        assertEquals("2", doc.seriesIndex)
        assertTrue(doc.genres.contains("Sci-Fi"))
        assertEquals("2024-05-01", doc.publishedDate)

        assertEquals(1, doc.chapters.size)
        assertTrue(doc.chapters.first().htmlBody.contains("Hello from Readium EPUB test!"))
        assertNotNull(doc.coverId)
        assertTrue(doc.resources.containsKey(doc.coverId))
        assertTrue(doc.resources[doc.coverId]!!.bytes.isNotEmpty())
    }

    @Test
    fun parseRejectsCorruptedBytesWithReaderException() = runBlocking {
        val plugin = ReadiumEpubPlugin(context)
        try {
            plugin.parse("not a valid epub archive".toByteArray())
            fail("Expected ReaderException for invalid EPUB")
        } catch (e: ReaderException) {
            assertTrue(
                e.code == ReaderErrorCode.EPUB_OPEN_FAILED ||
                    e.code == ReaderErrorCode.EPUB_PARSE_FAILED
            )
        }
    }
}
