package com.moreader

import android.content.Context
import android.util.Log
import com.moreader.core.AppSettings
import com.moreader.core.OpdsCatalog
import com.moreader.core.PluginHost
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * Автозаполнение dev-фикстур (только для debug-сборки).
 * В release подставляется пустая no-op реализация из `src/release`.
 *
 * Как кастомизировать локально (файлы в `.gitignore`, в git не попадут):
 * 1. Положите любые `.epub` / `.fb2` / `.fb2.zip` в `app/src/debug/assets/books/`.
 * 2. Создайте `app/src/debug/assets/dev_fixtures.local.json` с доп. OPDS-каталогами:
 *    `{ "opdsCatalogs": [{ "name": "My Catalog", "url": "https://example.org/opds" }] }`
 *    (можно указать `"replaceDefaultCatalogs": true`, чтобы заменить дефолтный список).
 *
 * Сидирование выполняется один раз на чистой установке / после `Clear Data` / `Wipe Data`.
 */
object DevFixtures {

    private const val TAG = "DevFixtures"
    private const val SETTINGS_MARKER = ".dev_fixtures_settings_v1"
    private const val BOOKS_MARKER = ".dev_fixtures_books_v1"
    private const val CONFIG_ASSET = "dev_fixtures.json"
    private const val LOCAL_CONFIG_ASSET = "dev_fixtures.local.json"
    private const val BOOKS_ASSET_DIR = "books"

    private fun isRunningUnderTest(): Boolean =
        runCatching {
            Class.forName("androidx.test.platform.app.InstrumentationRegistry")
            true
        }.getOrDefault(false)

    fun seedSettingsIfNeeded(context: Context, settingsStore: JsonSettingsStore): AppSettings {
        val current = settingsStore.load()
        if (isRunningUnderTest()) return current

        val marker = File(context.filesDir, SETTINGS_MARKER)
        if (marker.exists()) return current

        val fixtureCatalogs = loadFixtureCatalogs(context)
        val mergedCatalogs = mergeCatalogs(current.library.opdsCatalogs, fixtureCatalogs)

        val updated = if (mergedCatalogs != current.library.opdsCatalogs) {
            current.copy(library = current.library.copy(opdsCatalogs = mergedCatalogs)).also {
                settingsStore.save(it)
            }
        } else {
            current
        }

        runCatching { marker.writeText("seeded\n") }
        Log.i(TAG, "Seeded ${fixtureCatalogs.size} dev OPDS catalog(s)")
        return updated
    }

    suspend fun seedBooksIfNeeded(
        context: Context,
        host: PluginHost,
        settings: AppSettings,
        syncManager: LibrarySyncManager
    ): List<LibraryBook>? = withContext(Dispatchers.IO) {
        if (isRunningUnderTest()) return@withContext null

        val marker = File(context.filesDir, BOOKS_MARKER)
        if (marker.exists()) return@withContext null

        val assetBookFiles = runCatching {
            context.assets.list(BOOKS_ASSET_DIR)
                ?.filter { name -> host.getParserForFile(name) != null }
                ?.sorted()
                .orEmpty()
        }.getOrDefault(emptyList())

        var latestShelf: List<LibraryBook>? = null

        if (assetBookFiles.isNotEmpty()) {
            for (fileName in assetBookFiles) {
                runCatching {
                    val bytes = context.assets.open("$BOOKS_ASSET_DIR/$fileName").use { it.readBytes() }
                    if (bytes.isEmpty()) return@runCatching
                    val saved = BookDownloader.saveBookBytes(
                        context = context,
                        scanDirectories = settings.library.scanDirectories,
                        fileName = fileName,
                        mimeType = inferMimeType(fileName),
                        bytes = bytes
                    )
                    latestShelf = syncManager.importBook(saved.savedUri, saved.fileName)
                }.onFailure { err ->
                    Log.w(TAG, "Failed to seed asset book '$fileName'", err)
                }
            }
            Log.i(TAG, "Seeded ${assetBookFiles.size} asset book(s) from assets/$BOOKS_ASSET_DIR")
        } else {
            // Если пользовательских книг в assets/books нет — создаём 2 компактные демо-книги (RU + EN)
            val demoBooks = buildBuiltInDemoBooks()
            for (demo in demoBooks) {
                runCatching {
                    val saved = BookDownloader.saveBookBytes(
                        context = context,
                        scanDirectories = settings.library.scanDirectories,
                        fileName = demo.first,
                        mimeType = "application/x-fictionbook+xml",
                        bytes = demo.second.toByteArray(Charsets.UTF_8)
                    )
                    latestShelf = syncManager.importBook(saved.savedUri, saved.fileName)
                }.onFailure { err ->
                    Log.w(TAG, "Failed to seed built-in demo book '${demo.first}'", err)
                }
            }
            Log.i(TAG, "Seeded ${demoBooks.size} built-in demo book(s)")
        }

        runCatching { marker.writeText("seeded\n") }
        latestShelf
    }

