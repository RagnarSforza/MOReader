package com.moreader.plugin.theme.defaultlight

import com.moreader.core.PluginContext
import com.moreader.core.ReaderCssCodec
import com.moreader.core.ReaderCssParams
import com.moreader.core.ReaderPlugin
import com.moreader.core.ThemeProvider
import com.moreader.core.ThemeTokens
import com.moreader.core.UiThemeTokens

class DefaultLightThemePlugin : ReaderPlugin, ThemeProvider {
    override val id: String = "theme.defaultlight"
    override val name: String = "Default Light"
    override val version: String = "1.0.0"

    override val themeId: String = "light"

    override fun onLoad(context: PluginContext) {
        context.registerTheme(this)
    }

    override fun getTokens(): ThemeTokens = ThemeTokens(
        id = themeId,
        name = name,
        isDark = false,
        ui = UiThemeTokens(
            background = 0xFFFAF8F5,
            surface = 0xFFFFFFFF,
            textPrimary = 0xFF1C1B1F,
            textSecondary = 0xFF5F5B66,
            buttonBackground = 0xFF4F46E5,
            buttonText = 0xFFFFFFFF,
            link = 0xFF3730A3,
            success = 0xFF0F766E,
            error = 0xFFDC2626,
            fontFamily = "default",
            fontScale = 1.0f
        ),
        readerCss = ReaderCssCodec.buildCss(
            ReaderCssParams(
                backgroundHex = "#FAF8F5",
                textHex = "#1E1E1E",
                linkHex = "#3730A3",
                buttonBgHex = "#4F46E5",
                buttonTextHex = "#FFFFFF",
                bookmarkHighlightHex = "#FDE68A",
                fontFamily = "serif",
                fontSizePx = 18,
                lineHeight = 1.55f,
                paddingHorizontalPx = 18,
                paddingVerticalPx = 16,
                paragraphMarginPx = 10,
                paragraphIndentEm = 1.2f,
                textAlign = "justify",
                hyphenation = true
            )
        )
    )
}
