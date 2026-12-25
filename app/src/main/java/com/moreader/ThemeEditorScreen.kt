package com.moreader

import android.annotation.SuppressLint
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moreader.core.NotificationSettings
import com.moreader.core.ReaderCssCodec
import com.moreader.core.ReaderCssCodec.toHexString
import com.moreader.core.ReaderCssParams
import com.moreader.core.ThemeTokens
import java.util.Locale
import kotlin.math.roundToInt

private enum class ThemeEditorTab { UI, READER }
private enum class ReaderEditMode { PARAMS, RAW_CSS }

private data class ColorEditRequest(
    val title: String,
    val initialHex: String,
    val onApply: (String) -> Unit
)

@SuppressLint("LocalContextGetResourceValueCall")
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ThemeEditorContent(
    tokens: ThemeTokens,
    uiTokens: ThemeTokens = tokens,
    themeStore: ThemeStore,
    notifications: NotificationSettings,
    onThemeUpdated: (ThemeTokens) -> Unit,
    onThemeImported: (ThemeTokens) -> Unit,
    onThemeReset: () -> Unit
) {
    val context = LocalContext.current
    val surface = Color(uiTokens.surface)
    val fg = Color(uiTokens.textPrimary)
    val fgSecondary = Color(uiTokens.textSecondary)
    val accent = Color(uiTokens.accent)
    val btnText = Color(uiTokens.buttonText)

    var activeTab by remember { mutableStateOf(ThemeEditorTab.UI) }
    var readerMode by remember { mutableStateOf(ReaderEditMode.PARAMS) }
    var rawCssDraft by remember(tokens.id) { mutableStateOf(tokens.readerCss) }
    var colorDialog by remember { mutableStateOf<ColorEditRequest?>(null) }
    var editorMessage by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(tokens.readerCss, readerMode) {
        if (readerMode == ReaderEditMode.RAW_CSS) {
            rawCssDraft = tokens.readerCss
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(themeStore.exportThemeJson(tokens).toByteArray(Charsets.UTF_8))
                }
            }.onSuccess {
                if (notifications.canShowDownloadInfo) {
                    editorMessage = context.getString(R.string.theme_exported)
                }
            }.onFailure { err ->
                if (notifications.canShowErrors) {
                    editorMessage = ErrorLocalizer.format(context, err)
                }
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val raw = runCatching {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() }
            }.getOrNull()
            if (raw.isNullOrBlank()) {
                if (notifications.canShowErrors) {
                    editorMessage = context.getString(R.string.theme_import_error)
                }
                return@rememberLauncherForActivityResult
            }
            themeStore.importThemeJson(raw).fold(
                onSuccess = { imported ->
                    onThemeImported(imported)
                    if (notifications.canShowDownloadInfo) {
                        editorMessage = context.getString(R.string.theme_imported, imported.name)
                    }
                },
                onFailure = {
                    if (notifications.canShowErrors) {
                        editorMessage = context.getString(R.string.theme_import_error)
                    }
                }
            )
        }
    }

    // Верхняя строка: Export / Import / Reset
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        EditorActionChip(
            label = stringResource(R.string.theme_export_json),
            fg = accent,
            bg = accent.copy(alpha = 0.14f),
            border = accent.copy(alpha = 0.45f),
            onClick = { exportLauncher.launch("${tokens.id}_theme.json") }
        )
        EditorActionChip(
            label = stringResource(R.string.theme_import_json),
            fg = accent,
            bg = accent.copy(alpha = 0.14f),
            border = accent.copy(alpha = 0.45f),
            onClick = { importLauncher.launch(arrayOf("application/json", "text/*")) }
        )
        EditorActionChip(
            label = stringResource(R.string.theme_reset),
            fg = fgSecondary,
            bg = fg.copy(alpha = 0.06f),
            border = fg.copy(alpha = 0.18f),
            onClick = onThemeReset
        )
    }

    if (!notifications.hideAll) {
        editorMessage?.let { msg ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(accent.copy(alpha = 0.14f))
                    .border(1.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Text(text = msg, color = fg, fontSize = 13.sp, modifier = Modifier.weight(1f))
                Text(
                    text = "✕",
                    color = fgSecondary,
                    fontSize = 14.sp,
                    modifier = Modifier.clickable { editorMessage = null }.padding(4.dp)
                )
            }
        }
    }

    // Переключатель вкладок: Интерфейс | Чтение (CSS)
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        SegmentedTab(
            label = stringResource(R.string.theme_tab_ui),
            selected = activeTab == ThemeEditorTab.UI,
            accent = accent,
            btnText = btnText,
            fg = fg,
            surface = surface,
            modifier = Modifier.weight(1f),
            onClick = { activeTab = ThemeEditorTab.UI }
        )
        SegmentedTab(
            label = stringResource(R.string.theme_tab_reader),
            selected = activeTab == ThemeEditorTab.READER,
            accent = accent,
            btnText = btnText,
            fg = fg,
            surface = surface,
            modifier = Modifier.weight(1f),
            onClick = { activeTab = ThemeEditorTab.READER }
        )
    }

    when (activeTab) {
        ThemeEditorTab.UI -> {
            UiThemeEditorSection(
                tokens = tokens,
                surface = surface,
                fg = fg,
                fgSecondary = fgSecondary,
                accent = accent,
                onUpdate = onThemeUpdated,
                onPickColor = { colorDialog = it }
            )
        }
        ThemeEditorTab.READER -> {
            ReaderThemeEditorSection(
                tokens = tokens,
                mode = readerMode,
                rawCssDraft = rawCssDraft,
                surface = surface,
                fg = fg,
                fgSecondary = fgSecondary,
                accent = accent,
                btnText = btnText,
                onModeChange = { next ->
                    if (next == ReaderEditMode.RAW_CSS) {
                        rawCssDraft = tokens.readerCss
                    }
                    readerMode = next
                },
                onRawCssDraftChange = { rawCssDraft = it },
                onApplyRawCss = {
                    onThemeUpdated(tokens.copy(readerCss = rawCssDraft))
                },
                onParamsChange = { newParams ->
                    val updatedCss = ReaderCssCodec.applyParams(tokens.readerCss, newParams)
                    rawCssDraft = updatedCss
                    onThemeUpdated(tokens.copy(readerCss = updatedCss))
                },
                onPickColor = { colorDialog = it }
            )
        }
    }

    colorDialog?.let { req ->
        HexColorPickerDialog(
            title = req.title,
            initialHex = req.initialHex,
            onDismiss = { colorDialog = null },
            onConfirm = { hex ->
                req.onApply(hex)
                colorDialog = null
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UiThemeEditorSection(
    tokens: ThemeTokens,
    surface: Color,
    fg: Color,
    fgSecondary: Color,
    accent: Color,
    onUpdate: (ThemeTokens) -> Unit,
    onPickColor: (ColorEditRequest) -> Unit
) {
    val ui = tokens.ui

    EditorCard(title = stringResource(R.string.theme_colors), surface = surface, fg = fg, accent = accent) {
        val colorRows = listOf(
            Triple(stringResource(R.string.theme_color_bg), ui.background) { c: Long ->
                onUpdate(tokens.copy(ui = ui.copy(background = c)))
            },
            Triple(stringResource(R.string.theme_color_surface), ui.surface) { c: Long ->
                onUpdate(tokens.copy(ui = ui.copy(surface = c)))
            },
            Triple(stringResource(R.string.theme_color_text), ui.textPrimary) { c: Long ->
                onUpdate(tokens.copy(ui = ui.copy(textPrimary = c)))
            },
            Triple(stringResource(R.string.theme_color_text_secondary), ui.textSecondary) { c: Long ->
                onUpdate(tokens.copy(ui = ui.copy(textSecondary = c)))
            },
            Triple(stringResource(R.string.theme_color_button_bg), ui.buttonBackground) { c: Long ->
                onUpdate(tokens.copy(ui = ui.copy(buttonBackground = c)))
            },
            Triple(stringResource(R.string.theme_color_button_text), ui.buttonText) { c: Long ->
                onUpdate(tokens.copy(ui = ui.copy(buttonText = c)))
            },
            Triple(stringResource(R.string.theme_color_link), ui.link) { c: Long ->
                onUpdate(tokens.copy(ui = ui.copy(link = c)))
            },
            Triple(stringResource(R.string.theme_color_success), ui.success) { c: Long ->
                onUpdate(tokens.copy(ui = ui.copy(success = c)))
            },
            Triple(stringResource(R.string.theme_color_error), ui.error) { c: Long ->
                onUpdate(tokens.copy(ui = ui.copy(error = c)))
            }
        )

        colorRows.forEachIndexed { idx, [label, colorLong, apply] ->
            if (idx > 0) EditorDivider(fg)
            ColorSettingRow(
                label = label,
                hex = colorLong.toHexString(),
                fg = fg,
                fgSecondary = fgSecondary,
                onClick = {
                    onPickColor(
                        ColorEditRequest(label, colorLong.toHexString()) { newHex ->
                            ReaderCssCodec.parseHexColor(newHex)?.let(apply)
                        }
                    )
                }
            )
        }
    }

    EditorCard(title = stringResource(R.string.theme_typography), surface = surface, fg = fg, accent = accent) {
        Text(text = stringResource(R.string.theme_font_family), color = fg, fontSize = 14.sp)
        Spacer(Modifier.height(6.dp))
        val uiFonts = listOf("default", "sans-serif", "serif", "monospace")
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            uiFonts.forEach { family ->
                val selected = ui.fontFamily.equals(family, ignoreCase = true)
                EditorActionChip(
                    label = family,
                    fg = if (selected) accent else fg.copy(alpha = 0.8f),
                    bg = if (selected) accent.copy(alpha = 0.16f) else fg.copy(alpha = 0.06f),
                    border = if (selected) accent else fg.copy(alpha = 0.15f),
                    onClick = { onUpdate(tokens.copy(ui = ui.copy(fontFamily = family))) }
                )
            }
        }

        EditorDivider(fg)

        SliderSettingRow(
            label = stringResource(R.string.theme_font_scale),
            valueText = "${(ui.fontScale * 100).roundToInt()}%",
            value = ui.fontScale,
            valueRange = 0.85f..1.30f,
            steps = 8,
            fg = fg,
            accent = accent,
            onValueChange = { scaled ->
                val snapped = (scaled * 20f).roundToInt() / 20f
                onUpdate(tokens.copy(ui = ui.copy(fontScale = snapped.coerceIn(0.85f, 1.30f))))
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReaderThemeEditorSection(
    tokens: ThemeTokens,
    mode: ReaderEditMode,
    rawCssDraft: String,
    surface: Color,
    fg: Color,
    fgSecondary: Color,
    accent: Color,
    btnText: Color,
    onModeChange: (ReaderEditMode) -> Unit,
    onRawCssDraftChange: (String) -> Unit,
    onApplyRawCss: () -> Unit,
    onParamsChange: (ReaderCssParams) -> Unit,
    onPickColor: (ColorEditRequest) -> Unit
) {
    val params = remember(tokens.readerCss) { ReaderCssCodec.parseParams(tokens.readerCss) }

    // Переключатель: Параметры | CSS-код
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        EditorActionChip(
            label = stringResource(R.string.theme_mode_params),
            fg = if (mode == ReaderEditMode.PARAMS) accent else fgSecondary,
            bg = if (mode == ReaderEditMode.PARAMS) accent.copy(alpha = 0.16f) else fg.copy(alpha = 0.06f),
            border = if (mode == ReaderEditMode.PARAMS) accent else fg.copy(alpha = 0.15f),
            onClick = { onModeChange(ReaderEditMode.PARAMS) }
        )
        EditorActionChip(
            label = stringResource(R.string.theme_mode_css),
            fg = if (mode == ReaderEditMode.RAW_CSS) accent else fgSecondary,
            bg = if (mode == ReaderEditMode.RAW_CSS) accent.copy(alpha = 0.16f) else fg.copy(alpha = 0.06f),
            border = if (mode == ReaderEditMode.RAW_CSS) accent else fg.copy(alpha = 0.15f),
            onClick = { onModeChange(ReaderEditMode.RAW_CSS) }
        )
    }

    if (mode == ReaderEditMode.RAW_CSS) {
        EditorCard(title = stringResource(R.string.theme_mode_css), surface = surface, fg = fg, accent = accent) {
            OutlinedTextField(
                value = rawCssDraft,
                onValueChange = onRawCssDraftChange,
                textStyle = TextStyle(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    color = fg
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 260.dp, max = 420.dp)
            )
            Spacer(Modifier.height(10.dp))
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(accent)
                    .clickable(onClick = onApplyRawCss)
                    .padding(vertical = 12.dp)
            ) {
                Text(
                    text = stringResource(R.string.theme_apply_css),
                    color = btnText,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
        return
    }

    // Мини-превью режима чтения
    ReaderMiniPreview(params = params, fg = fg)

    // Цвета чтения (правят переменные в CSS)
    EditorCard(title = stringResource(R.string.theme_colors), surface = surface, fg = fg, accent = accent) {
        val rows = listOf(
            Triple(stringResource(R.string.theme_color_bg), params.backgroundHex) { hex: String ->
                onParamsChange(params.copy(backgroundHex = hex))
            },
            Triple(stringResource(R.string.theme_color_text), params.textHex) { hex: String ->
                onParamsChange(params.copy(textHex = hex))
            },
            Triple(stringResource(R.string.theme_color_link), params.linkHex) { hex: String ->
                onParamsChange(params.copy(linkHex = hex))
            },
            Triple(stringResource(R.string.theme_color_button_bg), params.buttonBgHex) { hex: String ->
                onParamsChange(params.copy(buttonBgHex = hex))
            },
            Triple(stringResource(R.string.theme_color_button_text), params.buttonTextHex) { hex: String ->
                onParamsChange(params.copy(buttonTextHex = hex))
            },
            Triple(stringResource(R.string.theme_color_bookmark_bg), params.bookmarkHighlightHex) { hex: String ->
                onParamsChange(params.copy(bookmarkHighlightHex = hex))
            }
        )
        rows.forEachIndexed { idx, [label, hex, apply] ->
            if (idx > 0) EditorDivider(fg)
            ColorSettingRow(
                label = label,
                hex = hex,
                fg = fg,
                fgSecondary = fgSecondary,
                onClick = { onPickColor(ColorEditRequest(label, hex, apply)) }
            )
        }
    }

    // Шрифты чтения
    EditorCard(title = stringResource(R.string.theme_typography), surface = surface, fg = fg, accent = accent) {
        Text(text = stringResource(R.string.theme_font_family), color = fg, fontSize = 14.sp)
        Spacer(Modifier.height(6.dp))
        val readerFonts = listOf("serif", "sans-serif", "monospace", "Georgia", "Roboto")
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            readerFonts.forEach { family ->
                val selected = params.fontFamily.equals(family, ignoreCase = true)
                EditorActionChip(
                    label = family,
                    fg = if (selected) accent else fg.copy(alpha = 0.8f),
                    bg = if (selected) accent.copy(alpha = 0.16f) else fg.copy(alpha = 0.06f),
                    border = if (selected) accent else fg.copy(alpha = 0.15f),
                    onClick = { onParamsChange(params.copy(fontFamily = family)) }
                )
            }
        }

        EditorDivider(fg)

        SliderSettingRow(
            label = stringResource(R.string.theme_font_size),
            valueText = "${params.fontSizePx}px",
            value = params.fontSizePx.toFloat(),
            valueRange = 12f..34f,
            steps = 21,
            fg = fg,
            accent = accent,
            onValueChange = { onParamsChange(params.copy(fontSizePx = it.roundToInt())) }
        )

        EditorDivider(fg)

        SliderSettingRow(
            label = stringResource(R.string.theme_line_height),
            valueText = String.format(Locale.US, "%.2f", params.lineHeight),
            value = params.lineHeight,
            valueRange = 1.0f..2.4f,
            steps = 27,
            fg = fg,
            accent = accent,
            onValueChange = {
                val snapped = (it * 20f).roundToInt() / 20f
                onParamsChange(params.copy(lineHeight = snapped))
            }
        )
    }

    // Отступы, выравнивание и переносы
    EditorCard(title = stringResource(R.string.theme_layout), surface = surface, fg = fg, accent = accent) {
        SliderSettingRow(
            label = stringResource(R.string.theme_padding_h),
            valueText = "${params.paddingHorizontalPx}px",
            value = params.paddingHorizontalPx.toFloat(),
            valueRange = 0f..56f,
            steps = 13,
            fg = fg,
            accent = accent,
            onValueChange = { onParamsChange(params.copy(paddingHorizontalPx = (it / 4f).roundToInt() * 4)) }
        )

        EditorDivider(fg)

        SliderSettingRow(
            label = stringResource(R.string.theme_padding_v),
            valueText = "${params.paddingVerticalPx}px",
            value = params.paddingVerticalPx.toFloat(),
            valueRange = 0f..56f,
            steps = 13,
            fg = fg,
            accent = accent,
            onValueChange = { onParamsChange(params.copy(paddingVerticalPx = (it / 4f).roundToInt() * 4)) }
        )

        EditorDivider(fg)

        SliderSettingRow(
            label = stringResource(R.string.theme_paragraph_margin),
            valueText = "${params.paragraphMarginPx}px",
            value = params.paragraphMarginPx.toFloat(),
            valueRange = 0f..28f,
            steps = 13,
            fg = fg,
            accent = accent,
            onValueChange = { onParamsChange(params.copy(paragraphMarginPx = (it / 2f).roundToInt() * 2)) }
        )

        EditorDivider(fg)

        SliderSettingRow(
            label = stringResource(R.string.theme_paragraph_indent),
            valueText = String.format(Locale.US, "%.1fem", params.paragraphIndentEm),
            value = params.paragraphIndentEm,
            valueRange = 0f..3.0f,
            steps = 14,
            fg = fg,
            accent = accent,
            onValueChange = {
                val snapped = (it * 5f).roundToInt() / 5f
                onParamsChange(params.copy(paragraphIndentEm = snapped))
            }
        )

        EditorDivider(fg)

        Text(text = stringResource(R.string.theme_text_align), color = fg, fontSize = 14.sp)
        Spacer(Modifier.height(6.dp))
        val alignOptions = listOf(
            "justify" to R.string.theme_align_justify,
            "left" to R.string.theme_align_left,
            "start" to R.string.theme_align_start,
            "right" to R.string.theme_align_right
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            alignOptions.forEach { [value, resId] ->
                val selected = params.textAlign.equals(value, ignoreCase = true)
                EditorActionChip(
                    label = stringResource(resId),
                    fg = if (selected) accent else fg.copy(alpha = 0.8f),
                    bg = if (selected) accent.copy(alpha = 0.16f) else fg.copy(alpha = 0.06f),
                    border = if (selected) accent else fg.copy(alpha = 0.15f),
                    onClick = { onParamsChange(params.copy(textAlign = value)) }
                )
            }
        }

        EditorDivider(fg)

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onParamsChange(params.copy(hyphenation = !params.hyphenation)) }
                .padding(vertical = 4.dp)
        ) {
            Text(text = stringResource(R.string.theme_hyphenation), color = fg, fontSize = 15.sp)
            Switch(
                checked = params.hyphenation,
                onCheckedChange = { onParamsChange(params.copy(hyphenation = it)) },
                colors = SwitchDefaults.colors(checkedThumbColor = accent, checkedTrackColor = accent.copy(alpha = 0.35f))
            )
        }
    }
}

@Composable
private fun ReaderMiniPreview(params: ReaderCssParams, fg: Color) {
    val bgColor = Color(ReaderCssCodec.parseHexColor(params.backgroundHex) ?: 0xFF121212L)
    val textColor = Color(ReaderCssCodec.parseHexColor(params.textHex) ?: 0xFFE0E0E0L)
    val linkColor = Color(ReaderCssCodec.parseHexColor(params.linkHex) ?: 0xFFBB86FCL)
    val composeFont = resolveComposeFontFamily(params.fontFamily)
    val align = when (params.textAlign) {
        "justify" -> TextAlign.Justify
        "right" -> TextAlign.Right
        else -> TextAlign.Start
    }
    val shape = RoundedCornerShape(10.dp)
    val padH = (params.paddingHorizontalPx * 0.75f).coerceIn(4f, 36f).dp
    val padV = (params.paddingVerticalPx * 0.75f).coerceIn(4f, 28f).dp

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(bgColor)
            .border(1.dp, fg.copy(alpha = 0.16f), shape)
            .padding(horizontal = padH, vertical = padV)
    ) {
        val indentSpaces = " ".repeat((params.paragraphIndentEm * 2f).roundToInt().coerceIn(0, 6))
        Text(
            text = indentSpaces + stringResource(R.string.theme_preview_sample),
            color = textColor,
            fontFamily = composeFont,
            fontSize = params.fontSizePx.coerceIn(12, 26).sp,
            lineHeight = (params.fontSizePx.coerceIn(12, 26) * params.lineHeight).sp,
            textAlign = align
        )
        Spacer(Modifier.height(params.paragraphMarginPx.coerceIn(2, 18).dp))
        Text(
            text = "https://moreader.app",
            color = linkColor,
            fontFamily = composeFont,
            fontSize = (params.fontSizePx.coerceIn(12, 24) - 2).coerceAtLeast(11).sp
        )
    }
}

@Composable
private fun ColorSettingRow(
    label: String,
    hex: String,
    fg: Color,
    fgSecondary: Color,
    onClick: () -> Unit
) {
    val swatchColor = Color(ReaderCssCodec.parseHexColor(hex) ?: 0xFF888888L)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp)
    ) {
        Text(text = label, color = fg, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(text = hex.uppercase(), color = fgSecondary, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(swatchColor)
                    .border(1.dp, fg.copy(alpha = 0.3f), RoundedCornerShape(6.dp))
            )
        }
    }
}

@Composable
private fun SliderSettingRow(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    fg: Color,
    accent: Color,
    onValueChange: (Float) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(text = label, color = fg, fontSize = 14.sp)
            Text(text = valueText, color = accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
        val coerced = value.coerceIn(valueRange.start, valueRange.endInclusive)
        val sliderState = remember(valueRange, steps) {
            SliderState(value = coerced, steps = steps, trackRange = valueRange)
        }
        LaunchedEffect(coerced) {
            if (sliderState.value != coerced) {
                sliderState.value = coerced
            }
        }
        Slider(
            state = sliderState,
            onValueChange = { newValue ->
                sliderState.value = newValue
                onValueChange(newValue)
            },
            colors = SliderDefaults.colors(
                thumbColor = accent,
                activeTrackColor = accent,
                inactiveTrackColor = fg.copy(alpha = 0.16f)
            )
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HexColorPickerDialog(
    title: String,
    initialHex: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var hexText by remember(initialHex) { mutableStateOf(initialHex.uppercase()) }
    val parsedColor = ReaderCssCodec.parseHexColor(hexText)
    val presets = listOf(
        "#121212", "#1E1E1E", "#000000", "#1A1D24",
        "#FAF8F5", "#FFFFFF", "#F4ECD8", "#E8E2D5",
        "#E4E4E7", "#DCDCDC", "#1C1B1F", "#3A3226",
        "#BB86FC", "#C4B5FD", "#4F46E5", "#3730A3",
        "#2E7D32", "#0277BD", "#D84315", "#8D6E63"
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(parsedColor ?: 0xFF888888L))
                            .border(1.dp, Color.Gray, RoundedCornerShape(8.dp))
                    )
                    OutlinedTextField(
                        value = hexText,
                        onValueChange = { hexText = it },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    presets.forEach { preset ->
                        val c = Color(ReaderCssCodec.parseHexColor(preset) ?: 0xFF000000L)
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(c)
                                .border(1.dp, Color.Gray.copy(alpha = 0.5f), RoundedCornerShape(6.dp))
                                .clickable { hexText = preset }
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = parsedColor != null,
                onClick = { parsedColor?.let { onConfirm(it.toHexString()) } }
            ) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        }
    )
}

@Composable
private fun EditorCard(
    title: String,
    surface: Color,
    fg: Color,
    accent: Color,
    content: @Composable () -> Unit
) {
    val shape = RoundedCornerShape(10.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(surface)
            .border(1.dp, fg.copy(alpha = 0.10f), shape)
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        Text(
            text = title,
            color = accent,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(bottom = 8.dp)
        )
        content()
    }
}

@Composable
private fun EditorDivider(fg: Color) {
    HorizontalDivider(color = fg.copy(alpha = 0.08f), modifier = Modifier.padding(vertical = 4.dp))
}

@Composable
private fun SegmentedTab(
    label: String,
    selected: Boolean,
    accent: Color,
    btnText: Color,
    fg: Color,
    surface: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(8.dp)
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .clip(shape)
            .background(if (selected) accent else surface)
            .border(1.dp, if (selected) accent else fg.copy(alpha = 0.14f), shape)
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp)
    ) {
        Text(
            text = label,
            color = if (selected) btnText else fg,
            fontSize = 14.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
        )
    }
}

@Composable
private fun EditorActionChip(
    label: String,
    fg: Color,
    bg: Color,
    border: Color,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(8.dp)
    Text(
        text = label,
        color = fg,
        fontSize = 13.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier
            .clip(shape)
            .background(bg)
            .border(1.dp, border, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp)
    )
}

fun resolveComposeFontFamily(name: String): FontFamily = when (name.trim().lowercase()) {
    "serif", "georgia" -> FontFamily.Serif
    "sans-serif", "roboto" -> FontFamily.SansSerif
    "monospace" -> FontFamily.Monospace
    else -> FontFamily.Default
}
