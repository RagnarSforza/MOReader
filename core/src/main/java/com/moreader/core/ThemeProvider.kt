package com.moreader.core

import java.util.Locale

data class UiThemeTokens(
    val background: Long,
    val surface: Long,
    val textPrimary: Long,
    val textSecondary: Long,
    val buttonBackground: Long,
    val buttonText: Long,
    val link: Long,
    val success: Long = 0xFF26A69A,
    val error: Long = 0xFFEF5350,
    val fontFamily: String = "default", // default, sans-serif, serif, monospace
    val fontScale: Float = 1.0f         // 0.85f .. 1.30f
)

data class ReaderCssParams(
    val backgroundHex: String = "#121212",
    val textHex: String = "#DCDCDC",
    val linkHex: String = "#86EFAC",
    val buttonBgHex: String = "#4CAF50",
    val buttonTextHex: String = "#121212",
    val bookmarkHighlightHex: String = "#2E5936",
    val fontFamily: String = "Roboto",
    val fontSizePx: Int = 15,
    val lineHeight: Float = 1.2f,
    val paddingHorizontalPx: Int = 18,
    val paddingVerticalPx: Int = 16,
    val paragraphMarginPx: Int = 10,
    val paragraphIndentEm: Float = 1.2f,
    val textAlign: String = "justify", // justify, left, start, right
    val hyphenation: Boolean = true
)

data class ThemeTokens(
    val id: String,
    val name: String,
    val isDark: Boolean = true,
    val ui: UiThemeTokens,
    val readerCss: String
) {
    val background: Long get() = ui.background
    val surface: Long get() = ui.surface
    val textPrimary: Long get() = ui.textPrimary
    val textSecondary: Long get() = ui.textSecondary
    val accent: Long get() = ui.buttonBackground
    val buttonText: Long get() = ui.buttonText
    val link: Long get() = ui.link
    val success: Long get() = ui.success
    val error: Long get() = ui.error
}

interface ThemeProvider {
    val themeId: String
    fun getTokens(): ThemeTokens
}

object ReaderCssCodec {

    fun buildCss(p: ReaderCssParams): String {
        val hyphensVal = if (p.hyphenation) "auto" else "none"
        val lineHeightStr = String.format(Locale.US, "%.2f", p.lineHeight.coerceIn(1.0f, 2.5f))
        val indentStr = String.format(Locale.US, "%.2fem", p.paragraphIndentEm.coerceIn(0f, 4f))

        return """
:root {
    --reader-bg: ${normalizeHex(p.backgroundHex, "#121212")};
    --reader-text: ${normalizeHex(p.textHex, "#DCDCDC")};
    --reader-link: ${normalizeHex(p.linkHex, "#86EFAC")};
    --reader-button-bg: ${normalizeHex(p.buttonBgHex, "#4CAF50")};
    --reader-button-text: ${normalizeHex(p.buttonTextHex, "#121212")};
    --reader-bookmark-bg: ${normalizeHex(p.bookmarkHighlightHex, "#2E5936")};
    --reader-font-family: ${p.fontFamily.ifBlank { "Roboto" }};
    --reader-font-size: ${p.fontSizePx.coerceIn(10, 42)}px;
    --reader-line-height: $lineHeightStr;
    --reader-padding-h: ${p.paddingHorizontalPx.coerceIn(0, 72)}px;
    --reader-padding-v: ${p.paddingVerticalPx.coerceIn(0, 72)}px;
    --reader-paragraph-margin: ${p.paragraphMarginPx.coerceIn(0, 40)}px;
    --reader-paragraph-indent: $indentStr;
    --reader-text-align: ${p.textAlign.ifBlank { "justify" }};
    --reader-hyphens: $hyphensVal;
}

html, body {
    background-color: var(--reader-bg) !important;
    color: var(--reader-text) !important;
}

body {
    font-family: var(--reader-font-family) !important;
    font-size: var(--reader-font-size) !important;
    line-height: var(--reader-line-height) !important;
    text-align: var(--reader-text-align) !important;
    hyphens: var(--reader-hyphens) !important;
    -webkit-hyphens: var(--reader-hyphens) !important;
}

p {
    margin-top: var(--reader-paragraph-margin) !important;
    margin-bottom: var(--reader-paragraph-margin) !important;
    text-indent: var(--reader-paragraph-indent) !important;
    text-align: var(--reader-text-align) !important;
    hyphens: var(--reader-hyphens) !important;
    -webkit-hyphens: var(--reader-hyphens) !important;
}

p span, div, li {
    font-family: inherit !important;
}

a, a:link, a:visited {
    color: var(--reader-link) !important;
}

button, .btn {
    background-color: var(--reader-button-bg) !important;
    color: var(--reader-button-text) !important;
}

.moreader-bookmark {
    background-color: var(--reader-bookmark-bg, #2E5936) !important;
    border-radius: 3px;
}
        """.trimIndent()
    }

