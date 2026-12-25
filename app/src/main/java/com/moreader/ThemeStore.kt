package com.moreader

import android.content.Context
import com.moreader.core.PluginHost
import com.moreader.core.ReaderCssCodec
import com.moreader.core.ReaderCssCodec.toHexString
import com.moreader.core.ReaderCssParams
import com.moreader.core.ThemeTokens
import com.moreader.core.UiThemeTokens
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

class ThemeStore(context: Context) {

    private val file = File(context.filesDir, "themes.json")

    @Synchronized
    fun loadOverrides(): Map<String, ThemeTokens> {
        if (!file.exists()) return emptyMap()
        return runCatching {
            val arr = JSONArray(file.readText())
            val map = linkedMapOf<String, ThemeTokens>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                parseThemeObject(obj)?.let { map[it.id] = it }
            }
            map
        }.getOrDefault(emptyMap())
    }

    @Synchronized
    fun listAllThemes(host: PluginHost): List<ThemeTokens> {
        val overrides = loadOverrides()
        val result = linkedMapOf<String, ThemeTokens>()
        host.getAllThemes().forEach { provider ->
            val base = provider.getTokens()
            result[base.id] = overrides[base.id] ?: base
        }
        overrides.forEach { [id, custom] ->
            result.putIfAbsent(id, custom)
        }
        return result.values.toList()
    }

    @Synchronized
    fun resolveTheme(themeId: String, host: PluginHost, fallbackDark: Boolean): ThemeTokens {
        val overrides = loadOverrides()
        overrides[themeId]?.let { return it }
        host.getTheme(themeId)?.getTokens()?.let { return it }
        val fallbackId = if (fallbackDark) "dark" else "light"
        overrides[fallbackId]?.let { return it }
        host.getTheme(fallbackId)?.getTokens()?.let { return it }
        return host.getAllThemes().first().getTokens()
    }

    @Synchronized
    fun saveTheme(tokens: ThemeTokens) {
        val overrides = loadOverrides().toMutableMap()
        overrides[tokens.id] = tokens
        persist(overrides.values.toList())
    }

    @Synchronized
    fun resetOrDeleteTheme(themeId: String, host: PluginHost): ThemeTokens {
        val overrides = loadOverrides().toMutableMap()
        overrides.remove(themeId)
        persist(overrides.values.toList())
        return host.getTheme(themeId)?.getTokens()
            ?: overrides.values.firstOrNull()
            ?: host.getAllThemes().first().getTokens()
    }

    fun isBuiltIn(themeId: String, host: PluginHost): Boolean =
        host.getTheme(themeId) != null

    fun exportThemeJson(tokens: ThemeTokens): String =
        themeToJsonObject(tokens).toString(2)

    fun importThemeJson(rawJson: String): Result<ThemeTokens> = runCatching {
        val obj = JSONObject(rawJson)
        val parsed = parseThemeObject(obj) ?: error("Invalid theme JSON")
        saveTheme(parsed)
        parsed
    }

    private fun persist(themes: List<ThemeTokens>) {
        val arr = JSONArray()
        themes.forEach { arr.put(themeToJsonObject(it)) }
        file.writeText(arr.toString(2))
    }

    private fun themeToJsonObject(t: ThemeTokens): JSONObject = JSONObject().apply {
        put("schemaVersion", 1)
        put("id", t.id)
        put("name", t.name)
        put("isDark", t.isDark)
        put("ui", JSONObject().apply {
            put("background", t.ui.background.toHexString())
            put("surface", t.ui.surface.toHexString())
            put("textPrimary", t.ui.textPrimary.toHexString())
            put("textSecondary", t.ui.textSecondary.toHexString())
            put("buttonBackground", t.ui.buttonBackground.toHexString())
            put("buttonText", t.ui.buttonText.toHexString())
            put("link", t.ui.link.toHexString())
            put("success", t.ui.success.toHexString())
            put("error", t.ui.error.toHexString())
            put("fontFamily", t.ui.fontFamily)
            put("fontScale", t.ui.fontScale.toDouble())
        })
        put("readerCss", t.readerCss)
    }

    private fun parseThemeObject(obj: JSONObject): ThemeTokens? {
        val isDark = obj.optBoolean("isDark", true)
        val uiObj = obj.optJSONObject("ui") ?: return null
        val defBg = if (isDark) 0xFF121212L else 0xFFFAF8F5L
        val defSurface = if (isDark) 0xFF1E1E1EL else 0xFFFFFFFFL
        val defText = if (isDark) 0xFFE4E4E7L else 0xFF1C1B1FL
        val defTextSec = if (isDark) 0xFFA1A1AAL else 0xFF5F5B66L
        val defBtnBg = if (isDark) 0xFF4CAF50L else 0xFF4F46E5L
        val defBtnText = if (isDark) 0xFF121212L else 0xFFFFFFFFL
        val defLink = if (isDark) 0xFF86EFACL else 0xFF3730A3L
        val defSuccess = if (isDark) 0xFF26A69AL else 0xFF0F766EL
        val defError = if (isDark) 0xFFEF5350L else 0xFFDC2626L

        fun optColor(key: String, fallback: Long): Long {
            val raw = uiObj.optString(key)
            return ReaderCssCodec.parseHexColor(raw) ?: fallback
        }

        val ui = UiThemeTokens(
            background = optColor("background", defBg),
            surface = optColor("surface", defSurface),
            textPrimary = optColor("textPrimary", defText),
            textSecondary = optColor("textSecondary", defTextSec),
            buttonBackground = optColor("buttonBackground", defBtnBg),
            buttonText = optColor("buttonText", defBtnText),
            link = optColor("link", defLink),
            success = optColor("success", defSuccess),
            error = optColor("error", defError),
            fontFamily = uiObj.optString("fontFamily", "default").ifBlank { "default" },
            fontScale = uiObj.optDouble("fontScale", 1.0).toFloat().coerceIn(0.85f, 1.3f)
        )

        val css = obj.optString("readerCss").ifBlank {
            ReaderCssCodec.buildCss(
                ReaderCssParams(
                    backgroundHex = ui.background.toHexString(),
                    textHex = ui.textPrimary.toHexString(),
                    linkHex = ui.link.toHexString(),
                    buttonBgHex = ui.buttonBackground.toHexString(),
                    buttonTextHex = ui.buttonText.toHexString()
                )
            )
        }

        val id = obj.optString("id").trim().ifBlank { "custom-${UUID.randomUUID().toString().take(8)}" }
        val name = obj.optString("name").trim().ifBlank { id }

        return ThemeTokens(
            id = id,
            name = name,
            isDark = isDark,
            ui = ui,
            readerCss = css
        )
    }
}
