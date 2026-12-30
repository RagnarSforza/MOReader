package com.moreader

import android.content.Context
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moreader.core.StoragePlugin
import com.moreader.core.StorageRecord
import com.moreader.core.ThemeTokens
import com.moreader.core.TutorialStep
import com.moreader.core.TutorialStepId
import org.json.JSONArray
import org.json.JSONObject

class TutorialTargetRegistry {
    private val rects = mutableStateMapOf<String, Rect>()
    private val interactionCounts = mutableStateMapOf<String, Int>()

    fun update(id: String, rect: Rect) {
        if (rect.width > 0f && rect.height > 0f) {
            rects[id] = rect
        }
    }

    fun remove(id: String) {
        rects.remove(id)
    }

    fun get(id: String?): Rect? = if (id == null) null else rects[id]

    fun notifyInteraction(id: String) {
        interactionCounts[id] = (interactionCounts[id] ?: 0) + 1
    }

    fun interactionCount(id: String?): Int = if (id == null) 0 else (interactionCounts[id] ?: 0)

    fun clearInteractions() {
        interactionCounts.clear()
    }
}

val LocalTutorialTargets = compositionLocalOf<TutorialTargetRegistry?> { null }

@Composable
fun Modifier.tutorialTarget(id: String): Modifier {
    val registry = LocalTutorialTargets.current ?: return this
    DisposableEffect(registry, id) {
        onDispose { registry.remove(id) }
    }
    return this.onGloballyPositioned { coords ->
        if (coords.isAttached) {
            registry.update(id, coords.boundsInRoot())
        }
    }
}

