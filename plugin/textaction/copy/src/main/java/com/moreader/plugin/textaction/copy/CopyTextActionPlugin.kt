package com.moreader.plugin.textaction.copy

import com.moreader.core.PluginContext
import com.moreader.core.ReaderPlugin
import com.moreader.core.TextActionOutcome
import com.moreader.core.TextActionPlugin
import com.moreader.core.TextSelectionContext

class CopyTextActionPlugin : ReaderPlugin, TextActionPlugin {

    override val id: String = PLUGIN_ID
    override val name: String = "Copy to Clipboard"
    override val version: String = "1.0.0"

    override val actionId: String = ACTION_ID
    override val labelKey: String = "text_action_copy"
    override val iconKey: String = "copy"
    override val order: Int = 30

    override fun onLoad(context: PluginContext) {
        context.registerTextAction(this)
    }

    override suspend fun execute(
        selection: TextSelectionContext,
        settings: Map<String, String>
    ): TextActionOutcome {
        val text = selection.selectedText.trim()
        if (text.isEmpty()) return TextActionOutcome.Done
        return TextActionOutcome.CopyToClipboard(text)
    }

    companion object {
        const val PLUGIN_ID = "plugin.textaction.copy"
        const val ACTION_ID = "copy"
    }
}
