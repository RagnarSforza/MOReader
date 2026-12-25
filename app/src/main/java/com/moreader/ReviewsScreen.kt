package com.moreader

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moreader.core.ReviewPlugin
import com.moreader.core.ReviewRecord
import com.moreader.core.ReviewTargetType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReviewsScreen(ctx: PluginScreenContext) {
    val bg = Color(ctx.tokens.background)
    val fg = Color(ctx.tokens.textPrimary)
    val fgSecondary = Color(ctx.tokens.textSecondary)
    val accent = Color(ctx.tokens.accent)
    val scope = rememberCoroutineScope()

    val reviewPlugin = remember(ctx.plugin, ctx.host) {
        (ctx.plugin as? ReviewPlugin) ?: ctx.host.getActiveReviewPlugin()
    }

    var searchQuery by remember { mutableStateOf("") }
    var filterType by remember { mutableStateOf<ReviewTargetType?>(null) }
    var reviews by remember { mutableStateOf<List<ReviewRecord>>(emptyList()) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var editorTarget by remember { mutableStateOf<ReviewEditorTarget?>(null) }

    LaunchedEffect(reviewPlugin, searchQuery, refreshTick) {
        val plugin = reviewPlugin ?: return@LaunchedEffect
        reviews = withContext(Dispatchers.IO) {
            if (searchQuery.isBlank()) plugin.getAllReviews()
            else plugin.searchReviews(searchQuery)
        }
    }

    val displayed = remember(reviews, filterType) {
        if (filterType == null) reviews else reviews.filter { it.targetType == filterType }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(bg)
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        AppTopBar(
            title = stringResource(R.string.reviews_title),
            tokens = ctx.tokens,
            host = ctx.host,
            registry = ctx.registry,
            currentRoute = ctx.currentRoute,
            onNavigate = ctx.onNavigate,
            onBack = ctx.onBackToShelf,
            actions = {
                if (reviewPlugin != null) {
                    Text(
                        text = stringResource(R.string.settings_add_plus),
                        color = accent,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clickable { editorTarget = ReviewEditorTarget() }
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
        )

        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = { Text(stringResource(R.string.reviews_search_hint)) },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp, bottom = 8.dp)
        )

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 10.dp)
        ) {
            val allOptions = listOf(
                null to stringResource(R.string.reviews_filter_all),
                ReviewTargetType.BOOK to stringResource(R.string.reviews_type_book),
                ReviewTargetType.SERIES to stringResource(R.string.reviews_type_series),
                ReviewTargetType.AUTHOR to stringResource(R.string.reviews_type_author)
            )
            allOptions.forEach { [type, label] ->
                val selected = filterType == type
                val shape = RoundedCornerShape(8.dp)
                Text(
                    text = label,
                    color = if (selected) accent else fg.copy(alpha = 0.85f),
                    fontSize = 13.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    modifier = Modifier
                        .clip(shape)
                        .background(if (selected) accent.copy(alpha = 0.16f) else fg.copy(alpha = 0.06f))
                        .border(1.dp, if (selected) accent else fg.copy(alpha = 0.16f), shape)
                        .clickable { filterType = type }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        }

        if (displayed.isEmpty()) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                Text(
                    text = stringResource(R.string.reviews_empty),
                    color = fgSecondary,
                    fontSize = 14.sp,
                    modifier = Modifier.padding(24.dp)
                )
            }
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                items(displayed, key = { it.id }) { review ->
                    ReviewCardItem(
                        review = review,
                        tokens = ctx.tokens,
                        showTargetHeader = true,
                        onEdit = {
                            editorTarget = ReviewEditorTarget(
                                bookId = review.bookId,
                                bookTitle = review.bookTitle,
                                authors = listOfNotNull(review.authorName),
                                seriesName = review.seriesName,
                                initialType = review.targetType,
                                editingReview = review
                            )
                        },
                        onDelete = {
                            val plugin = reviewPlugin ?: return@ReviewCardItem
                            scope.launch {
                                withContext(Dispatchers.IO) { plugin.deleteReview(review.id) }
                                refreshTick++
                            }
                        }
                    )
                }
            }
        }
    }

    editorTarget?.let { target ->
        ReviewEditorDialog(
            target = target,
            tokens = ctx.tokens,
            onSave = { record ->
                val plugin = reviewPlugin ?: return@ReviewEditorDialog
                scope.launch {
                    withContext(Dispatchers.IO) { plugin.saveReview(record) }
                    editorTarget = null
                    refreshTick++
                }
            },
            onDelete = target.editingReview?.let { existing ->
                {
                    val plugin = reviewPlugin ?: return@let
                    scope.launch {
                        withContext(Dispatchers.IO) { plugin.deleteReview(existing.id) }
                        editorTarget = null
                        refreshTick++
                    }
                }
            },
            onDismiss = { editorTarget = null }
        )
    }
}
