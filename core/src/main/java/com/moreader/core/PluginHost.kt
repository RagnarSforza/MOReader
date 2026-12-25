package com.moreader.core

class PluginHost : PluginContext {
    private val plugins = mutableMapOf<String, ReaderPlugin>()
    private val themes = mutableMapOf<String, ThemeProvider>()
    private val parsers = mutableListOf<FormatParser>()
    private val reviewStorages = mutableListOf<ReviewStorage>()
    private val catalogs = mutableListOf<CatalogPlugin>()
    private val listeners = mutableListOf<(CoreEvent) -> Unit>()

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

    override fun registerCatalog(catalog: CatalogPlugin) {
        if (catalog !in catalogs) catalogs.add(catalog)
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
