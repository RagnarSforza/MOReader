package com.moreader.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginHostTest {

    private class FakeParser(
        override val id: String,
        override val supportedExtensions: Set<String>
    ) : ReaderPlugin, FormatParser {
        override val name: String = id
        override val version: String = "1.0"
        var unloaded = false

        override fun onLoad(context: PluginContext) {
            context.registerParser(this)
        }

        override fun onUnload() {
            unloaded = true
        }

        override suspend fun parse(bytes: ByteArray): BookDocument =
            BookDocument(title = id, rawAuthors = emptyList(), language = null, chapters = emptyList())
    }

    private class FakeNavCatalog(
        override val id: String = "nav-cat",
        override val routeId: String = "opds",
        override val menuTitleKey: String = "menu_opds"
    ) : ReaderPlugin, CatalogPlugin, NavigablePlugin {
        override val name: String = "Fake OPDS"
        override val version: String = "1.0"

        override fun onLoad(context: PluginContext) {
            context.registerCatalog(this)
        }

        override suspend fun fetchFeed(url: String): OpdsFeed =
            OpdsFeed(title = "Root", url = url, entries = emptyList())

        override suspend fun downloadBook(url: String): ByteArray = ByteArray(0)
    }

    @Test
    fun `getParserForFile prefers longest matching extension`() {
        val host = PluginHost()
        val zipParser = FakeParser("zip", setOf("zip"))
        val fb2Parser = FakeParser("fb2", setOf("fb2", "fb2.zip"))

        host.loadPlugin(zipParser)
        host.loadPlugin(fb2Parser)

        assertEquals(fb2Parser, host.getParserForFile("MyBook.FB2.ZIP"))
        assertEquals(fb2Parser, host.getParserForFile("book.fb2"))
        assertEquals(zipParser, host.getParserForFile("archive.zip"))
        assertNull(host.getParserForFile("readme.txt"))
    }

    @Test
    fun `loadPlugin deduplicates by id and unloadPlugin cleans registries`() {
        val host = PluginHost()
        val p1 = FakeParser("p1", setOf("epub"))
        val p1Dup = FakeParser("p1", setOf("pdf"))
        val nav = FakeNavCatalog()

        host.loadPlugin(p1)
        host.loadPlugin(p1Dup)
        host.loadPlugin(nav)

        assertEquals(2, host.getAllPlugins().size)
        assertNotNull(host.getParserFor("epub"))
        assertNull(host.getParserFor("pdf"))
        assertEquals(1, host.getNavigablePlugins().size)
        assertEquals(nav, host.getNavigablePlugin("opds"))
        assertEquals(1, host.getCatalogPlugins().size)

        host.unloadPlugin("p1")
        assertTrue(p1.unloaded)
        assertNull(host.getPlugin("p1"))
        assertNull(host.getParserFor("epub"))

        host.unloadPlugin("nav-cat")
        assertTrue(host.getNavigablePlugins().isEmpty())
        assertTrue(host.getCatalogPlugins().isEmpty())
    }

    @Test
    fun `emit delivers events to all subscribers`() {
        val host = PluginHost()
        val received = mutableListOf<CoreEvent>()
        host.subscribe { received.add(it) }

        val event = CoreEvent.BookOpened(
            filePath = "/books/b1.epub",
            title = "Book 1",
            rawAuthors = listOf("Author")
        )
        host.emit(event)

        assertEquals(listOf(event), received)
    }

    @Test
    fun `registers storage and review plugins and respects preferredStorageDriver`() {
        val host = PluginHost()
        val sqlite = object : ReaderPlugin, StoragePlugin {
            override val id = "storage.sqlite"
            override val name = "SQLite"
            override val version = "1.0"
            override val driverId = "sqlite"
            override fun onLoad(context: PluginContext) = context.registerStorage(this)
            override suspend fun write(record: StorageRecord) = Unit
            override suspend fun read(collection: String, id: String): StorageRecord? = null
            override suspend fun search(query: StorageQuery): List<StorageRecord> = emptyList()
            override suspend fun delete(collection: String, id: String): Boolean = false
        }
        val cloud = object : ReaderPlugin, StoragePlugin {
            override val id = "storage.cloud"
            override val name = "Cloud"
            override val version = "1.0"
            override val driverId = "cloud"
            override fun onLoad(context: PluginContext) = context.registerStorage(this)
            override suspend fun write(record: StorageRecord) = Unit
            override suspend fun read(collection: String, id: String): StorageRecord? = null
            override suspend fun search(query: StorageQuery): List<StorageRecord> = emptyList()
            override suspend fun delete(collection: String, id: String): Boolean = false
        }

        host.loadPlugin(sqlite)
        host.loadPlugin(cloud)

        assertEquals(2, host.getStoragePlugins().size)
        assertEquals(sqlite, host.getActiveStorage())
        host.preferredStorageDriver = "cloud"
        assertEquals(cloud, host.getActiveStorage())
        assertEquals(sqlite, host.getActiveStorage("sqlite"))

        host.unloadPlugin("storage.cloud")
        assertEquals(sqlite, host.getActiveStorage())
    }
}
