package com.moreader

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.moreader.core.MatchedReviews
import com.moreader.core.ReviewRating
import com.moreader.core.ReviewRecord
import com.moreader.core.ReviewTargetType
import com.moreader.core.ThemeTokens
import java.text.DateFormat
import java.util.Date

@StringRes
fun ReviewRating.labelResId(): Int = when (this) {
    ReviewRating.EXCELLENT -> R.string.review_rating_excellent
    ReviewRating.GOOD -> R.string.review_rating_good
    ReviewRating.NORMAL -> R.string.review_rating_normal
    ReviewRating.BAD -> R.string.review_rating_bad
    ReviewRating.UNREADABLE -> R.string.review_rating_unreadable
}

fun ReviewRating.tintColor(tokens: ThemeTokens): Color = when (this) {
    ReviewRating.EXCELLENT, ReviewRating.GOOD -> Color(tokens.success)
    ReviewRating.NORMAL -> Color(tokens.accent)
    ReviewRating.BAD, ReviewRating.UNREADABLE -> Color(tokens.error)
}

@StringRes
fun ReviewTargetType.labelResId(): Int = when (this) {
    ReviewTargetType.BOOK -> R.string.reviews_type_book
    ReviewTargetType.SERIES -> R.string.reviews_type_series
    ReviewTargetType.AUTHOR -> R.string.reviews_type_author
}

data class ReviewEditorTarget(
    val bookId: String? = null,
    val bookTitle: String? = null,
    val authors: List<String> = emptyList(),
    val seriesName: String? = null,
    val initialType: ReviewTargetType = ReviewTargetType.BOOK,
    val editingReview: ReviewRecord? = null
)

@Composable
fun ReviewMatchBadge(
    matched: MatchedReviews,
    tokens: ThemeTokens,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    onClick: (() -> Unit)? = null
) {
    if (matched.isEmpty) return
    val rating = matched.primaryRating
    val badgeColor = rating?.tintColor(tokens) ?: Color(tokens.accent)
    val label = when {
        rating != null && compact -> "★ ${rating.score} (${matched.totalCount})"
        rating != null -> "★ ${stringResource(rating.labelResId())} (${matched.totalCount})"
        compact -> "✎ ${matched.totalCount}"
        else -> stringResource(R.string.review_badge_count, matched.totalCount)
    }

    val shape = RoundedCornerShape(10.dp)
    Text(
        text = label,
        color = badgeColor,
        fontSize = if (compact) 10.sp else 11.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .clip(shape)
            .background(badgeColor.copy(alpha = 0.14f))
            .border(1.dp, badgeColor.copy(alpha = 0.45f), shape)
            .let { base -> if (onClick != null) base.clickable(onClick = onClick) else base }
            .padding(horizontal = if (compact) 6.dp else 8.dp, vertical = if (compact) 2.dp else 3.dp)
    )
}

