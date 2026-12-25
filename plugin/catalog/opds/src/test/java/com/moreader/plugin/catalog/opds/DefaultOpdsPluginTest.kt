package com.moreader.plugin.catalog.opds

import com.moreader.core.PluginHost
import com.moreader.core.ReaderErrorCode
import com.moreader.core.ReaderException
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetSocketAddress

class DefaultOpdsPluginTest {

    private lateinit var server: HttpServer
    private lateinit var baseUrl: String
    private val plugin = DefaultOpdsPlugin()

    @Before
    fun setUp() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.start()
        baseUrl = "http://127.0.0.1:${server.address.port}"
    }

    @After
    fun tearDown() {
        server.stop(0)
    }

    @Test
    fun `registers as CatalogPlugin and NavigablePlugin in PluginHost`() {
        val host = PluginHost()
        host.loadPlugin(plugin)

        assertEquals(plugin, host.getNavigablePlugin("opds"))
        assertEquals("menu_opds", plugin.menuTitleKey)
        assertTrue(host.getCatalogPlugins().contains(plugin))
    }

    @Test
    fun `parses navigation feed and book entries with covers, related links, and null navHref for books`() = runTest {
        val xml = """
            <?xml version="1.0" encoding="utf-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom" xmlns:dc="http://purl.org/dc/terms/">
              <title>Flibusta Test</title>
              <link href="/opds/page/2" rel="next" type="application/atom+xml"/>
              <entry>
                <id>folder-1</id>
                <title>По авторам</title>
                <link href="/opds/authors" type="application/atom+xml;profile=opds-catalog"/>
              </entry>
              <entry>
                <id>book-42</id>
                <title>Кодекс Охотника #1</title>
                <author><name>Винокуров Юрий</name></author>
                <link href="/opds/author/1" rel="related" type="application/atom+xml" title="Все книги автора Винокуров Юрий"/>
                <link href="/opds/sequencebooks/99" rel="related" type="application/atom+xml" title="Все книги серии &quot;Кодекс Охотника&quot;"/>
                <category term="Попаданцы" label="Попаданцы"/>
                <dc:language>ru</dc:language>
                <dc:issued>2024</dc:issued>
                <content type="text/html">&lt;p&gt;Аннотация книги&lt;/p&gt;</content>
                <link href="/cover/42.png" rel="http://opds-spec.org/image" type="image/png"/>
                <link href="/thumb/42.png" rel="http://opds-spec.org/thumbnail" type="image/png"/>
                <link href="/b/42/fb2" rel="http://opds-spec.org/acquisition/open-access" type="application/fb2+zip"/>
                <link href="/b/42/epub" rel="http://opds-spec.org/acquisition/open-access" type="application/epub+zip"/>
              </entry>
            </feed>
        """.trimIndent()

        server.createContext("/opds") { ex ->
            val bytes = xml.toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/atom+xml; charset=utf-8")
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }

        val feed = plugin.fetchFeed("$baseUrl/opds")

        assertEquals("Flibusta Test", feed.title)
        assertEquals("$baseUrl/opds/page/2", feed.nextPageUrl)
        assertEquals(2, feed.entries.size)

        val folder = feed.entries[0]
        assertEquals("$baseUrl/opds/authors", folder.navHref)
        assertTrue(folder.acquisitionLinks.isEmpty())

        val book = feed.entries[1]
        assertEquals("book-42", book.id)
        assertEquals("Кодекс Охотника #1", book.title)
        assertEquals(listOf("Винокуров Юрий"), book.authors)
        assertEquals(listOf("Попаданцы"), book.categories)
        assertEquals("ru", book.language)
        assertEquals("2024", book.issued)
        assertNull("Book must not have navHref set from related links", book.navHref)
        assertEquals("$baseUrl/cover/42.png", book.coverUrl)
        assertEquals("$baseUrl/thumb/42.png", book.thumbnailUrl)
        assertEquals(2, book.relatedLinks.size)
        assertEquals("Все книги автора Винокуров Юрий", book.relatedLinks[0].title)
        assertEquals("$baseUrl/opds/sequencebooks/99", book.relatedLinks[1].href)
        assertEquals(2, book.acquisitionLinks.size)
    }

    @Test
    fun `HTTP 503 throws ReaderException HTTP_ERROR with code 503`() = runTest {
        server.createContext("/err503") { ex ->
            val msg = "Service Unavailable".toByteArray()
            ex.sendResponseHeaders(503, msg.size.toLong())
            ex.responseBody.use { it.write(msg) }
        }

        val ex = runCatching { plugin.fetchFeed("$baseUrl/err503") }.exceptionOrNull() as? ReaderException
        assertNotNull(ex)
        assertEquals(ReaderErrorCode.HTTP_ERROR, ex!!.code)
        assertEquals(listOf("503"), ex.args)
    }

    @Test
    fun `truncated XML prolog without root throws ReaderException INVALID_XML instead of NPE`() = runTest {
        server.createContext("/truncated") { ex ->
            val bytes = "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n".toByteArray(Charsets.UTF_8)
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }

        val ex = runCatching { plugin.fetchFeed("$baseUrl/truncated") }.exceptionOrNull() as? ReaderException
        assertNotNull(ex)
        assertEquals(ReaderErrorCode.INVALID_XML, ex!!.code)
    }

    @Test
    fun `empty response body throws ReaderException EMPTY_RESPONSE`() = runTest {
        server.createContext("/empty") { ex ->
            ex.sendResponseHeaders(200, -1)
            ex.close()
        }

        val ex = runCatching { plugin.fetchFeed("$baseUrl/empty") }.exceptionOrNull() as? ReaderException
        assertNotNull(ex)
        assertEquals(ReaderErrorCode.EMPTY_RESPONSE, ex!!.code)
    }

    @Test
    fun `downloadBook follows 302 redirect and returns exact bytes`() = runTest {
        val payload = "BOOK-BINARY-PAYLOAD".toByteArray(Charsets.UTF_8)
        server.createContext("/dl/redirect") { ex ->
            ex.responseHeaders.add("Location", "/dl/final")
            ex.sendResponseHeaders(302, -1)
            ex.close()
        }
        server.createContext("/dl/final") { ex ->
            ex.sendResponseHeaders(200, payload.size.toLong())
            ex.responseBody.use { it.write(payload) }
        }

        val bytes = plugin.downloadBook("$baseUrl/dl/redirect")
        assertArrayEquals(payload, bytes)
    }
}
