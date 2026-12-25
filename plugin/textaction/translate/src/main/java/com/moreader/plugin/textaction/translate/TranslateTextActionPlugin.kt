package com.moreader.plugin.textaction.translate

import com.moreader.core.ConfigurablePlugin
import com.moreader.core.PluginContext
import com.moreader.core.PluginSettingSpec
import com.moreader.core.ReaderErrorCode
import com.moreader.core.ReaderException
import com.moreader.core.ReaderPlugin
import com.moreader.core.TextActionOutcome
import com.moreader.core.TextActionPlugin
import com.moreader.core.TextSelectionContext

class TranslateTextActionPlugin : ReaderPlugin, TextActionPlugin, ConfigurablePlugin {

    override val id: String = PLUGIN_ID
    override val name: String = "Translate"
    override val version: String = "1.0.0"

    override val actionId: String = ACTION_ID
    override val labelKey: String = "text_action_translate"
    override val iconKey: String = "translate"
    override val order: Int = 20

    private var pluginContext: PluginContext? = null

    override fun onLoad(context: PluginContext) {
        pluginContext = context
        context.registerTextAction(this)
    }

    override fun onUnload() {
        pluginContext = null
    }

    override fun getSettingsSchema(): List<PluginSettingSpec> {
        val translator = pluginContext?.getActiveTranslator()
        val langCodes = translator?.supportedLanguages?.map { it.code }.orEmpty()
        val sourceOptions = buildList {
            if (translator?.supportsAutoDetect != false) add(DEFAULT_SOURCE_LANG)
            addAll(langCodes)
        }.ifEmpty { listOf(DEFAULT_SOURCE_LANG) }
        val targetOptions = langCodes.ifEmpty { listOf(DEFAULT_TARGET_LANG) }
        return listOf(
            PluginSettingSpec.Choice(
                key = KEY_SOURCE_LANG,
                title = "Source language",
                options = sourceOptions,
                default = DEFAULT_SOURCE_LANG
            ),
            PluginSettingSpec.Choice(
                key = KEY_TARGET_LANG,
                title = "Target language",
                options = targetOptions,
                default = DEFAULT_TARGET_LANG
            )
        )
    }

    override suspend fun execute(
        selection: TextSelectionContext,
        settings: Map<String, String>
    ): TextActionOutcome {
        val text = selection.selectedText.trim()
        if (text.isEmpty()) return TextActionOutcome.Done

        val engineId = settings[KEY_TRANSLATOR_ENGINE]?.ifBlank { null }
        val translator = pluginContext?.getActiveTranslator(engineId)
            ?: throw ReaderException(ReaderErrorCode.TRANSLATOR_UNAVAILABLE)

        val sourceLang = settings[KEY_SOURCE_LANG]?.ifBlank { null } ?: DEFAULT_SOURCE_LANG
        val targetLang = settings[KEY_TARGET_LANG]?.ifBlank { null } ?: DEFAULT_TARGET_LANG

        val result = translator.translate(
            text = text,
            sourceLang = sourceLang,
            targetLang = targetLang
        )
        return TextActionOutcome.TranslationReady(result)
    }

    companion object {
        const val PLUGIN_ID = "plugin.textaction.translate"
        const val ACTION_ID = "translate"

        const val KEY_TRANSLATOR_ENGINE = "translatorEngine"
        const val KEY_SOURCE_LANG = "sourceLang"
        const val KEY_TARGET_LANG = "targetLang"

        const val DEFAULT_SOURCE_LANG = "auto"
        const val DEFAULT_TARGET_LANG = "ru"
    }
}
