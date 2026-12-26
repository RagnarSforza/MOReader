package com.moreader.plugin.catalog.opds

import com.moreader.core.OpdsProxyType
import com.moreader.core.OpdsSearchLink
import com.moreader.core.OpdsSearchTemplate
import com.moreader.core.PluginHost
import com.moreader.core.ReaderErrorCode
import com.moreader.core.ReaderException
import com.moreader.core.TorProxySettings
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.zip.GZIPOutputStream
import kotlin.concurrent.thread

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

    @Test
    fun `extracts Flibusta dual search links and deduplicates identical OpenSearch template`() = runTest {
        val opdsXml = """
            <?xml version="1.0" encoding="utf-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom">
              <title>Flibusta catalog</title>
              <link href="/opds-opensearch.xml" rel="search" type="application/opensearchdescription+xml" />
              <link href="/opds/search?searchTerm={searchTerms}" rel="search" type="application/atom+xml" />
            </feed>
        """.trimIndent()
        val osdXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <OpenSearchDescription xmlns="http://a9.com/-/spec/opensearch/1.1/">
              <ShortName>Flibusta</ShortName>
              <Description>Search on Flibusta</Description>
              <Url type="application/atom+xml" template="$baseUrl/opds/search?searchTerm={searchTerms}"/>
              <Url type="text/html" template="$baseUrl/booksearch?ask={searchTerms}"/>
            </OpenSearchDescription>
        """.trimIndent()

        server.createContext("/flibusta/opds") { ex ->
            val bytes = opdsXml.toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/atom+xml; charset=utf-8")
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        server.createContext("/opds-opensearch.xml") { ex ->
            val bytes = osdXml.toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/opensearchdescription+xml; charset=utf-8")
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }

        val feed = plugin.fetchFeed("$baseUrl/flibusta/opds")
        assertEquals(2, feed.searchLinks.size)
        assertTrue(feed.searchLinks[0].isOpenSearchDescription)
        assertEquals("$baseUrl/opds-opensearch.xml", feed.searchLinks[0].href)
        assertFalse(feed.searchLinks[1].isOpenSearchDescription)
        assertEquals("$baseUrl/opds/search?searchTerm={searchTerms}", feed.searchLinks[1].href)

        val resolved = plugin.resolveSearchLinks(feed.searchLinks)
        assertEquals(1, resolved.size)
        assertEquals("Flibusta", resolved[0].title)
        assertEquals(
            "$baseUrl/opds/search?searchTerm=%D0%B2%D0%BE%D0%B9%D0%BD%D0%B0%20%D0%B8%20%D0%BC%D0%B8%D1%80",
            plugin.buildSearchUrl(resolved[0], "война и мир")
        )
    }

    @Test
    fun `preserves multiple distinct search endpoints from feed and OpenSearch XML`() = runTest {
        val osdXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <OpenSearchDescription xmlns="http://a9.com/-/spec/opensearch/1.1/">
              <ShortName>Catalog Search</ShortName>
              <Url type="application/atom+xml" title="Books" template="/opds/search?searchType=books&amp;searchTerm={searchTerms}"/>
              <Url type="application/atom+xml" title="Authors" template="/opds/search?searchType=authors&amp;searchTerm={searchTerms}"/>
            </OpenSearchDescription>
        """.trimIndent()
        server.createContext("/multi-osd.xml") { ex ->
            val bytes = osdXml.toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/opensearchdescription+xml")
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }

        val resolved = plugin.resolveSearchLinks(
            listOf(
                OpdsSearchLink(
                    href = "$baseUrl/multi-osd.xml",
                    type = "application/opensearchdescription+xml",
                    isOpenSearchDescription = true
                )
            )
        )
        assertEquals(2, resolved.size)
        assertEquals("Books", resolved[0].title)
        assertEquals("Authors", resolved[1].title)
        assertEquals("$baseUrl/opds/search?searchType=books&searchTerm=dune", plugin.buildSearchUrl(resolved[0], "dune"))
        assertEquals("$baseUrl/opds/search?searchType=authors&searchTerm=herbert", plugin.buildSearchUrl(resolved[1], "herbert"))
    }

    @Test
    fun `falls back to direct search link if OpenSearch XML returns 503`() = runTest {
        server.createContext("/broken-osd.xml") { ex ->
            val msg = "Down".toByteArray()
            ex.sendResponseHeaders(503, msg.size.toLong())
            ex.responseBody.use { it.write(msg) }
        }

        val resolved = plugin.resolveSearchLinks(
            listOf(
                OpdsSearchLink(
                    href = "$baseUrl/broken-osd.xml",
                    type = "application/opensearchdescription+xml",
                    isOpenSearchDescription = true
                ),
                OpdsSearchLink(
                    href = "$baseUrl/opds/search?searchTerm={searchTerms}",
                    type = "application/atom+xml",
                    isOpenSearchDescription = false,
                    isTemplated = true
                )
            )
        )
        assertEquals(1, resolved.size)
        assertEquals("$baseUrl/opds/search?searchTerm=test", plugin.buildSearchUrl(resolved[0], "test"))
    }

    @Test
    fun `parses OPDS 2_0 JSON feed with groups, search template, pagination, and publications`() = runTest {
        val opds2Json = """
            {
              "metadata": {
                "title": "Project Gutenberg"
              },
              "links": [
                {"rel": "self", "href": "/opds/", "type": "application/opds+json"},
                {"rel": "next", "href": "/opds/?page=2", "type": "application/opds+json"},
                {"rel": "search", "href": "/opds/search{?query}", "type": "application/opds+json", "templated": true}
              ],
              "groups": [
                {
                  "metadata": {"title": "Navigation", "numberOfItems": 2},
                  "navigation": [
                    {"href": "/opds/bookshelves/", "title": "Bookshelves", "type": "application/opds+json", "rel": "subsection"}
                  ]
                },
                {
                  "metadata": {"title": "Recently Added", "numberOfItems": 78878},
                  "links": [
                    {"rel": "self", "href": "/opds/search?sort=release_date", "type": "application/opds+json"}
                  ],
                  "publications": [
                    {
                      "metadata": {
                        "@type": "http://schema.org/Book",
                        "identifier": "https://www.gutenberg.org/ebooks/78478",
                        "title": "The Last of the Mohicans",
                        "language": "en",
                        "published": "2026-01-15T00:00:00Z",
                        "description": "Classic frontier novel",
                        "author": {"name": "Cooper, James Fenimore"},
                        "subject": [{"name": "Historical fiction"}],
                        "belongsTo": {"series": {"name": "Leatherstocking Tales", "position": 2}}
                      },
                      "links": [
                        {"rel": "self", "href": "/opds/books/78478", "type": "application/opds-publication+json"},
                        {"rel": "http://opds-spec.org/acquisition/open-access", "href": "/ebooks/78478.epub3.images", "type": "application/epub+zip", "title": "EPUB3"}
                      ],
                      "images": [
                        {"href": "/cache/epub/78478/pg78478.cover.medium.jpg", "type": "image/jpeg", "rel": "http://opds-spec.org/image"},
                        {"href": "/cache/epub/78478/pg78478.cover.small.jpg", "type": "image/jpeg", "rel": "http://opds-spec.org/image/thumbnail"}
                      ]
                    }
                  ]
                }
              ]
            }
        """.trimIndent()

        server.createContext("/opds2/") { ex ->
            val bytes = opds2Json.toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/opds+json; charset=utf-8")
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }

        val feed = plugin.fetchFeed("$baseUrl/opds2/")
        assertEquals("Project Gutenberg", feed.title)
        assertEquals("$baseUrl/opds/?page=2", feed.nextPageUrl)
        assertEquals(1, feed.searchLinks.size)
        assertTrue(feed.searchLinks[0].isTemplated)
        assertEquals("$baseUrl/opds/search?query=sherlock%20holmes", plugin.buildSearchUrl(feed.searchLinks[0], "sherlock holmes"))

        assertEquals(2, feed.entries.size)
        val nav = feed.entries[0]
        assertEquals("Navigation", nav.groupTitle)
        assertEquals("Bookshelves", nav.title)
        assertEquals("$baseUrl/opds/bookshelves/", nav.navHref)

        val pub = feed.entries[1]
        assertEquals("Recently Added", pub.groupTitle)
        assertEquals("$baseUrl/opds/search?sort=release_date", pub.groupHref)
        assertEquals("The Last of the Mohicans", pub.title)
        assertEquals(listOf("Cooper, James Fenimore"), pub.authors)
        assertEquals(listOf("Historical fiction"), pub.categories)
        assertEquals("en", pub.language)
        assertEquals("2026-01-15", pub.issued)
        assertEquals("Leatherstocking Tales", pub.seriesName)
        assertEquals("2", pub.seriesIndex)
        assertNull(pub.navHref)
        assertEquals(1, pub.acquisitionLinks.size)
        assertEquals("$baseUrl/ebooks/78478.epub3.images", pub.acquisitionLinks[0].href)
        assertEquals("$baseUrl/cache/epub/78478/pg78478.cover.medium.jpg", pub.coverUrl)
        assertEquals("$baseUrl/cache/epub/78478/pg78478.cover.small.jpg", pub.thumbnailUrl)
    }

    @Test
    fun `OpdsSearchTemplate expands OpenSearch, optional params, and RFC 6570 templates`() {
        assertEquals(
            "https://example.org/opds/search?searchTerm=space%20opera",
            OpdsSearchTemplate.expand("https://example.org/opds/search?searchTerm={searchTerms}", "space opera")
        )
        assertEquals(
            "https://www.gutenberg.org/opds/search?query=dracula",
            OpdsSearchTemplate.expand("https://www.gutenberg.org/opds/search{?query}", "dracula")
        )
        assertEquals(
            "https://example.org/search?lang=en&query=dune",
            OpdsSearchTemplate.expand("https://example.org/search?lang=en{&query,author}", "dune")
        )
        assertEquals(
            "https://theanarchistlibrary.org/opds/search?query=kropotkin",
            OpdsSearchTemplate.expand("https://theanarchistlibrary.org/opds/search?query={searchTerms}&page={startPage?}", "kropotkin")
        )
    }

    @Test
    fun `upgrades same-host http links from HTTPS OpenSearch XML and infers searchType labels`() {
        val osdXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <OpenSearchDescription xmlns="http://a9.com/-/spec/opensearch/1.1/">
              <ShortName>Flibusta</ShortName>
              <Url type="application/atom+xml" template="http://flibusta.is/opds/search?searchType=books&amp;searchTerm={searchTerms}"/>
              <Url type="application/atom+xml" template="http://flibusta.is/opds/search?searchType=authors&amp;searchTerm={searchTerms}"/>
            </OpenSearchDescription>
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val templates = plugin.parseOpenSearchDescriptionXml(
            bodyBytes = osdXml,
            osdUrl = "https://flibusta.is/opds-opensearch.xml"
        )

        assertEquals(2, templates.size)
        assertEquals(
            "https://flibusta.is/opds/search?searchType=books&searchTerm={searchTerms}",
            templates[0].href
        )
        assertEquals("Flibusta (books)", templates[0].title)
        assertEquals(
            "https://flibusta.is/opds/search?searchType=authors&searchTerm={searchTerms}",
            templates[1].href
        )
        assertEquals("Flibusta (authors)", templates[1].title)

        // Different host must NOT be blindly upgraded
        assertEquals(
            "http://other-host.local/file.fb2",
            plugin.resolveUrl("https://flibusta.is/opds", "http://other-host.local/file.fb2")
        )

        // Same-host redirect from HTTPS to HTTP keeps HTTPS when target path differs, and avoids self-loop
        assertEquals(
            "https://flibusta.is/opds/search?searchTerm=dune",
            plugin.resolveRedirectUrl("https://flibusta.is/opds/old", "http://flibusta.is/opds/search?searchTerm=dune")
        )
        assertEquals(
            "http://flibusta.is/opds/same",
            plugin.resolveRedirectUrl("https://flibusta.is/opds/same", "http://flibusta.is/opds/same")
        )
    }

    @Test
    fun `fetches onion OPDS feed and downloads book over SOCKS5 using remote DNS without local lookup`() = runTest {
        val onionHost = "flibustatest56charsnotindnsatall1234567890abcdef.onion"
        val feedXml = """
            <?xml version="1.0" encoding="utf-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom">
              <title>Onion Library</title>
              <entry>
                <id>onion-1</id>
                <title>Secret Book</title>
                <link href="/b/1/fb2" rel="http://opds-spec.org/acquisition/open-access" type="application/fb2+zip"/>
              </entry>
            </feed>
        """.trimIndent()
        val bookPayload = "ONION-BOOK-BINARY-DATA-12345".toByteArray(Charsets.UTF_8)

        server.createContext("/opds") { ex ->
            val gzOut = ByteArrayOutputStream()
            GZIPOutputStream(gzOut).use { it.write(feedXml.toByteArray(Charsets.UTF_8)) }
            val gzBytes = gzOut.toByteArray()
            ex.responseHeaders.add("Content-Type", "application/atom+xml; charset=utf-8")
            ex.responseHeaders.add("Content-Encoding", "gzip")
            // length 0 triggers chunked transfer encoding in JDK HttpServer
            ex.sendResponseHeaders(200, 0)
            ex.responseBody.use { it.write(gzBytes) }
        }
        server.createContext("/b/1/fb2") { ex ->
            ex.sendResponseHeaders(200, bookPayload.size.toLong())
            ex.responseBody.use { it.write(bookPayload) }
        }

        val requestedHosts = CopyOnWriteArrayList<String>()
        val socksServer = ServerSocket(0)
        val backendPort = server.address.port
        val proxyThread = thread(isDaemon = true) {
            try {
                while (!socksServer.isClosed) {
                    val client = socksServer.accept()
                    thread(isDaemon = true) {
                        client.use { c ->
                            val inp = c.getInputStream()
                            val out = c.getOutputStream()
                            // Greeting: VER=5, NMETHODS, METHODS...
                            val ver = inp.read()
                            val nMethods = inp.read()
                            repeat(nMethods) { inp.read() }
                            if (ver != 5) return@use
                            out.write(byteArrayOf(0x05, 0x00))
                            out.flush()

                            // CONNECT: VER=5, CMD=1, RSV=0, ATYP=3 (DOMAIN)
                            val reqVer = inp.read()
                            val cmd = inp.read()
                            inp.read() // rsv
                            val atyp = inp.read()
                            if (reqVer != 5 || cmd != 1 || atyp != 3) return@use
                            val len = inp.read()
                            val domainBytes = ByteArray(len)
                            var read = 0
                            while (read < len) {
                                val n = inp.read(domainBytes, read, len - read)
                                if (n < 0) return@use
                                read += n
                            }
                            inp.read(); inp.read() // target port
                            requestedHosts.add(String(domainBytes, Charsets.UTF_8))

                            // Reply success + tunnel to local test HttpServer
                            Socket("127.0.0.1", backendPort).use { upstream ->
                                out.write(byteArrayOf(0x05, 0x00, 0x00, 0x01, 127, 0, 0, 1, 0, 0))
                                out.flush()
                                val t1 = thread(isDaemon = true) {
                                    runCatching { inp.copyTo(upstream.getOutputStream()); upstream.shutdownOutput() }
                                }
                                runCatching { upstream.getInputStream().copyTo(out); out.flush() }
                                t1.join(2_000)
                            }
                        }
                    }
                }
            } catch (_: Throwable) {}
        }

        try {
            val proxy = TorProxySettings(type = OpdsProxyType.SOCKS5, host = "127.0.0.1", port = socksServer.localPort)
            val feed = plugin.fetchFeed("http://$onionHost/opds", proxy)
            assertEquals("Onion Library", feed.title)
            assertEquals(1, feed.entries.size)
            assertEquals("http://$onionHost/b/1/fb2", feed.entries[0].acquisitionLinks[0].href)

            val downloaded = plugin.downloadBook(feed.entries[0].acquisitionLinks[0].href, proxy)
            assertArrayEquals(bookPayload, downloaded)
            assertEquals(listOf(onionHost, onionHost), requestedHosts)
        } finally {
            runCatching { socksServer.close() }
            proxyThread.join(1_000)
        }
    }

    @Test
    fun `unreachable SOCKS5 proxy throws TOR_PROXY_UNAVAILABLE with proxy address`() = runTest {
        val unusedPort = ServerSocket(0).use { it.localPort }
        val proxy = TorProxySettings(type = OpdsProxyType.SOCKS5, host = "127.0.0.1", port = unusedPort)

        val ex = runCatching {
            plugin.fetchFeed("http://example.onion/opds", proxy)
        }.exceptionOrNull() as? ReaderException

        assertNotNull(ex)
        assertEquals(ReaderErrorCode.TOR_PROXY_UNAVAILABLE, ex!!.code)
        assertEquals(listOf("127.0.0.1:$unusedPort"), ex.args)
    }
}
