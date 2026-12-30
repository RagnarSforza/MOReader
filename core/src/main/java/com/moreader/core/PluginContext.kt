package com.moreader.core

interface PluginContext {
    fun registerTheme(provider: ThemeProvider)
    fun registerParser(parser: FormatParser)
    fun registerReviewStorage(storage: ReviewStorage)
    fun registerStorage(storage: StoragePlugin)
    fun registerReviewPlugin(plugin: ReviewPlugin)
    fun registerCatalog(catalog: CatalogPlugin)
    fun registerTextAction(action: TextActionPlugin)
    fun registerBookmarkPlugin(plugin: BookmarkPlugin)
    fun registerTranslator(translator: TranslatorPlugin)
    fun registerTutorialPlugin(plugin: TutorialPlugin)

    fun getActiveStorage(driverId: String? = null): StoragePlugin?
    fun getActiveTranslator(engineId: String? = null): TranslatorPlugin?

    fun emit(event: CoreEvent)
    fun subscribe(listener: (CoreEvent) -> Unit)
}
