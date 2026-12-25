package com.moreader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moreader.core.BookDocument
import com.moreader.core.PluginHost
import com.moreader.core.ThemeTokens
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderOverlay(
    visible: Boolean,
    bookTitle: String,
    bookAuthors: String,
    document: BookDocument,
    currentChapterIndex: Int,
    currentPageIndex: Int,
    totalPagesInChapter: Int,
    currentPercent: Int,
    measuredChapterPages: Map<Int, Int>,
    tokens: ThemeTokens,
    host: PluginHost,
    registry: PluginScreenRegistry,
    currentRoute: AppRoute,
    applyStatusBarPadding: Boolean,
    applyNavigationBarPadding: Boolean,
    onDismiss: () -> Unit,
    onBackToShelf: () -> Unit,
    onToggleDarkLight: () -> Unit,
    onNavigate: (AppRoute) -> Unit,
    onSeekTo: (BookSeekTarget) -> Unit,
    onOpenBookmarks: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val overlaySurface = Color(tokens.surface).copy(alpha = 0.96f)
    val textPrimary = Color(tokens.textPrimary)
    val textSecondary = Color(tokens.textSecondary)
    val accent = Color(tokens.accent)
    val dividerColor = textSecondary.copy(alpha = 0.20f)

    var scrubbingFraction by remember(document) { mutableStateOf<Float?>(null) }
    LaunchedEffect(visible) {
        if (!visible) {
            scrubbingFraction = null
        }
    }

    val liveSummary = remember(
        document,
        currentChapterIndex,
        currentPageIndex,
        totalPagesInChapter,
        measuredChapterPages
    ) {
        estimateBookPageSummary(
            document = document,
            chapterIndex = currentChapterIndex,
            pageIndex = currentPageIndex,
            totalPagesInChapter = totalPagesInChapter,
            measuredChapterPages = measuredChapterPages
        )
    }

    val previewTarget = remember(
        scrubbingFraction,
        document,
        currentChapterIndex,
        totalPagesInChapter,
        measuredChapterPages
    ) {
        scrubbingFraction?.let { fraction ->
            resolveBookSeekTarget(
                document = document,
                fraction = fraction,
                currentChapterIndex = currentChapterIndex,
                currentTotalPagesInChapter = totalPagesInChapter,
                measuredChapterPages = measuredChapterPages
            )
        }
    }

    val displayedFraction = (scrubbingFraction ?: (currentPercent.coerceIn(0, 100) / 100f)).coerceIn(0f, 1f)
    val displayedPercent = previewTarget?.progressPercent ?: currentPercent.coerceIn(0, 100)
    val displayedPage = previewTarget?.estimatedBookPage ?: liveSummary.currentBookPage
    val displayedTotalPages = previewTarget?.totalBookPages ?: liveSummary.totalBookPages
    val displayedChapterIndex = previewTarget?.chapterIndex ?: liveSummary.chapterIndex
    val displayedChapterCount = previewTarget?.chapterCount ?: liveSummary.chapterCount
    val displayedChapterTitle = previewTarget?.chapterTitle
        ?: document.chapters.getOrNull(liveSummary.chapterIndex)?.title?.trim()?.ifBlank { null }

    Box(modifier = modifier.fillMaxSize()) {
        if (visible) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .semantics { testTag = "reader_overlay_scrim" }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismiss
                    )
            )
        }

        // Верхняя панель оверлея: назад, название, автор, быстрое переключение темы, меню
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn() + slideInVertically { -it },
            exit = fadeOut() + slideOutVertically { -it },
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(overlaySurface)
                    .then(if (applyStatusBarPadding) Modifier.statusBarsPadding() else Modifier)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    )
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    val backDesc = stringResource(R.string.reader_overlay_back)
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .semantics {
                                contentDescription = backDesc
                                role = Role.Button
                            }
                            .clickable(onClick = onBackToShelf)
                    ) {
                        Text(
                            text = "←",
                            color = accent,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = bookTitle,
                            color = textPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (bookAuthors.isNotBlank()) {
                            Text(
                                text = bookAuthors,
                                color = textSecondary,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    ThemeQuickToggleButton(
                        isDark = tokens.isDark,
                        iconColor = accent,
                        bgColor = Color(tokens.background).copy(alpha = 0.45f),
                        borderColor = accent.copy(alpha = 0.45f),
                        onClick = onToggleDarkLight
                    )

                    val bookMenuItems = if (onOpenBookmarks != null) {
                        listOf(
                            TopBarMenuItem(
                                label = stringResource(R.string.reader_bookmarks),
                                onClick = onOpenBookmarks
                            )
                        )
                    } else {
                        emptyList()
                    }
                    AppNavigationMenuButton(
                        tokens = tokens,
                        host = host,
                        registry = registry,
                        currentRoute = currentRoute,
                        isReading = true,
                        onOpenActiveBook = onDismiss,
                        onNavigate = onNavigate,
                        extraMenuItems = bookMenuItems
                    )
                }

                HorizontalDivider(color = dividerColor, thickness = 1.dp)
            }
        }

        // Нижняя панель оверлея: крупный интерактивный прогресс-бар со слайдером над экшн-баром
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn() + slideInVertically { it },
            exit = fadeOut() + slideOutVertically { it },
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(overlaySurface)
                    .then(if (applyNavigationBarPadding) Modifier.navigationBarsPadding() else Modifier)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    )
            ) {
                HorizontalDivider(color = dividerColor, thickness = 1.dp)

                Column(
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            if (!displayedChapterTitle.isNullOrBlank()) {
                                Text(
                                    text = displayedChapterTitle,
                                    color = textPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            val positionText = if (displayedChapterCount > 1) {
                                val chapterLabel = stringResource(
                                    R.string.reader_chapter_label,
                                    displayedChapterIndex + 1,
                                    displayedChapterCount
                                )
                                "$displayedPage / $displayedTotalPages · $chapterLabel"
                            } else {
                                "$displayedPage / $displayedTotalPages"
                            }
                            Text(
                                text = positionText,
                                color = textSecondary,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Text(
                            text = "$displayedPercent%",
                            color = accent,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    val sliderState = rememberSliderState(
                        value = displayedFraction,
                        trackRange = 0f..1f
                    )
                    LaunchedEffect(displayedFraction, scrubbingFraction) {
                        if (scrubbingFraction == null) {
                            sliderState.value = displayedFraction
                        }
                    }

                    Slider(
                        state = sliderState,
                        onValueChange = { fraction ->
                            val clamped = fraction.coerceIn(0f, 1f)
                            sliderState.value = clamped
                            scrubbingFraction = clamped
                        },
                        onValueChangeFinished = {
                            val finalFraction = (scrubbingFraction ?: sliderState.value).coerceIn(0f, 1f)
                            scrubbingFraction = null
                            val target = resolveBookSeekTarget(
                                document = document,
                                fraction = finalFraction,
                                currentChapterIndex = currentChapterIndex,
                                currentTotalPagesInChapter = totalPagesInChapter,
                                measuredChapterPages = measuredChapterPages
                            )
                            onSeekTo(target)
                        },
                        colors = SliderDefaults.colors(
                            thumbColor = accent,
                            activeTrackColor = accent,
                            inactiveTrackColor = textSecondary.copy(alpha = 0.28f)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics { testTag = "reader_progress_slider" }
                    )
                }
            }
        }
    }
}

@Composable
private fun ThemeQuickToggleButton(
    isDark: Boolean,
    iconColor: Color,
    bgColor: Color,
    borderColor: Color,
    onClick: () -> Unit
) {
    val description = stringResource(
        if (isDark) R.string.reader_switch_to_light else R.string.reader_switch_to_dark
    )

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(38.dp)
            .clip(CircleShape)
            .background(bgColor)
            .border(1.dp, borderColor, CircleShape)
            .semantics {
                contentDescription = description
                role = Role.Button
            }
            .clickable(onClick = onClick)
    ) {
        Canvas(
            modifier = Modifier
                .size(20.dp)
                .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
        ) {
            val cx = size.width / 2f
            val cy = size.height / 2f
            if (isDark) {
                // Иконка солнца — переключение на светлую тему
                val innerRadius = size.minDimension * 0.23f
                val rayStart = size.minDimension * 0.34f
                val rayEnd = size.minDimension * 0.46f
                drawCircle(
                    color = iconColor,
                    radius = innerRadius,
                    center = Offset(cx, cy)
                )
                val strokeWidth = size.minDimension * 0.09f
                for (i in 0 until 8) {
                    val angle = i * (PI / 4.0)
                    val dx = cos(angle).toFloat()
                    val dy = sin(angle).toFloat()
                    drawLine(
                        color = iconColor,
                        start = Offset(cx + dx * rayStart, cy + dy * rayStart),
                        end = Offset(cx + dx * rayEnd, cy + dy * rayEnd),
                        strokeWidth = strokeWidth,
                        cap = StrokeCap.Round
                    )
                }
            } else {
                // Иконка полумесяца — переключение на тёмную тему
                val moonRadius = size.minDimension * 0.36f
                drawCircle(
                    color = iconColor,
                    radius = moonRadius,
                    center = Offset(cx, cy)
                )
                drawCircle(
                    color = Color.Transparent,
                    radius = moonRadius * 0.85f,
                    center = Offset(cx + moonRadius * 0.44f, cy - moonRadius * 0.30f),
                    blendMode = BlendMode.Clear
                )
            }
        }
    }
}
