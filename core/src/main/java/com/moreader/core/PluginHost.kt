package com.moreader.core

class PluginHost : PluginContext {
    private val plugins = mutableMapOf<String, ReaderPlugin>()
    private val themes = mutableMapOf<String, ThemeProvider>()
    private val parsers = mutableListOf<FormatParser>()
    private val reviewStorages = mutableListOf<ReviewStorage>()
    private val storages = mutableMapOf<String, StoragePlugin>()
    private val reviewPlugins = mutableListOf<ReviewPlugin>()
    private val catalogs = mutableListOf<CatalogPlugin>()
    private val textActions = mutableListOf<TextActionPlugin>()
    private val bookmarkPlugins = mutableListOf<BookmarkPlugin>()
    private val translators = mutableMapOf<String, TranslatorPlugin>()
    private val tutorialPlugins = mutableListOf<TutorialPlugin>()
    private val listeners = mutableListOf<(CoreEvent) -> Unit>()

    @Volatile
    var preferredStorageDriver: String? = null

    @Volatile
    var preferredTranslatorEngine: String? = null

    fun loadPlugin(plugin: ReaderPlugin) {
        if (plugins.containsKey(plugin.id)) return
        plugin.onLoad(this)
        plugins[plugin.id] = plugin
    }

    fun unloadPlugin(pluginId: String) {
        val removed = plugins.remove(pluginId) ?: return
        if (removed is CatalogPlugin) catalogs.remove(removed)
        if (removed is FormatParser) parsers.remove(removed)
        if (removed is ThemeProvider) themes.remove(removed.themeId)
        if (removed is ReviewStorage) reviewStorages.remove(removed)
        if (removed is StoragePlugin) storages.remove(removed.driverId)
        if (removed is ReviewPlugin) reviewPlugins.remove(removed)
        if (removed is TextActionPlugin) textActions.remove(removed)
        if (removed is BookmarkPlugin) bookmarkPlugins.remove(removed)
        if (removed is TranslatorPlugin) translators.remove(removed.engineId)
        if (removed is TutorialPlugin) tutorialPlugins.remove(removed)
        removed.onUnload()
    }

    override fun registerTheme(provider: ThemeProvider) {
        themes[provider.themeId] = provider
    }

    override fun registerParser(parser: FormatParser) {
        parsers.add(parser)
    }

    override fun registerReviewStorage(storage: ReviewStorage) {
        reviewStorages.add(storage)
    }

    override fun registerStorage(storage: StoragePlugin) {
        storages[storage.driverId] = storage
    }

    override fun registerReviewPlugin(plugin: ReviewPlugin) {
        if (plugin !in reviewPlugins) reviewPlugins.add(plugin)
    }

    override fun registerCatalog(catalog: CatalogPlugin) {
        if (catalog !in catalogs) catalogs.add(catalog)
    }

    override fun registerTextAction(action: TextActionPlugin) {
        if (textActions.none { it.actionId == action.actionId }) {
            textActions.add(action)
        }
    }

    override fun registerBookmarkPlugin(plugin: BookmarkPlugin) {
        if (plugin !in bookmarkPlugins) bookmarkPlugins.add(plugin)
    }

    override fun registerTranslator(translator: TranslatorPlugin) {
        translators[translator.engineId] = translator
    }

    override fun registerTutorialPlugin(plugin: TutorialPlugin) {
        if (plugin !in tutorialPlugins) tutorialPlugins.add(plugin)
    }

    override fun getActiveStorage(driverId: String?): StoragePlugin? {
        val requested = driverId?.takeIf { it.isNotBlank() } ?: preferredStorageDriver?.takeIf { it.isNotBlank() }
        if (requested != null) {
            storages[requested]?.let { return it }
        }
        return storages.values.firstOrNull()
    }

    override fun getActiveTranslator(engineId: String?): TranslatorPlugin? {
        val requested = engineId?.takeIf { it.isNotBlank() } ?: preferredTranslatorEngine?.takeIf { it.isNotBlank() }
        if (requested != null) {
            translators[requested]?.let { return it }
        }
        return translators.values.firstOrNull()
    }

    override fun emit(event: CoreEvent) {
        listeners.forEach { it(event) }
    }

    override fun subscribe(listener: (CoreEvent) -> Unit) {
        listeners.add(listener)
    }

    fun getPlugin(id: String): ReaderPlugin? = plugins[id]
    fun getAllPlugins(): List<ReaderPlugin> = plugins.values.toList()
    fun getNavigablePlugins(): List<NavigablePlugin> = plugins.values.filterIsInstance<NavigablePlugin>()
    fun getNavigablePlugin(routeId: String): NavigablePlugin? =
        getNavigablePlugins().firstOrNull { it.routeId == routeId }
    fun getCatalogPlugins(): List<CatalogPlugin> = catalogs.toList()
    fun getStoragePlugins(): List<StoragePlugin> = storages.values.toList()
    fun getActiveReviewPlugin(): ReviewPlugin? = reviewPlugins.firstOrNull()
    fun getReviewPlugins(): List<ReviewPlugin> = reviewPlugins.toList()
    fun getTextActionPlugins(): List<TextActionPlugin> = textActions.sortedBy { it.order }
    fun getActiveBookmarkPlugin(): BookmarkPlugin? = bookmarkPlugins.firstOrNull()
    fun getTranslatorPlugins(): List<TranslatorPlugin> = translators.values.toList()
    fun getActiveTutorialPlugin(): TutorialPlugin? = tutorialPlugins.firstOrNull()
    fun getTutorialPlugins(): List<TutorialPlugin> = tutorialPlugins.toList()

    fun getTheme(id: String): ThemeProvider? = themes[id]
    fun getAllThemes(): List<ThemeProvider> = themes.values.toList()
    fun getParserFor(extension: String): FormatParser? = parsers.firstOrNull { it.canParse(extension) }
    fun getParserForFile(fileName: String): FormatParser? {
        val lower = fileName.lowercase()
        return parsers
            .flatMap { parser -> parser.supportedExtensions.map { ext -> ext.lowercase() to parser } }
            .sortedByDescending { [ext, _] -> ext.length }
            .firstOrNull { [ext, _] -> lower.endsWith(".$ext") }
            ?.second
    }
    fun getActiveReviewStorage(): ReviewStorage? = reviewStorages.firstOrNull()
}
