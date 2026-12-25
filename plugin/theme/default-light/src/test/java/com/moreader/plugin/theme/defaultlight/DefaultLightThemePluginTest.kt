package com.moreader.plugin.theme.defaultlight

import com.moreader.core.PluginHost
import com.moreader.core.ReaderCssCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DefaultLightThemePluginTest {

    @Test
    fun `registers light theme in PluginHost with valid UI and Reader CSS tokens`() {
        val host = PluginHost()
        val plugin = DefaultLightThemePlugin()
        host.loadPlugin(plugin)

        val registered = host.getTheme("light")
        assertNotNull(registered)

        val tokens = registered!!.getTokens()
        assertEquals("light", tokens.id)
        assertFalse(tokens.isDark)
        assertTrue(tokens.readerCss.contains("--reader-bg"))

        val parsed = ReaderCssCodec.parseParams(tokens.readerCss)
        assertEquals("#FAF8F5", parsed.backgroundHex)
        assertEquals("#1E1E1E", parsed.textHex)
        assertTrue(parsed.hyphenation)
    }
}
