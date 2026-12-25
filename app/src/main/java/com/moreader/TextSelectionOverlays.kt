package com.moreader

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moreader.core.BookmarkRecord
import com.moreader.core.TextActionPlugin
import com.moreader.core.ThemeTokens
import com.moreader.core.TranslationResult
import com.moreader.plugin.renderer.webview.ReaderTextSelection
import kotlin.math.roundToInt

@Composable
fun resolveTextActionLabel(action: TextActionPlugin): String = when (action.labelKey) {
    "text_action_bookmark" -> stringResource(R.string.text_action_bookmark)
    "text_action_translate" -> stringResource(R.string.text_action_translate)
    "text_action_copy" -> stringResource(R.string.text_action_copy)
    else -> action.name
}

/**
 * Плавающая строчка с иконками плагинов работы с выделенным текстом.
 */
@Composable
fun TextSelectionContextMenu(
    selection: ReaderTextSelection,
    actions: List<TextActionPlugin>,
    tokens: ThemeTokens,
    onActionClick: (TextActionPlugin) -> Unit,
    modifier: Modifier = Modifier
) {
    if (actions.isEmpty()) return

    val surface = Color(tokens.surface)
    val accent = Color(tokens.accent)
    val textPrimary = Color(tokens.textPrimary)
    val density = LocalDensity.current

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val maxWidthPx = with(density) { maxWidth.toPx() }
        val maxHeightPx = with(density) { maxHeight.toPx() }
        val menuHeightPx = with(density) { 48.dp.toPx() }
        val marginPx = with(density) { 12.dp.toPx() }
        val gapPx = with(density) { 14.dp.toPx() }
        val handleAllowancePx = with(density) { 28.dp.toPx() }
        val estimatedWidthPx = with(density) { (actions.size * 48 + 16).dp.toPx() }

        val targetX = (selection.anchorCenterX - estimatedWidthPx / 2f)
            .coerceIn(marginPx, (maxWidthPx - estimatedWidthPx - marginPx).coerceAtLeast(marginPx))

        val aboveY = selection.anchorTopY - menuHeightPx - gapPx
        val belowY = selection.anchorBottomY + handleAllowancePx
        val targetY = when {
            aboveY >= marginPx -> aboveY
            belowY + menuHeightPx <= maxHeightPx - marginPx -> belowY
            else -> marginPx
        }

        val shape = RoundedCornerShape(24.dp)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier
                .offset { IntOffset(targetX.roundToInt(), targetY.roundToInt()) }
                .shadow(elevation = 8.dp, shape = shape)
                .clip(shape)
                .background(surface)
                .border(1.dp, accent.copy(alpha = 0.40f), shape)
                .padding(horizontal = 8.dp, vertical = 4.dp)
                .semantics { testTag = "text_selection_context_menu" }
        ) {
            actions.forEach { action ->
                val label = resolveTextActionLabel(action)
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .semantics {
                            contentDescription = label
                            role = Role.Button
                            testTag = "text_action_${action.actionId}"
                        }
                        .clickable { onActionClick(action) }
                ) {
                    TextActionIcon(
                        iconKey = action.iconKey,
                        tint = accent,
                        fallbackTint = textPrimary,
                        fallbackLetter = label.take(1).uppercase()
                    )
                }
            }
        }
    }
}