@Composable
fun ReviewCardItem(
    review: ReviewRecord,
    tokens: ThemeTokens,
    modifier: Modifier = Modifier,
    showTargetHeader: Boolean = true,
    onEdit: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null
) {
    val surface = Color(tokens.surface)
    val fg = Color(tokens.textPrimary)
    val fgSecondary = Color(tokens.textSecondary)
    val accent = Color(tokens.accent)
    val errorColor = Color(tokens.error)
    val shape = RoundedCornerShape(10.dp)
    val dateLabel = remember(review.updatedAt) {
        DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(review.updatedAt))
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(surface)
            .border(1.dp, fg.copy(alpha = 0.12f), shape)
            .let { base -> if (onEdit != null) base.clickable(onClick = onEdit) else base }
            .padding(12.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = stringResource(review.targetType.labelResId()),
                    color = accent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(accent.copy(alpha = 0.14f))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )
                review.rating?.let { rating ->
                    val rColor = rating.tintColor(tokens)
                    Text(
                        text = "★ ${rating.score}/5 · ${stringResource(rating.labelResId())}",
                        color = rColor,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(rColor.copy(alpha = 0.14f))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
            Text(
                text = dateLabel,
                color = fgSecondary,
                fontSize = 11.sp
            )
        }

        if (showTargetHeader) {
            val primaryHeading = when (review.targetType) {
                ReviewTargetType.BOOK -> review.bookTitle.orEmpty()
                ReviewTargetType.SERIES -> review.seriesName.orEmpty()
                ReviewTargetType.AUTHOR -> review.authorName.orEmpty()
            }
            if (primaryHeading.isNotBlank()) {
                Text(
                    text = primaryHeading,
                    color = fg,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            val subline = when (review.targetType) {
                ReviewTargetType.BOOK -> listOfNotNull(
                    review.authorName?.takeIf { it.isNotBlank() },
                    review.seriesName?.takeIf { it.isNotBlank() }
                ).joinToString(" · ")
                ReviewTargetType.SERIES -> listOfNotNull(
                    review.authorName?.takeIf { it.isNotBlank() },
                    review.booksReadCount?.let { stringResource(R.string.review_books_read_badge, it) }
                ).joinToString(" · ")
                ReviewTargetType.AUTHOR -> ""
            }
            if (subline.isNotBlank()) {
                Text(
                    text = subline,
                    color = fgSecondary,
                    fontSize = 12.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        } else if (review.targetType == ReviewTargetType.SERIES && review.booksReadCount != null) {
            Text(
                text = stringResource(R.string.review_books_read_badge, review.booksReadCount!!),
                color = fgSecondary,
                fontSize = 12.sp
            )
        }

        if (review.text.isNotBlank()) {
            Text(
                text = review.text,
                color = fg,
                fontSize = 13.sp,
                lineHeight = 18.sp
            )
        }

        if (onEdit != null || onDelete != null) {
            Row(
                horizontalArrangement = Arrangement.End,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (onEdit != null) {
                    Text(
                        text = stringResource(R.string.review_editor_title_edit),
                        color = accent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clickable(onClick = onEdit)
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
                if (onDelete != null) {
                    Text(
                        text = stringResource(R.string.action_delete),
                        color = errorColor,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clickable(onClick = onDelete)
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun MatchedReviewsSection(
    matched: MatchedReviews,
    tokens: ThemeTokens,
    onAddReview: () -> Unit,
    onEditReview: (ReviewRecord) -> Unit,
    onDeleteReview: (ReviewRecord) -> Unit,
    modifier: Modifier = Modifier
) {
    val fg = Color(tokens.textPrimary)
    val fgSecondary = Color(tokens.textSecondary)
    val accent = Color(tokens.accent)

    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        HorizontalDivider(color = fg.copy(alpha = 0.12f))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = stringResource(R.string.review_matched_section, matched.totalCount),
                color = fg,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = "+ ${stringResource(R.string.shelf_book_review)}",
                color = accent,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clickable(onClick = onAddReview)
                    .padding(horizontal = 6.dp, vertical = 4.dp)
            )
        }

        if (matched.isEmpty) {
            Text(
                text = stringResource(R.string.review_no_matched),
                color = fgSecondary,
                fontSize = 12.sp
            )
        } else {
            matched.all.forEach { review ->
                ReviewCardItem(
                    review = review,
                    tokens = tokens,
                    showTargetHeader = true,
                    onEdit = { onEditReview(review) },
                    onDelete = { onDeleteReview(review) }
                )
            }
        }
    }
}

@Composable
fun MatchedReviewsDialog(
    title: String,
    matched: MatchedReviews,
    tokens: ThemeTokens,
    onAddReview: () -> Unit,
    onEditReview: (ReviewRecord) -> Unit,
    onDeleteReview: (ReviewRecord) -> Unit,
    onDismiss: () -> Unit
) {
    val surface = Color(tokens.surface)
    val fg = Color(tokens.textPrimary)
    val accent = Color(tokens.accent)

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = surface,
        titleContentColor = fg,
        textContentColor = fg,
        title = {
            Text(
                text = title,
                color = fg,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                matched.all.forEach { review ->
                    ReviewCardItem(
                        review = review,
                        tokens = tokens,
                        showTargetHeader = true,
                        onEdit = { onEditReview(review) },
                        onDelete = { onDeleteReview(review) }
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onAddReview) {
                Text(stringResource(R.string.shelf_book_review), color = accent)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_close), color = fg)
            }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReviewEditorDialog(
    target: ReviewEditorTarget,
    tokens: ThemeTokens,
    onSave: (ReviewRecord) -> Unit,
    onDelete: ((ReviewRecord) -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val editing = target.editingReview
    val surface = Color(tokens.surface)
    val fg = Color(tokens.textPrimary)
    val fgSecondary = Color(tokens.textSecondary)
    val accent = Color(tokens.accent)
    val errorColor = Color(tokens.error)

    val initialIsAuthor = (editing?.targetType ?: target.initialType) == ReviewTargetType.AUTHOR
    val initialWholeSeries = (editing?.targetType ?: target.initialType) == ReviewTargetType.SERIES

    var isAuthorTarget by remember(target) { mutableStateOf(initialIsAuthor) }
    var forWholeSeries by remember(target) { mutableStateOf(initialWholeSeries) }

    var bookTitle by remember(target) {
        mutableStateOf(editing?.bookTitle ?: target.bookTitle.orEmpty())
    }
    var seriesName by remember(target) {
        mutableStateOf(editing?.seriesName ?: target.seriesName.orEmpty())
    }
    var authorName by remember(target) {
        mutableStateOf(editing?.authorName ?: target.authors.firstOrNull().orEmpty())
    }
    var booksReadText by remember(target) {
        mutableStateOf(editing?.booksReadCount?.toString().orEmpty())
    }
    var selectedRating by remember(target) {
        mutableStateOf(editing?.rating)
    }
    var reviewText by remember(target) {
        mutableStateOf(editing?.text.orEmpty())
    }

    val effectiveType = when {
        isAuthorTarget -> ReviewTargetType.AUTHOR
        forWholeSeries -> ReviewTargetType.SERIES
        else -> ReviewTargetType.BOOK
    }

    val hasValidTarget = when (effectiveType) {
        ReviewTargetType.BOOK -> bookTitle.isNotBlank()
        ReviewTargetType.SERIES -> seriesName.isNotBlank()
        ReviewTargetType.AUTHOR -> authorName.isNotBlank()
    }
    val canSave = hasValidTarget && (reviewText.isNotBlank() || selectedRating != null)

    val dialogShape = RoundedCornerShape(20.dp)
    val scrollState = rememberScrollState()

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Box(
            contentAlignment = Alignment.TopCenter,
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .imePadding()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss
                )
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 520.dp)
                    .clip(dialogShape)
                    .background(surface)
                    .border(1.dp, fg.copy(alpha = 0.12f), dialogShape)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    )
                    .padding(horizontal = 20.dp, vertical = 16.dp)
            ) {
                Text(
                    text = stringResource(
                        if (editing == null) R.string.review_editor_title_new else R.string.review_editor_title_edit
                    ),
                    color = fg,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold
                )

                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(scrollState)
                ) {
                    // Выбор цели: Книга (с опцией «За всю серию») или Автор
                    Text(
                        text = stringResource(R.string.review_target_label),
                        color = fgSecondary,
                        fontSize = 12.sp
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        val bookSelected = !isAuthorTarget
                        ReviewChip(
                            label = stringResource(R.string.reviews_type_book),
                            selected = bookSelected,
                            accent = accent,
                            fg = fg,
                            onClick = { isAuthorTarget = false }
                        )
                        ReviewChip(
                            label = stringResource(R.string.reviews_type_author),
                            selected = isAuthorTarget,
                            accent = accent,
                            fg = fg,
                            onClick = { isAuthorTarget = true }
                        )
                    }

                    // Галочка «За всю серию» — доступна при оставлении отзыва для книги
                    if (!isAuthorTarget) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { forWholeSeries = !forWholeSeries }
                        ) {
                            Checkbox(
                                checked = forWholeSeries,
                                onCheckedChange = { forWholeSeries = it },
                                colors = CheckboxDefaults.colors(
                                    checkedColor = accent,
                                    uncheckedColor = fgSecondary,
                                    checkmarkColor = Color(tokens.buttonText)
                                )
                            )
                            Text(
                                text = stringResource(R.string.review_for_whole_series),
                                color = fg,
                                fontSize = 14.sp
                            )
                        }
                    }

                    when (effectiveType) {
                        ReviewTargetType.BOOK -> {
                            OutlinedTextField(
                                value = bookTitle,
                                onValueChange = { bookTitle = it },
                                label = { Text(stringResource(R.string.review_book_title_label)) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = authorName,
                                onValueChange = { authorName = it },
                                label = { Text(stringResource(R.string.review_author_name_label)) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        ReviewTargetType.SERIES -> {
                            OutlinedTextField(
                                value = seriesName,
                                onValueChange = { seriesName = it },
                                label = { Text(stringResource(R.string.review_series_name_label)) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = booksReadText,
                                onValueChange = { input -> booksReadText = input.filter { it.isDigit() }.take(4) },
                                label = { Text(stringResource(R.string.review_books_read_optional)) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = authorName,
                                onValueChange = { authorName = it },
                                label = { Text(stringResource(R.string.review_author_name_label)) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        ReviewTargetType.AUTHOR -> {
                            if (target.authors.size > 1) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    target.authors.forEach { candidate ->
                                        ReviewChip(
                                            label = candidate,
                                            selected = authorName == candidate,
                                            accent = accent,
                                            fg = fg,
                                            onClick = { authorName = candidate }
                                        )
                                    }
                                }
                            }
                            OutlinedTextField(
                                value = authorName,
                                onValueChange = { authorName = it },
                                label = { Text(stringResource(R.string.review_author_name_label)) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }

                    // Опциональная 5-балльная оценка
                    Text(
                        text = stringResource(R.string.review_rating_label),
                        color = fgSecondary,
                        fontSize = 12.sp
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        ReviewRating.entries.forEach { rating ->
                            val isSelected = selectedRating == rating
                            val ratingColor = rating.tintColor(tokens)
                            ReviewChip(
                                label = "${rating.score} · ${stringResource(rating.labelResId())}",
                                selected = isSelected,
                                accent = ratingColor,
                                fg = fg,
                                onClick = {
                                    selectedRating = if (isSelected) null else rating
                                }
                            )
                        }
                    }

                    // Фиксированная высота поля с собственным скроллом, чтобы модалка не прыгала при вводе текста
                    OutlinedTextField(
                        value = reviewText,
                        onValueChange = { reviewText = it },
                        label = { Text(stringResource(R.string.review_text_label)) },
                        placeholder = { Text(stringResource(R.string.review_text_placeholder)) },
                        singleLine = false,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(124.dp)
                    )
                }

                Row(
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    TextButton(onClick = onDismiss) {
                        Text(stringResource(R.string.action_cancel), color = fg)
                    }
                    if (editing != null && onDelete != null) {
                        TextButton(onClick = { onDelete(editing) }) {
                            Text(stringResource(R.string.action_delete), color = errorColor)
                        }
                    }
                    TextButton(
                        enabled = canSave,
                        onClick = {
                            val now = System.currentTimeMillis()
                            val record = ReviewRecord(
                                id = editing?.id.orEmpty(),
                                targetType = effectiveType,
                                bookTitle = if (effectiveType == ReviewTargetType.BOOK) bookTitle.trim() else null,
                                bookId = if (effectiveType == ReviewTargetType.BOOK) {
                                    editing?.bookId ?: target.bookId
                                } else {
                                    null
                                },
                                authorName = authorName.trim().ifBlank { null },
                                seriesName = if (effectiveType == ReviewTargetType.SERIES) {
                                    seriesName.trim()
                                } else {
                                    target.seriesName?.trim()?.ifBlank { null }
                                },
                                booksReadCount = if (effectiveType == ReviewTargetType.SERIES) {
                                    booksReadText.toIntOrNull()?.takeIf { it > 0 }
                                } else {
                                    null
                                },
                                rating = selectedRating,
                                text = reviewText.trim(),
                                createdAt = editing?.createdAt ?: now,
                                updatedAt = now
                            )
                            onSave(record)
                        }
                    ) {
                        Text(
                            text = stringResource(R.string.action_save),
                            color = if (canSave) accent else fgSecondary.copy(alpha = 0.5f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ReviewChip(
    label: String,
    selected: Boolean,
    accent: Color,
    fg: Color,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(8.dp)
    Text(
        text = label,
        color = if (selected) accent else fg.copy(alpha = 0.85f),
        fontSize = 12.sp,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        modifier = Modifier
            .clip(shape)
            .background(if (selected) accent.copy(alpha = 0.16f) else fg.copy(alpha = 0.06f))
            .border(1.dp, if (selected) accent else fg.copy(alpha = 0.16f), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp)
    )
}
