package com.moreader.plugin.theme.defaultdark

import com.moreader.core.PluginContext
import com.moreader.core.ReaderCssCodec
import com.moreader.core.ReaderCssParams
import com.moreader.core.ReaderPlugin
import com.moreader.core.ThemeProvider
import com.moreader.core.ThemeTokens
import com.moreader.core.UiThemeTokens

class DefaultDarkThemePlugin : ReaderPlugin, ThemeProvider {
    override val id: String = "theme.defaultdark"
    override val name: String = "Default Dark"
    override val version: String = "1.0.0"

    override val themeId: String = "dark"

    override fun onLoad(context: PluginContext) {
        context.registerTheme(this)
    }

    override fun getTokens(): ThemeTokens = ThemeTokens(
        id = themeId,
        name = name,
        isDark = true,
        ui = UiThemeTokens(
            background = 0xFF121212,
            surface = 0xFF1E1E1E,
            textPrimary = 0xFFE4E4E7,
            textSecondary = 0xFFA1A1AA,
            buttonBackground = 0xFF4CAF50,
            buttonText = 0xFF121212,
            link = 0xFF86EFAC,
            success = 0xFF26A69A,
            error = 0xFFEF5350,
            fontFamily = "default",
            fontScale = 1.0f
        ),
        readerCss = ReaderCssCodec.buildCss(
            ReaderCssParams(
                backgroundHex = "#121212",
                textHex = "#DCDCDC",
                linkHex = "#86EFAC",
                buttonBgHex = "#4CAF50",
                buttonTextHex = "#121212",
                bookmarkHighlightHex = "#2E5936",
                fontFamily = "Roboto",
                fontSizePx = 15,
                lineHeight = 1.2f,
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
