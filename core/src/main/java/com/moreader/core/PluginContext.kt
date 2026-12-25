package com.moreader.core

interface PluginContext {
    fun registerTheme(provider: ThemeProvider)
    fun registerParser(parser: FormatParser)
    fun registerReviewStorage(storage: ReviewStorage)
    fun registerStorage(storage: StoragePlugin)
    fun registerReviewPlugin(plugin: ReviewPlugin)
    fun registerCatalog(catalog: CatalogPlugin)

    fun getActiveStorage(driverId: String? = null): StoragePlugin?

    fun emit(event: CoreEvent)
    fun subscribe(listener: (CoreEvent) -> Unit)
}
