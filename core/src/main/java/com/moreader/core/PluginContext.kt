package com.moreader.core

interface PluginContext {
    fun registerTheme(provider: ThemeProvider)
    fun registerParser(parser: FormatParser)
    fun registerReviewStorage(storage: ReviewStorage)
    fun registerCatalog(catalog: CatalogPlugin)

    fun emit(event: CoreEvent)
    fun subscribe(listener: (CoreEvent) -> Unit)
}