@Composable
fun TutorialWelcomeDialog(
    tokens: ThemeTokens,
    onStartTutorial: () -> Unit,
    onAddFolders: () -> Unit,
    onImportBackup: () -> Unit,
    onDismissForever: () -> Unit
) {
    val surface = Color(tokens.surface)
    val fg = Color(tokens.textPrimary)
    val fgSecondary = Color(tokens.textSecondary)
    val accent = Color(tokens.accent)
    val btnFg = Color(tokens.buttonText)
    val errorColor = Color(tokens.error)

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.72f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {}
            )
            .padding(20.dp)
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(surface)
                .border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
                .padding(20.dp)
        ) {
            Text(
                text = stringResource(R.string.tutorial_welcome_title),
                color = fg,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = stringResource(R.string.tutorial_welcome_body),
                color = fgSecondary,
                fontSize = 14.sp,
                lineHeight = 20.sp
            )
            Text(
                text = stringResource(R.string.tutorial_welcome_settings_hint),
                color = fgSecondary.copy(alpha = 0.85f),
                fontSize = 12.sp,
                lineHeight = 17.sp
            )

            Spacer(Modifier.height(2.dp))

            // 1. Пройти интерактивный туториал
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(accent)
                    .clickable(onClick = onStartTutorial)
                    .padding(vertical = 12.dp, horizontal = 14.dp)
            ) {
                Text(
                    text = stringResource(R.string.tutorial_welcome_start),
                    color = btnFg,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            // 2. Добавить папки с книгами
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(fg.copy(alpha = 0.07f))
                    .border(1.dp, fg.copy(alpha = 0.16f), RoundedCornerShape(10.dp))
                    .clickable(onClick = onAddFolders)
                    .padding(vertical = 11.dp, horizontal = 14.dp)
            ) {
                Text(
                    text = stringResource(R.string.tutorial_welcome_add_folders),
                    color = fg,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                )
            }

            // 3. Импортировать настройки / хранилище
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(fg.copy(alpha = 0.07f))
                    .border(1.dp, fg.copy(alpha = 0.16f), RoundedCornerShape(10.dp))
                    .clickable(onClick = onImportBackup)
                    .padding(vertical = 11.dp, horizontal = 14.dp)
            ) {
                Text(
                    text = stringResource(R.string.tutorial_welcome_import),
                    color = fg,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                )
            }

            // 4. Выйти навсегда и не мешать — явно выделена красным (tokens.error)
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(errorColor.copy(alpha = 0.14f))
                    .border(1.dp, errorColor.copy(alpha = 0.72f), RoundedCornerShape(10.dp))
                    .clickable(onClick = onDismissForever)
                    .padding(vertical = 11.dp, horizontal = 14.dp)
            ) {
                Text(
                    text = stringResource(R.string.tutorial_welcome_dismiss),
                    color = errorColor,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
fun TutorialSpotlightOverlay(
    step: TutorialStep,
    stepIndex: Int,
    totalSteps: Int,
    targetRect: Rect?,
    isStepCompleted: Boolean,
    tokens: ThemeTokens,
    canOpenSampleBook: Boolean,
    onTrySampleBook: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onSkip: () -> Unit,
    onExit: () -> Unit
) {
    val context = LocalContext.current
    val surface = Color(tokens.surface)
    val fg = Color(tokens.textPrimary)
    val fgSecondary = Color(tokens.textSecondary)
    val accent = Color(tokens.accent)
    val btnFg = Color(tokens.buttonText)
    val errorColor = Color(tokens.error)
    val successColor = Color(tokens.success)
    val density = LocalDensity.current
    val isLastStep = stepIndex >= totalSteps - 1
    val canGoNext = !step.requiresAction || isStepCompleted

    val titleText = remember(step.titleKey) { resolveTutorialString(context, step.titleKey) }
    val descText = remember(step.descriptionKey) { resolveTutorialString(context, step.descriptionKey) }

    // Не ставим .clickable на внешний BoxWithConstraints — тачи свободно проходят
    // к подсвеченным элементам интерфейса (+ Добавить, Tor, меню ⋮, карточка книги и т.д.)
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val screenHeightPx = with(density) { maxHeight.toPx() }
        val padPx = with(density) { 8.dp.toPx() }
        val cornerPx = with(density) { 12.dp.toPx() }
        val strokePx = with(density) { 2.5.dp.toPx() }

        Canvas(modifier = Modifier.fillMaxSize()) {
            val cutout = targetRect?.let { r ->
                Rect(
                    left = (r.left - padPx).coerceAtLeast(0f),
                    top = (r.top - padPx).coerceAtLeast(0f),
                    right = (r.right + padPx).coerceAtMost(size.width),
                    bottom = (r.bottom + padPx).coerceAtMost(size.height)
                )
            }

            if (cutout != null && cutout.width > 4f && cutout.height > 4f) {
                val scrimPath = Path().apply {
                    fillType = PathFillType.EvenOdd
                    addRect(Rect(Offset.Zero, size))
                    addRoundRect(
                        RoundRect(
                            rect = cutout,
                            cornerRadius = CornerRadius(cornerPx, cornerPx)
                        )
                    )
                }
                drawPath(path = scrimPath, color = Color.Black.copy(alpha = 0.62f))
                drawRoundRect(
                    color = if (step.requiresAction && isStepCompleted) successColor else accent,
                    topLeft = Offset(cutout.left, cutout.top),
                    size = Size(cutout.width, cutout.height),
                    cornerRadius = CornerRadius(cornerPx, cornerPx),
                    style = Stroke(width = strokePx)
                )
            } else {
                drawRect(color = Color.Black.copy(alpha = 0.62f))
            }
        }

        val cardAlignment = when {
            targetRect == null -> Alignment.Center
            targetRect.center.y < screenHeightPx * 0.48f -> Alignment.BottomCenter
            else -> Alignment.TopCenter
        }

        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .align(cardAlignment)
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 18.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(surface)
                .border(1.dp, accent.copy(alpha = 0.55f), RoundedCornerShape(14.dp))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
                .padding(16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = titleText,
                    color = fg,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "${stepIndex + 1} / $totalSteps",
                    color = accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
                // Красная акцентная кнопка выхода в шапке каждого шага
                Text(
                    text = stringResource(R.string.tutorial_action_exit),
                    color = errorColor,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(errorColor.copy(alpha = 0.14f))
                        .border(1.dp, errorColor.copy(alpha = 0.72f), RoundedCornerShape(8.dp))
                        .clickable(onClick = onExit)
                        .padding(horizontal = 9.dp, vertical = 5.dp)
                )
            }

            Text(
                text = descText,
                color = fgSecondary,
                fontSize = 14.sp,
                lineHeight = 20.sp
            )

            if (step.requiresAction) {
                if (isStepCompleted) {
                    Text(
                        text = stringResource(R.string.tutorial_step_done),
                        color = successColor,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                } else {
                    Text(
                        text = stringResource(R.string.tutorial_step_action_hint),
                        color = accent,
                        fontSize = 12.sp,
                        lineHeight = 16.sp
                    )
                }
            }

            if (step.id == TutorialStepId.BOOK_MANAGEMENT && canOpenSampleBook) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(accent.copy(alpha = 0.14f))
                        .border(1.dp, accent.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                        .clickable(onClick = onTrySampleBook)
                        .padding(vertical = 8.dp, horizontal = 12.dp)
                ) {
                    Text(
                        text = stringResource(R.string.tutorial_open_sample_book),
                        color = accent,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
            ) {
                if (stepIndex > 0) {
                    Text(
                        text = stringResource(R.string.tutorial_action_prev),
                        color = fg,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(fg.copy(alpha = 0.08f))
                            .clickable(onClick = onPrev)
                            .padding(horizontal = 11.dp, vertical = 7.dp)
                    )
                } else {
                    Box(modifier = Modifier)
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // «Пропустить» отображается только на интерактивных шагах, пока условие не выполнено
                    if (step.requiresAction && !isStepCompleted && !isLastStep) {
                        Text(
                            text = stringResource(R.string.tutorial_action_skip),
                            color = fgSecondary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .border(1.dp, fg.copy(alpha = 0.24f), RoundedCornerShape(8.dp))
                                .clickable(onClick = onSkip)
                                .padding(horizontal = 11.dp, vertical = 7.dp)
                        )
                    }
                    Text(
                        text = stringResource(
                            if (isLastStep) R.string.tutorial_action_finish else R.string.tutorial_action_next
                        ),
                        color = if (canGoNext) btnFg else fgSecondary.copy(alpha = 0.55f),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (canGoNext) accent else fg.copy(alpha = 0.12f))
                            .clickable(enabled = canGoNext, onClick = onNext)
                            .padding(horizontal = 14.dp, vertical = 7.dp)
                    )
                }
            }
        }
    }
}

private fun resolveTutorialString(context: Context, key: String): String {
    val resId = when (key) {
        "tutorial_step_folders_title" -> R.string.tutorial_step_folders_title
        "tutorial_step_folders_desc" -> R.string.tutorial_step_folders_desc
        "tutorial_step_book_title" -> R.string.tutorial_step_book_title
        "tutorial_step_book_desc" -> R.string.tutorial_step_book_desc
        "tutorial_step_menu_title" -> R.string.tutorial_step_menu_title
        "tutorial_step_menu_desc" -> R.string.tutorial_step_menu_desc
        "tutorial_step_themes_title" -> R.string.tutorial_step_themes_title
        "tutorial_step_themes_desc" -> R.string.tutorial_step_themes_desc
        "tutorial_step_appearance_title" -> R.string.tutorial_step_appearance_title
        "tutorial_step_appearance_desc" -> R.string.tutorial_step_appearance_desc
        "tutorial_step_library_title" -> R.string.tutorial_step_library_title
        "tutorial_step_library_desc" -> R.string.tutorial_step_library_desc
        "tutorial_step_opds_title" -> R.string.tutorial_step_opds_title
        "tutorial_step_opds_desc" -> R.string.tutorial_step_opds_desc
        "tutorial_step_restart_title" -> R.string.tutorial_step_restart_title
        "tutorial_step_restart_desc" -> R.string.tutorial_step_restart_desc
        "tutorial_step_goodbye_title" -> R.string.tutorial_step_goodbye_title
        "tutorial_step_goodbye_desc" -> R.string.tutorial_step_goodbye_desc
        else -> 0
    }
    return if (resId != 0) context.getString(resId) else key
}

/**
 * Экспорт и импорт записей активного [StoragePlugin] (отзывы и закладки) в JSON.
 */
object StorageBackupCodec {
    private val KNOWN_COLLECTIONS = listOf("reviews", "bookmarks")

    suspend fun exportJson(storage: StoragePlugin): String {
        val collectionsObj = JSONObject()
        for (collection in KNOWN_COLLECTIONS) {
            val records = storage.listAll(collection)
            val arr = JSONArray()
            for (rec in records) {
                arr.put(
                    JSONObject().apply {
                        put("id", rec.id)
                        put("fields", JSONObject(rec.fields))
                        put("payload", rec.payload)
                        put("updatedAt", rec.updatedAt)
                    }
                )
            }
            collectionsObj.put(collection, arr)
        }
        return JSONObject().apply {
            put("schemaVersion", 1)
            put("driverId", storage.driverId)
            put("collections", collectionsObj)
        }.toString(2)
    }

    suspend fun importJson(storage: StoragePlugin, raw: String): Int {
        val root = JSONObject(raw)
        val collectionsObj = root.optJSONObject("collections")
            ?: throw IllegalArgumentException("Missing collections object")
        var importedCount = 0
        val keys = collectionsObj.keys()
        while (keys.hasNext()) {
            val collection = keys.next()
            val arr = collectionsObj.optJSONArray(collection) ?: continue
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val id = item.optString("id").trim()
                if (id.isEmpty()) continue
                val fieldsMap = mutableMapOf<String, String>()
                item.optJSONObject("fields")?.let { fObj ->
                    val fKeys = fObj.keys()
                    while (fKeys.hasNext()) {
                        val fk = fKeys.next()
                        fieldsMap[fk] = fObj.optString(fk)
                    }
                }
                val payload = item.optString("payload", "")
                val updatedAt = item.optLong("updatedAt", System.currentTimeMillis())
                storage.write(
                    StorageRecord(
                        collection = collection,
                        id = id,
                        fields = fieldsMap,
                        payload = payload,
                        updatedAt = updatedAt
                    )
                )
                importedCount++
            }
        }
        return importedCount
    }
}