@Composable
private fun TextActionIcon(
    iconKey: String,
    tint: Color,
    fallbackTint: Color,
    fallbackLetter: String
) {
    when (iconKey) {
        "bookmark" -> {
            Canvas(modifier = Modifier.size(20.dp)) {
                val w = size.width
                val h = size.height
                val path = Path().apply {
                    moveTo(w * 0.24f, h * 0.14f)
                    lineTo(w * 0.76f, h * 0.14f)
                    lineTo(w * 0.76f, h * 0.88f)
                    lineTo(w * 0.50f, h * 0.70f)
                    lineTo(w * 0.24f, h * 0.88f)
                    close()
                }
                drawPath(
                    path = path,
                    color = tint,
                    style = Stroke(
                        width = w * 0.10f,
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                )
            }
        }
        "translate" -> {
            Canvas(modifier = Modifier.size(20.dp)) {
                val w = size.width
                val h = size.height
                val stroke = Stroke(width = w * 0.09f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                // Верхняя горизонталь + штрих и дуги символа перевода
                drawLine(tint, Offset(w * 0.14f, h * 0.24f), Offset(w * 0.62f, h * 0.24f), strokeWidth = stroke.width, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.38f, h * 0.12f), Offset(w * 0.38f, h * 0.24f), strokeWidth = stroke.width, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.50f, h * 0.24f), Offset(w * 0.20f, h * 0.64f), strokeWidth = stroke.width, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.26f, h * 0.34f), Offset(w * 0.50f, h * 0.58f), strokeWidth = stroke.width, cap = StrokeCap.Round)
                // Латинская 'A' справа снизу
                val aPath = Path().apply {
                    moveTo(w * 0.54f, h * 0.88f)
                    lineTo(w * 0.72f, h * 0.42f)
                    lineTo(w * 0.90f, h * 0.88f)
                }
                drawPath(aPath, color = tint, style = stroke)
                drawLine(tint, Offset(w * 0.60f, h * 0.74f), Offset(w * 0.84f, h * 0.74f), strokeWidth = stroke.width, cap = StrokeCap.Round)
            }
        }
        "copy" -> {
            Canvas(modifier = Modifier.size(20.dp)) {
                val w = size.width
                val h = size.height
                val stroke = Stroke(width = w * 0.09f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                // Задний лист
                drawRoundRect(
                    color = tint.copy(alpha = 0.75f),
                    topLeft = Offset(w * 0.16f, h * 0.12f),
                    size = Size(w * 0.52f, h * 0.62f),
                    cornerRadius = CornerRadius(w * 0.08f, w * 0.08f),
                    style = stroke
                )
                // Передний лист
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.34f, h * 0.28f),
                    size = Size(w * 0.52f, h * 0.62f),
                    cornerRadius = CornerRadius(w * 0.08f, w * 0.08f),
                    style = stroke
                )
            }
        }
        else -> {
            Text(
                text = fallbackLetter,
                color = fallbackTint,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

/**
 * Двухшаговый оверлей удаления закладки при тапе на подсвеченный текст закладки:
 * 1) Показ цитаты + кнопка «Удалить закладку».
 * 2) После нажатия — подтверждение удаления.
 */
@Composable
fun BookmarkDeleteOverlay(
    bookmark: BookmarkRecord,
    tokens: ThemeTokens,
    onConfirmDelete: () -> Unit,
    onDismiss: () -> Unit
) {
    val surface = Color(tokens.surface)
    val textPrimary = Color(tokens.textPrimary)
    val textSecondary = Color(tokens.textSecondary)
    val accent = Color(tokens.accent)
    val errorColor = Color(tokens.error)
    var awaitingConfirmation by remember(bookmark.id) { mutableStateOf(false) }

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.45f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss
            )
            .padding(24.dp)
            .semantics { testTag = "bookmark_delete_overlay" }
    ) {
        val shape = RoundedCornerShape(14.dp)
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(surface)
                .border(1.dp, accent.copy(alpha = 0.35f), shape)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
                .padding(18.dp)
        ) {
            Text(
                text = if (awaitingConfirmation) {
                    stringResource(R.string.bookmark_delete_confirm_title)
                } else {
                    stringResource(R.string.text_action_bookmark)
                },
                color = textPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold
            )

            Text(
                text = "«${bookmark.text}»",
                color = textSecondary,
                fontSize = 13.sp,
                fontStyle = FontStyle.Italic,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis
            )

            if (!bookmark.note.isNullOrBlank()) {
                Text(
                    text = bookmark.note.orEmpty(),
                    color = textPrimary,
                    fontSize = 13.sp,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                TextButton(onClick = onDismiss) {
                    Text(
                        text = stringResource(R.string.action_cancel),
                        color = textSecondary
                    )
                }
                if (!awaitingConfirmation) {
                    TextButton(
                        onClick = { awaitingConfirmation = true },
                        modifier = Modifier.semantics { testTag = "bookmark_delete_step1" }
                    ) {
                        Text(
                            text = stringResource(R.string.bookmark_delete_action),
                            color = errorColor,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                } else {
                    TextButton(
                        onClick = onConfirmDelete,
                        modifier = Modifier.semantics { testTag = "bookmark_delete_confirm" }
                    ) {
                        Text(
                            text = stringResource(R.string.bookmark_delete_confirm_action),
                            color = errorColor,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

data class TranslationOverlayState(
    val originalText: String,
    val isLoading: Boolean = false,
    val result: TranslationResult? = null,
    val error: String? = null
)

/**
 * Оверлей отображения результата перевода.
 */
@Composable
fun TranslationOverlay(
    state: TranslationOverlayState,
    tokens: ThemeTokens,
    onCopyTranslation: (String) -> Unit,
    onRetry: () -> Unit,
    onDismiss: () -> Unit
) {
    val surface = Color(tokens.surface)
    val textPrimary = Color(tokens.textPrimary)
    val textSecondary = Color(tokens.textSecondary)
    val accent = Color(tokens.accent)
    val errorColor = Color(tokens.error)

    Box(
        contentAlignment = Alignment.BottomCenter,
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.45f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss
            )
            .semantics { testTag = "translation_overlay" }
    ) {
        val shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp)
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(surface)
                .border(1.dp, accent.copy(alpha = 0.30f), shape)
                .navigationBarsPadding()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
                .padding(horizontal = 18.dp, vertical = 14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.translation_title),
                        color = textPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    state.result?.let { res ->
                        val fromLang = (res.detectedSourceLang ?: res.sourceLang).uppercase()
                        val toLang = res.targetLang.uppercase()
                        Text(
                            text = "$fromLang → $toLang · ${res.engineName}",
                            color = accent,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
                Text(
                    text = "✕",
                    color = textSecondary,
                    fontSize = 18.sp,
                    modifier = Modifier
                        .clickable(onClick = onDismiss)
                        .padding(6.dp)
                )
            }

            HorizontalDivider(color = textSecondary.copy(alpha = 0.18f))

            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 320.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                when {
                    state.isLoading -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.padding(vertical = 12.dp)
                        ) {
                            CircularProgressIndicator(
                                color = accent,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = stringResource(R.string.translation_loading),
                                color = textSecondary,
                                fontSize = 14.sp
                            )
                        }
                    }
                    state.error != null -> {
                        Text(
                            text = state.error,
                            color = errorColor,
                            fontSize = 14.sp
                        )
                    }
                    state.result != null -> {
                        Text(
                            text = state.result.translatedText,
                            color = textPrimary,
                            fontSize = 16.sp,
                            lineHeight = 22.sp
                        )
                    }
                }

                HorizontalDivider(color = textSecondary.copy(alpha = 0.14f))
                Text(
                    text = "${stringResource(R.string.translation_original)}: ${state.originalText}",
                    color = textSecondary,
                    fontSize = 12.sp,
                    fontStyle = FontStyle.Italic
                )
            }

            Row(
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (state.error != null) {
                    TextButton(onClick = onRetry) {
                        Text(text = stringResource(R.string.action_retry), color = accent)
                    }
                }
                val translated = state.result?.translatedText
                if (!translated.isNullOrBlank()) {
                    TextButton(onClick = { onCopyTranslation(translated) }) {
                        Text(text = stringResource(R.string.translation_copy), color = accent)
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text(text = stringResource(R.string.action_close), color = textSecondary)
                }
            }
        }
    }
}

/**
 * Экран-список закладок книги (CRUD):
 * - тап по закладке переносит на страницу с закладкой;
 * - редактирование заметки;
 * - удаление с подтверждением.
 */
@Composable
fun BookBookmarksOverlay(
    bookTitle: String,
    bookmarks: List<BookmarkRecord>,
    tokens: ThemeTokens,
    onBookmarkSelect: (BookmarkRecord) -> Unit,
    onUpdateNote: (BookmarkRecord, String?) -> Unit,
    onDeleteBookmark: (BookmarkRecord) -> Unit,
    onDismiss: () -> Unit
) {
    val bg = Color(tokens.background)
    val surface = Color(tokens.surface)
    val textPrimary = Color(tokens.textPrimary)
    val textSecondary = Color(tokens.textSecondary)
    val accent = Color(tokens.accent)
    val errorColor = Color(tokens.error)

    var editingNoteFor by remember { mutableStateOf<BookmarkRecord?>(null) }
    var noteDraft by remember { mutableStateOf("") }
    var deleteCandidate by remember { mutableStateOf<BookmarkRecord?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(bg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {}
            )
            .padding(horizontal = 16.dp)
            .semantics { testTag = "bookmarks_list_overlay" }
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp)
        ) {
            Text(
                text = "←",
                color = accent,
                fontSize = 24.sp,
                modifier = Modifier
                    .clickable(onClick = onDismiss)
                    .padding(end = 4.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${stringResource(R.string.reader_bookmarks)} (${bookmarks.size})",
                    color = textPrimary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (bookTitle.isNotBlank()) {
                    Text(
                        text = bookTitle,
                        color = textSecondary,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        if (bookmarks.isEmpty()) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.fillMaxSize()
            ) {
                Text(
                    text = stringResource(R.string.bookmarks_empty),
                    color = textSecondary,
                    fontSize = 14.sp,
                    modifier = Modifier.padding(horizontal = 24.dp)
                )
            }
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(bookmarks, key = { it.id }) { bm ->
                    val cardShape = RoundedCornerShape(10.dp)
                    Column(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(cardShape)
                            .background(surface)
                            .border(1.dp, textPrimary.copy(alpha = 0.10f), cardShape)
                            .clickable { onBookmarkSelect(bm) }
                            .padding(14.dp)
                    ) {
                        Text(
                            text = "«${bm.text}»",
                            color = textPrimary,
                            fontSize = 14.sp,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (!bm.note.isNullOrBlank()) {
                            Text(
                                text = bm.note.orEmpty(),
                                color = accent,
                                fontSize = 12.sp,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = stringResource(
                                    R.string.bookmark_location,
                                    bm.chapterIndex + 1,
                                    bm.pageIndex + 1
                                ),
                                color = textSecondary,
                                fontSize = 11.sp
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text(
                                    text = stringResource(R.string.bookmark_edit_note),
                                    color = accent,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier
                                        .clickable {
                                            editingNoteFor = bm
                                            noteDraft = bm.note.orEmpty()
                                        }
                                        .padding(vertical = 2.dp)
                                )
                                Text(
                                    text = stringResource(R.string.action_delete),
                                    color = errorColor,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier
                                        .clickable { deleteCandidate = bm }
                                        .padding(vertical = 2.dp)
                                )
                            }
                        }
                    }
                }
                item { Spacer(Modifier.height(16.dp)) }
            }
        }
    }

    editingNoteFor?.let { target ->
        AlertDialog(
            onDismissRequest = { editingNoteFor = null },
            containerColor = surface,
            title = {
                Text(text = stringResource(R.string.bookmark_edit_note), color = textPrimary)
            },
            text = {
                OutlinedTextField(
                    value = noteDraft,
                    onValueChange = { noteDraft = it },
                    label = { Text(stringResource(R.string.bookmark_note_label)) },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = textPrimary,
                        unfocusedTextColor = textPrimary,
                        focusedBorderColor = accent,
                        unfocusedBorderColor = textSecondary.copy(alpha = 0.45f),
                        focusedLabelColor = accent,
                        unfocusedLabelColor = textSecondary
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onUpdateNote(target, noteDraft.trim().ifBlank { null })
                        editingNoteFor = null
                    }
                ) {
                    Text(text = stringResource(R.string.action_save), color = accent)
                }
            },
            dismissButton = {
                TextButton(onClick = { editingNoteFor = null }) {
                    Text(text = stringResource(R.string.action_cancel), color = textSecondary)
                }
            }
        )
    }

    deleteCandidate?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteCandidate = null },
            containerColor = surface,
            title = {
                Text(text = stringResource(R.string.bookmark_delete_confirm_title), color = textPrimary)
            },
            text = {
                Text(
                    text = "«${target.text}»",
                    color = textSecondary,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteBookmark(target)
                        deleteCandidate = null
                    }
                ) {
                    Text(
                        text = stringResource(R.string.bookmark_delete_confirm_action),
                        color = errorColor,
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteCandidate = null }) {
                    Text(text = stringResource(R.string.action_cancel), color = textSecondary)
                }
            }
        )
    }
}
