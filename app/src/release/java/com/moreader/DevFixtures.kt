package com.moreader

import android.content.Context
import com.moreader.core.AppSettings
import com.moreader.core.PluginHost

/**
 * Пустая заглушка для release-сборки — dev-фикстуры никогда не попадают в релиз.
 */
object DevFixtures {
    fun seedSettingsIfNeeded(context: Context, settingsStore: JsonSettingsStore): AppSettings =
        settingsStore.load()

    suspend fun seedBooksIfNeeded(
        context: Context,
        host: PluginHost,
        settings: AppSettings,
        syncManager: LibrarySyncManager
    ): List<LibraryBook>? = null
}