    private fun loadFixtureCatalogs(context: Context): List<OpdsCatalog> {
        val base = readCatalogsConfig(context, CONFIG_ASSET)
        val local = readCatalogsConfig(context, LOCAL_CONFIG_ASSET)
        return when {
            local == null -> base?.catalogs.orEmpty()
            local.replaceDefaults -> local.catalogs
            else -> mergeCatalogs(base?.catalogs.orEmpty(), local.catalogs)
        }
    }

    private data class CatalogsConfig(
        val catalogs: List<OpdsCatalog>,
        val replaceDefaults: Boolean
    )

    private fun readCatalogsConfig(context: Context, assetName: String): CatalogsConfig? {
        val raw = runCatching {
            context.assets.open(assetName).bufferedReader(Charsets.UTF_8).use { it.readText() }
        }.getOrNull() ?: return null

        return runCatching {
            val root = JSONObject(raw)
            val replaceDefaults = root.optBoolean("replaceDefaultCatalogs", false)
            val arr = root.optJSONArray("opdsCatalogs") ?: return@runCatching CatalogsConfig(emptyList(), replaceDefaults)
            val list = buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val url = obj.optString("url", "").trim()
                    val torUrl = obj.optString("torUrl", "").trim()
                    if (url.isEmpty() && torUrl.isEmpty()) continue
                    val useTor = obj.optBoolean("useTor", url.isEmpty() && torUrl.isNotEmpty())
                    val name = obj.optString("name", "").trim().ifEmpty { url.ifEmpty { torUrl } }
                    val idSeed = url.ifEmpty { torUrl }
                    val id = obj.optString("id", "").trim().ifEmpty { "dev-${UUID.nameUUIDFromBytes(idSeed.toByteArray())}" }
                    add(OpdsCatalog(id = id, name = name, url = url, torUrl = torUrl, useTor = useTor))
                }
            }
            CatalogsConfig(list, replaceDefaults)
        }.onFailure { err ->
            Log.w(TAG, "Failed to parse $assetName", err)
        }.getOrNull()
    }

    private fun mergeCatalogs(
        existing: List<OpdsCatalog>,
        incoming: List<OpdsCatalog>
    ): List<OpdsCatalog> {
        if (incoming.isEmpty()) return existing
        val result = existing.toMutableList()
        val seenUrls = existing.map { it.url.trim().trimEnd('/').lowercase() }.toHashSet()
        for (cat in incoming) {
            val key = cat.url.trim().trimEnd('/').lowercase()
            if (seenUrls.add(key)) {
                result.add(cat)
            }
        }
        return result
    }

    private fun inferMimeType(fileName: String): String = when {
        fileName.endsWith(".epub", ignoreCase = true) -> "application/epub+zip"
        fileName.endsWith(".fb2.zip", ignoreCase = true) -> "application/fb2+zip"
        fileName.endsWith(".fb2", ignoreCase = true) -> "application/x-fictionbook+xml"
        else -> "application/octet-stream"
    }

    private fun buildBuiltInDemoBooks(): List<Pair<String, String>> = listOf(
        "dev_starlight_chronicles_1.fb2" to """
            <?xml version="1.0" encoding="utf-8"?>
            <FictionBook xmlns="http://www.gribuser.ru/xml/fictionbook/2.0">
              <description>
                <title-info>
                  <genre>sf_space</genre>
                  <author><first-name>Elena</first-name><last-name>Vance</last-name></author>
                  <book-title>Starlight Chronicles: First Orbit</book-title>
                  <annotation><p>A compact dev fixture book in English for testing pagination, bookmarks, and text translation.</p></annotation>
                  <date value="2025">2025</date>
                  <lang>en</lang>
                  <sequence name="Starlight Chronicles" number="1"/>
                </title-info>
              </description>
              <body>
                <section>
                  <title><p>Chapter 1. Departure</p></title>
                  <p>The orbital dock hummed softly as the courier vessel detached from its magnetic clamps. Captain Mara checked the navigation telemetry and smiled: every diagnostic indicator glowed a steady emerald green.</p>
                  <p>Beyond the viewport stretched the pale curve of the atmosphere, thin as painted glass. Ahead lay three weeks of quiet cruise toward the outer relay stations, plenty of time to catch up on logs, star charts, and forgotten novels.</p>
                  <p>She tapped the console to dim the cabin lights and opened the ship archive. Even at the edge of charted space, a reliable reader remained the most valuable tool aboard.</p>
                </section>
                <section>
                  <title><p>Chapter 2. The Signal</p></title>
                  <p>Halfway past the third beacon, the receiver picked up a rhythmic pulse encoded in an old catalog format. It was not a distress call, merely an automated library buoy broadcasting public manuscripts to passing ships.</p>
                  <p>Mara queued the collection for download and watched the progress bar fill smoothly. Good stories, she reflected, always found a way to travel faster than light.</p>
                </section>
              </body>
            </FictionBook>
        """.trimIndent(),
        "dev_severny_mayak.fb2" to """
            <?xml version="1.0" encoding="utf-8"?>
            <FictionBook xmlns="http://www.gribuser.ru/xml/fictionbook/2.0">
              <description>
                <title-info>
                  <genre>sf_fantasy</genre>
                  <author><first-name>Алексей</first-name><last-name>Волков</last-name></author>
                  <book-title>Хроники Северного Маяка</book-title>
                  <annotation><p>Тестовая книга-фикстура для проверки библиотеки, поиска, закладок и чтения в debug-сборке.</p></annotation>
                  <date value="2024">2024</date>
                  <lang>ru</lang>
                  <sequence name="Северный Маяк" number="1"/>
                </title-info>
              </description>
              <body>
                <section>
                  <title><p>Глава 1. Ветер с залива</p></title>
                  <p>Осенний туман ложился на каменный пирс так плотно, что огонь старого маяка казался далёкой зелёной звездой. Смотритель поднялся по винтовой лестнице, держа под мышкой толстую тетрадь в потёртом переплёте.</p>
                  <p>В журнале хранились записи за полвека: расписание приливов, названия заходивших в гавань судов и короткие заметки о книгах, которые капитаны оставляли в обмен на горячий чай.</p>
                  <p>За окном шумел прибой, а в тёплой комнате под куполом было тихо и спокойно. Самое время открыть первую страницу и проверить, куда приведёт новая история.</p>
                </section>
                <section>
                  <title><p>Глава 2. Библиотека на утёсе</p></title>
                  <p>На третьем ярусе башни тянулись вдоль стен дубовые полки. Книги стояли рядами по авторам и сериям, и каждая хранила закладку из плотной бумаги с пометками прежних читателей.</p>
                  <p>Смотритель аккуратно поставил свежий том на верхнюю полку и сделал новую запись в каталоге: коллекция продолжала расти, несмотря на шторма.</p>
                </section>
              </body>
            </FictionBook>
        """.trimIndent()
    )
}