    fun parseParams(css: String, fallback: ReaderCssParams = ReaderCssParams()): ReaderCssParams {
        fun readVar(name: String): String? {
            val regex = Regex("""${Regex.escape(name)}\s*:\s*([^;}\n]+)""", RegexOption.IGNORE_CASE)
            return regex.find(css)?.groupValues?.getOrNull(1)?.trim()
        }

        val bg = readVar("--reader-bg") ?: fallback.backgroundHex
        val text = readVar("--reader-text") ?: fallback.textHex
        val link = readVar("--reader-link") ?: fallback.linkHex
        val btnBg = readVar("--reader-button-bg") ?: fallback.buttonBgHex
        val btnText = readVar("--reader-button-text") ?: fallback.buttonTextHex
        val bookmarkBg = readVar("--reader-bookmark-bg") ?: fallback.bookmarkHighlightHex
        val font = readVar("--reader-font-family") ?: fallback.fontFamily
        val fontSize = readVar("--reader-font-size")?.let { extractNumber(it)?.toInt() } ?: fallback.fontSizePx
        val lineHeight = readVar("--reader-line-height")?.let { extractNumber(it)?.toFloat() } ?: fallback.lineHeight
        val padH = readVar("--reader-padding-h")?.let { extractNumber(it)?.toInt() } ?: fallback.paddingHorizontalPx
        val padV = readVar("--reader-padding-v")?.let { extractNumber(it)?.toInt() } ?: fallback.paddingVerticalPx
        val pMargin = readVar("--reader-paragraph-margin")?.let { extractNumber(it)?.toInt() } ?: fallback.paragraphMarginPx
        val pIndent = readVar("--reader-paragraph-indent")?.let { extractNumber(it)?.toFloat() } ?: fallback.paragraphIndentEm
        val align = readVar("--reader-text-align")?.lowercase() ?: fallback.textAlign
        val hyphens = readVar("--reader-hyphens")?.lowercase()?.let { it == "auto" } ?: fallback.hyphenation

        return ReaderCssParams(
            backgroundHex = normalizeHex(bg, fallback.backgroundHex),
            textHex = normalizeHex(text, fallback.textHex),
            linkHex = normalizeHex(link, fallback.linkHex),
            buttonBgHex = normalizeHex(btnBg, fallback.buttonBgHex),
            buttonTextHex = normalizeHex(btnText, fallback.buttonTextHex),
            bookmarkHighlightHex = normalizeHex(bookmarkBg, fallback.bookmarkHighlightHex),
            fontFamily = font,
            fontSizePx = fontSize.coerceIn(10, 42),
            lineHeight = lineHeight.coerceIn(1.0f, 2.5f),
            paddingHorizontalPx = padH.coerceIn(0, 72),
            paddingVerticalPx = padV.coerceIn(0, 72),
            paragraphMarginPx = pMargin.coerceIn(0, 40),
            paragraphIndentEm = pIndent.coerceIn(0f, 4f),
            textAlign = align,
            hyphenation = hyphens
        )
    }

    /**
     * Обновляет значения переменных внутри существующего CSS, не затирая кастомные правила пользователя.
     * Если блока :root с переменными нет — пересобирает базовый CSS с добавлением пользовательского текста в конец.
     */
    fun applyParams(existingCss: String, p: ReaderCssParams): String {
        val hyphensVal = if (p.hyphenation) "auto" else "none"
        val lineHeightStr = String.format(Locale.US, "%.2f", p.lineHeight.coerceIn(1.0f, 2.5f))
        val indentStr = String.format(Locale.US, "%.2fem", p.paragraphIndentEm.coerceIn(0f, 4f))

        val vars = linkedMapOf(
            "--reader-bg" to normalizeHex(p.backgroundHex, "#121212"),
            "--reader-text" to normalizeHex(p.textHex, "#DCDCDC"),
            "--reader-link" to normalizeHex(p.linkHex, "#86EFAC"),
            "--reader-button-bg" to normalizeHex(p.buttonBgHex, "#4CAF50"),
            "--reader-button-text" to normalizeHex(p.buttonTextHex, "#121212"),
            "--reader-bookmark-bg" to normalizeHex(p.bookmarkHighlightHex, "#2E5936"),
            "--reader-font-family" to p.fontFamily.ifBlank { "Roboto" },
            "--reader-font-size" to "${p.fontSizePx.coerceIn(10, 42)}px",
            "--reader-line-height" to lineHeightStr,
            "--reader-padding-h" to "${p.paddingHorizontalPx.coerceIn(0, 72)}px",
            "--reader-padding-v" to "${p.paddingVerticalPx.coerceIn(0, 72)}px",
            "--reader-paragraph-margin" to "${p.paragraphMarginPx.coerceIn(0, 40)}px",
            "--reader-paragraph-indent" to indentStr,
            "--reader-text-align" to p.textAlign.ifBlank { "justify" },
            "--reader-hyphens" to hyphensVal
        )

        val rootRegex = Regex(""":root\s*\{[^}]*\}""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        val rootMatch = rootRegex.find(existingCss)
        if (rootMatch == null) {
            val base = buildCss(p)
            return if (existingCss.isBlank()) base else "$base\n\n$existingCss"
        }

        var updatedRoot = rootMatch.value
        val missing = mutableListOf<String>()
        for ([key, value] in vars) {
            val varRegex = Regex("""(${Regex.escape(key)}\s*:\s*)([^;}\n]+)""", RegexOption.IGNORE_CASE)
            val m = varRegex.find(updatedRoot)
            if (m != null) {
                updatedRoot = updatedRoot.replaceRange(m.range, "${m.groupValues[1]}$value")
            } else {
                missing.add("    $key: $value;")
            }
        }
        if (missing.isNotEmpty()) {
            val insertIdx = updatedRoot.lastIndexOf('}')
            if (insertIdx >= 0) {
                updatedRoot = updatedRoot.substring(0, insertIdx).trimEnd() + "\n" +
                    missing.joinToString("\n") + "\n}"
            }
        }

        return existingCss.replaceRange(rootMatch.range, updatedRoot)
    }

    fun parseHexColor(raw: String): Long? {
        val clean = raw.trim().removePrefix("#")
        return when (clean.length) {
            6 -> clean.toLongOrNull(16)?.let { 0xFF000000L or it }
            8 -> clean.toLongOrNull(16)
            else -> null
        }
    }

    fun Long.toHexString(): String = String.format(Locale.US, "#%06X", this and 0xFFFFFFL)

    private fun normalizeHex(raw: String, fallback: String): String {
        val parsed = parseHexColor(raw) ?: return fallback
        return parsed.toHexString()
    }

    private fun extractNumber(raw: String): Double? =
        Regex("""-?\d+(?:\.\d+)?""").find(raw)?.value?.toDoubleOrNull()
}
