package com.moreader

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moreader.core.AppSettings
import com.moreader.core.ConfigurablePlugin
import com.moreader.core.LibrarySortBy
import com.moreader.core.LibraryViewMode
import com.moreader.core.PluginHost
import com.moreader.core.ThemeProvider
import com.moreader.core.ThemeTokens
import com.moreader.core.TranslatorLanguage
import com.moreader.plugin.tutorial.DefaultTutorialPlugin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

enum class SettingsSection {
    APPEARANCE,
    THEME_EDITOR,
    LIBRARY,
    NOTIFICATIONS,
    PLUGINS
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    settings: AppSettings,
    tokens: ThemeTokens,
    availableThemes: List<ThemeTokens>,
    themeStore: ThemeStore,
    host: PluginHost,
    registry: PluginScreenRegistry,
    currentRoute: AppRoute,
    onSettingsChange: (AppSettings) -> Unit,
    onThemeEdited: (ThemeTokens) -> Unit,
    onThemeImported: (ThemeTokens) -> Unit,
    onThemeReset: (String) -> Unit,
    onLanguageChange: (String) -> Unit,
    onNavigate: (AppRoute) -> Unit,
    onBack: () -> Unit,
    requestedSection: Pair<Int, SettingsSection?>? = null,
    settingsStore: JsonSettingsStore? = null,
    onStartTutorial: (() -> Unit)? = null
) {
    val bg = Color(tokens.background)
    val surface = Color(tokens.surface)
    val fg = Color(tokens.textPrimary)
    val fgSecondary = Color(tokens.textSecondary)
    val accent = Color(tokens.accent)

    val context = LocalContext.current
    var activeSectionName by rememberSaveable { mutableStateOf<String?>(null) }
    var editingThemeId by rememberSaveable { mutableStateOf<String?>(null) }
    var editorReturnSectionName by rememberSaveable { mutableStateOf(SettingsSection.PLUGINS.name) }
    val activeSection = activeSectionName?.let { runCatching { SettingsSection.valueOf(it) }.getOrNull() }
    val editedTheme = availableThemes.firstOrNull { it.id == editingThemeId } ?: tokens

    LaunchedEffect(requestedSection) {
        if (requestedSection != null) {
            activeSectionName = requestedSection.second?.name
        }
    }

    fun openThemeEditor(themeId: String, returnTo: SettingsSection) {
        editingThemeId = themeId
        editorReturnSectionName = returnTo.name
        activeSectionName = SettingsSection.THEME_EDITOR.name
    }

    val handleBack: () -> Unit = {
        when (activeSection) {
            SettingsSection.THEME_EDITOR -> activeSectionName = editorReturnSectionName
            null -> onBack()
            else -> activeSectionName = null
        }
    }

    BackHandler(enabled = activeSection != null) {
        handleBack()
    }

    // Системный выбор папки (SAF) с сохранением прав на чтение и запись после перезагрузки
    val dirPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (_: Throwable) {
                try {
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                } catch (_: Throwable) {}
            }
            val uriStr = uri.toString()
            if (uriStr !in settings.library.scanDirectories) {
                val updated = settings.library.scanDirectories + uriStr
                onSettingsChange(settings.copy(library = settings.library.copy(scanDirectories = updated)))
            }
        }
    }

    val topBarTitle = when (activeSection) {
        null -> stringResource(R.string.settings_title)
        SettingsSection.APPEARANCE -> stringResource(R.string.settings_appearance)
        SettingsSection.THEME_EDITOR -> editedTheme.name
        SettingsSection.LIBRARY -> stringResource(R.string.settings_library)
        SettingsSection.NOTIFICATIONS -> stringResource(R.string.settings_notifications)
        SettingsSection.PLUGINS -> stringResource(R.string.settings_plugins)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(bg)
            .padding(horizontal = 16.dp)
    ) {
        AppTopBar(
            title = topBarTitle,
            tokens = tokens,
            host = host,
            registry = registry,
            currentRoute = currentRoute,
            onNavigate = onNavigate,
            onBack = handleBack
        )

        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(top = 4.dp, bottom = 24.dp)
        ) {
            when (activeSection) {
                null -> {
                    SettingsRootMenu(
                        settings = settings,
                        activeThemeName = tokens.name,
                        host = host,
                        settingsStore = settingsStore,
                        surface = surface,
                        fg = fg,
                        fgSecondary = fgSecondary,
                        accent = accent,
                        errorColor = Color(tokens.error),
                        onSettingsChange = onSettingsChange,
                        onOpenSection = { activeSectionName = it.name }
                    )
                }
                SettingsSection.APPEARANCE -> {
                    AppearanceSectionContent(
                        settings = settings,
                        activeTheme = tokens,
                        availableThemes = availableThemes,
                        host = host,
                        surface = surface,
                        fg = fg,
                        fgSecondary = fgSecondary,
                        accent = accent,
                        onSettingsChange = onSettingsChange,
                        onLanguageChange = onLanguageChange,
                        onOpenDefaultThemeSettings = { themeId ->
                            openThemeEditor(themeId, returnTo = SettingsSection.APPEARANCE)
                        }
                    )
                }
                SettingsSection.THEME_EDITOR -> {
                    ThemeEditorContent(
                        tokens = editedTheme,
                        uiTokens = tokens,
                        themeStore = themeStore,
                        notifications = settings.notifications,
                        onThemeUpdated = onThemeEdited,
                        onThemeImported = { imported ->
                            onThemeImported(imported)
                            editingThemeId = imported.id
                        },
                        onThemeReset = {
                            val wasCustom = !themeStore.isBuiltIn(editedTheme.id, host)
                            onThemeReset(editedTheme.id)
                            if (wasCustom) {
                                activeSectionName = editorReturnSectionName
                            }
                        }
                    )
                }
                SettingsSection.LIBRARY -> {
                    LibrarySectionContent(
                        settings = settings,
                        surface = surface,
                        fg = fg,
                        fgSecondary = fgSecondary,
                        accent = accent,
                        onSettingsChange = onSettingsChange,
                        onPickDirectory = { dirPicker.launch(null) }
                    )
                }
                SettingsSection.NOTIFICATIONS -> {
                    NotificationsSectionContent(
                        settings = settings,
                        surface = surface,
                        fg = fg,
                        accent = accent,
                        onSettingsChange = onSettingsChange
                    )
                }
                SettingsSection.PLUGINS -> {
                    PluginsSectionContent(
                        settings = settings,
                        host = host,
                        availableThemes = availableThemes,
                        themeStore = themeStore,
                        notifications = settings.notifications,
                        surface = surface,
                        fg = fg,
                        fgSecondary = fgSecondary,
                        accent = accent,
                        errorColor = Color(tokens.error),
                        onSettingsChange = onSettingsChange,
                        onOpenThemePlugin = { themeId ->
                            openThemeEditor(themeId, returnTo = SettingsSection.PLUGINS)
                        },
                        onThemeImported = { imported ->
                            onThemeImported(imported)
                            openThemeEditor(imported.id, returnTo = SettingsSection.PLUGINS)
                        },
                        onStartTutorial = onStartTutorial
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsRootMenu(
    settings: AppSettings,
    activeThemeName: String,
    host: PluginHost,
    settingsStore: JsonSettingsStore?,
    surface: Color,
    fg: Color,
    fgSecondary: Color,
    accent: Color,
    errorColor: Color,
    onSettingsChange: (AppSettings) -> Unit,
    onOpenSection: (SettingsSection) -> Unit
) {
    val langLabel = when (settings.appearance.languageTag) {
        "uk" -> "Українська"
        "en" -> "English"
        "ru" -> "Русский"
        else -> stringResource(R.string.settings_lang_system)
    }
    val appearanceSummary = "$langLabel · $activeThemeName"

    val viewModeSummary = if (settings.library.viewMode == LibraryViewMode.GRID) {
        "${stringResource(R.string.settings_view_grid)} (${settings.library.gridColumns})"
    } else {
        stringResource(R.string.settings_view_list)
    }
    val dirsSummary = stringResource(R.string.settings_dirs_count, settings.library.scanDirectories.size)
    val librarySummary = "$viewModeSummary · $dirsSummary"

    val notif = settings.notifications
    val notifSummary = when {
        notif.hideAll -> stringResource(R.string.settings_notif_summary_hidden)
        !notif.showSyncMessages && !notif.showDownloadMessages &&
            notif.showErrorMessages && notif.showPermissionPrompts ->
            stringResource(R.string.settings_notif_summary_critical)
        else -> {
            val activeCount = listOf(
                notif.showSyncMessages,
                notif.showDownloadMessages,
                notif.showErrorMessages,
                notif.showPermissionPrompts
            ).count { it }
            stringResource(R.string.settings_notif_summary_count, activeCount, 4)
        }
    }

    val pluginsCount = remember(host) { host.getAllPlugins().size }
    val pluginsSummary = stringResource(R.string.settings_plugins_loaded, pluginsCount)

    SettingsCategoryCard(
        title = stringResource(R.string.settings_appearance),
        summary = appearanceSummary,
        surface = surface,
        fg = fg,
        fgSecondary = fgSecondary,
        accent = accent,
        onClick = { onOpenSection(SettingsSection.APPEARANCE) }
    )
    SettingsCategoryCard(
        title = stringResource(R.string.settings_library),
        summary = librarySummary,
        surface = surface,
        fg = fg,
        fgSecondary = fgSecondary,
        accent = accent,
        onClick = { onOpenSection(SettingsSection.LIBRARY) }
    )
    SettingsCategoryCard(
        title = stringResource(R.string.settings_notifications),
        summary = notifSummary,
        surface = surface,
        fg = fg,
        fgSecondary = fgSecondary,
        accent = accent,
        onClick = { onOpenSection(SettingsSection.NOTIFICATIONS) }
    )
    SettingsCategoryCard(
        title = stringResource(R.string.settings_plugins),
        summary = pluginsSummary,
        surface = surface,
        fg = fg,
        fgSecondary = fgSecondary,
        accent = accent,
        onClick = { onOpenSection(SettingsSection.PLUGINS) }
    )

    SettingsBackupCard(
        settingsStore = settingsStore,
        host = host,
        notifications = settings.notifications,
        surface = surface,
        fg = fg,
        fgSecondary = fgSecondary,
        accent = accent,
        errorColor = errorColor,
        onSettingsImported = onSettingsChange
    )
}

@Composable
private fun SettingsBackupCard(
    settingsStore: JsonSettingsStore?,
    host: PluginHost,
    notifications: com.moreader.core.NotificationSettings,
    surface: Color,
    fg: Color,
    fgSecondary: Color,
    accent: Color,
    errorColor: Color,
    onSettingsImported: (AppSettings) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val effectiveStore = remember(settingsStore, context) {
        settingsStore ?: JsonSettingsStore(context.applicationContext)
    }
    val activeStorage = remember(host) { host.getActiveStorage() }
    var statusText by remember { mutableStateOf<String?>(null) }
    var statusIsError by remember { mutableStateOf(false) }

    val exportSettingsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        val json = effectiveStore.exportJson()
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(json.toByteArray(Charsets.UTF_8))
                            out.flush()
                        } ?: error("Cannot open output stream")
                    }.isSuccess
                }
                statusIsError = !ok
                statusText = context.getString(
                    if (ok) R.string.settings_backup_exported else R.string.settings_backup_error
                )
            }
        }
    }

    val importSettingsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val imported = withContext(Dispatchers.IO) {
                    runCatching {
                        val raw = context.contentResolver.openInputStream(uri)?.use {
                            it.readBytes().decodeToString()
                        } ?: error("Empty stream")
                        effectiveStore.importJson(raw)
                    }.getOrNull()
                }
                if (imported != null) {
                    onSettingsImported(imported)
                    statusIsError = false
                    statusText = context.getString(R.string.settings_backup_imported)
                } else if (notifications.canShowErrors) {
                    statusIsError = true
                    statusText = context.getString(R.string.settings_backup_error)
                }
            }
        }
    }

    val exportStorageLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val storage = activeStorage ?: return@rememberLauncherForActivityResult
        if (uri != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        val json = StorageBackupCodec.exportJson(storage)
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(json.toByteArray(Charsets.UTF_8))
                            out.flush()
                        } ?: error("Cannot open output stream")
                    }.isSuccess
                }
                statusIsError = !ok
                statusText = context.getString(
                    if (ok) R.string.settings_backup_exported else R.string.settings_backup_error
                )
            }
        }
    }

    val importStorageLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        val storage = activeStorage ?: return@rememberLauncherForActivityResult
        if (uri != null) {
            scope.launch {
                val count = withContext(Dispatchers.IO) {
                    runCatching {
                        val raw = context.contentResolver.openInputStream(uri)?.use {
                            it.readBytes().decodeToString()
                        } ?: error("Empty stream")
                        StorageBackupCodec.importJson(storage, raw)
                    }.getOrNull()
                }
                if (count != null) {
                    statusIsError = false
                    statusText = context.getString(R.string.settings_storage_imported, count)
                } else if (notifications.canShowErrors) {
                    statusIsError = true
                    statusText = context.getString(R.string.settings_backup_error)
                }
            }
        }
    }

    SettingsGroupCard(
        surface = surface,
        fg = fg,
        modifier = Modifier.tutorialTarget(DefaultTutorialPlugin.TARGET_SETTINGS_BACKUP)
    ) {
        Text(
            text = stringResource(R.string.settings_backup_title),
            color = accent,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(bottom = 6.dp)
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = stringResource(R.string.settings_import_settings),
                color = accent,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(accent.copy(alpha = 0.14f))
                    .clickable { importSettingsLauncher.launch(arrayOf("application/json", "text/*")) }
                    .padding(horizontal = 10.dp, vertical = 9.dp)
            )
            Text(
                text = stringResource(R.string.settings_export_settings),
                color = fg,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(fg.copy(alpha = 0.08f))
                    .clickable { exportSettingsLauncher.launch("moreader-settings.json") }
                    .padding(horizontal = 10.dp, vertical = 9.dp)
            )
        }
        if (activeStorage != null) {
            Spacer(Modifier.height(8.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = stringResource(R.string.settings_import_storage),
                    color = accent,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(accent.copy(alpha = 0.14f))
                        .clickable { importStorageLauncher.launch(arrayOf("application/json", "text/*")) }
                        .padding(horizontal = 10.dp, vertical = 9.dp)
                )
                Text(
                    text = stringResource(R.string.settings_export_storage),
                    color = fg,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(fg.copy(alpha = 0.08f))
                        .clickable { exportStorageLauncher.launch("moreader-storage.json") }
                        .padding(horizontal = 10.dp, vertical = 9.dp)
                )
            }
        }
        statusText?.let { msg ->
            Spacer(Modifier.height(6.dp))
            Text(
                text = msg,
                color = if (statusIsError) errorColor else fgSecondary,
                fontSize = 12.sp
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppearanceSectionContent(
    settings: AppSettings,
    activeTheme: ThemeTokens,
    availableThemes: List<ThemeTokens>,
    host: PluginHost,
    surface: Color,
    fg: Color,
    fgSecondary: Color,
    accent: Color,
    onSettingsChange: (AppSettings) -> Unit,
    onLanguageChange: (String) -> Unit,
    onOpenDefaultThemeSettings: (String) -> Unit
) {
    SettingsGroupCard(surface = surface, fg = fg) {
        Text(
            text = stringResource(R.string.settings_language),
            color = fg,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(bottom = 8.dp)
        )
        val langs = listOf(
            "" to stringResource(R.string.settings_lang_system),
            "uk" to "Українська",
            "en" to "English",
            "ru" to "Русский"
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            langs.forEach { [tag, label] ->
                val selected = settings.appearance.languageTag == tag
                ChipOption(
                    label = label,
                    selected = selected,
                    fg = fg,
                    accent = accent,
                    onClick = { if (!selected) onLanguageChange(tag) }
                )
            }
        }
    }

    SettingsGroupCard(surface = surface, fg = fg) {
        ToggleRow(
            title = stringResource(R.string.settings_use_system_theme),
            checked = settings.appearance.useSystemTheme,
            fg = fg,
            accent = accent
        ) { onSettingsChange(settings.copy(appearance = settings.appearance.copy(useSystemTheme = it))) }

        GroupDivider(fg)

        Text(
            text = stringResource(R.string.settings_theme),
            color = fg,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(top = 4.dp, bottom = 8.dp)
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            availableThemes.forEach { candidate ->
                val selected = activeTheme.id == candidate.id
                ChipOption(
                    label = candidate.name,
                    selected = selected,
                    fg = fg,
                    accent = accent,
                    onClick = {
                        onSettingsChange(
                            settings.copy(
                                appearance = settings.appearance.copy(
                                    themeId = candidate.id,
                                    useSystemTheme = false
                                )
                            )
                        )
                    }
                )
            }
        }

        // Симлинки на настройки дефолтных тем (ведут в редактор соответствующего плагина темы)
        val defaultThemeIds = listOf("dark", "light")
        val defaultThemes = remember(availableThemes, host) {
            defaultThemeIds.mapNotNull { id ->
                if (host.getTheme(id) != null) availableThemes.firstOrNull { it.id == id } else null
            }
        }
        if (defaultThemes.isNotEmpty()) {
            GroupDivider(fg)
            Text(
                text = stringResource(R.string.settings_default_themes_links),
                color = fgSecondary,
                fontSize = 12.sp,
                modifier = Modifier.padding(top = 4.dp, bottom = 4.dp)
            )
            defaultThemes.forEachIndexed { idx, themeItem ->
                if (idx > 0) GroupDivider(fg)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenDefaultThemeSettings(themeItem.id) }
                        .padding(vertical = 8.dp)
                ) {
                    Text(
                        text = themeItem.name,
                        color = accent,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                    )
                    Text(
                        text = "›",
                        color = accent,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }

    SettingsGroupCard(
        surface = surface,
        fg = fg,
        modifier = Modifier.tutorialTarget(DefaultTutorialPlugin.TARGET_APPEARANCE_TOGGLES)
    ) {

        ToggleRow(
            title = stringResource(R.string.settings_show_status_bar),
            checked = settings.appearance.showStatusBar,
            fg = fg,
            accent = accent
        ) { onSettingsChange(settings.copy(appearance = settings.appearance.copy(showStatusBar = it))) }

        GroupDivider(fg)

        ToggleRow(
            title = stringResource(R.string.settings_show_action_bar),
            checked = settings.appearance.showActionBar,
            fg = fg,
            accent = accent
        ) { onSettingsChange(settings.copy(appearance = settings.appearance.copy(showActionBar = it))) }

        GroupDivider(fg)

        ToggleRow(
            title = stringResource(R.string.settings_brightness_swipe),
            checked = settings.appearance.brightnessSwipeEnabled,
            fg = fg,
            accent = accent
        ) { onSettingsChange(settings.copy(appearance = settings.appearance.copy(brightnessSwipeEnabled = it))) }

        val savedBrightness = settings.appearance.customBrightness
        if (settings.appearance.brightnessSwipeEnabled && savedBrightness != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 8.dp, bottom = 6.dp)
            ) {
                Text(
                    text = stringResource(
                        R.string.settings_saved_brightness,
                        BrightnessController.toPercent(savedBrightness)
                    ),
                    color = fgSecondary,
                    fontSize = 13.sp
                )
                TextButton(
                    onClick = {
                        onSettingsChange(
                            settings.copy(
                                appearance = settings.appearance.copy(customBrightness = null)
                            )
                        )
                    }
                ) {
                    Text(
                        text = stringResource(R.string.settings_brightness_reset_auto),
                        color = accent,
                        fontSize = 13.sp
                    )
                }
            }
        }

        GroupDivider(fg)

        ToggleRow(
            title = stringResource(R.string.settings_keep_screen_on),
            checked = settings.appearance.keepScreenOn,
            fg = fg,
            accent = accent
        ) { onSettingsChange(settings.copy(appearance = settings.appearance.copy(keepScreenOn = it))) }

        GroupDivider(fg)

        ToggleRow(
            title = stringResource(R.string.settings_volume_keys_turn_pages),
            checked = settings.appearance.volumeKeysTurnPages,
            fg = fg,
            accent = accent
        ) { onSettingsChange(settings.copy(appearance = settings.appearance.copy(volumeKeysTurnPages = it))) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LibrarySectionContent(
    settings: AppSettings,
    surface: Color,
    fg: Color,
    fgSecondary: Color,
    accent: Color,
    onSettingsChange: (AppSettings) -> Unit,
    onPickDirectory: () -> Unit
) {
    val tutorialTargets = LocalTutorialTargets.current
    SettingsGroupCard(
        surface = surface,
        fg = fg,
        modifier = Modifier.tutorialTarget(DefaultTutorialPlugin.TARGET_SCAN_DIRS)
    ) {
        ToggleRow(
            title = stringResource(R.string.settings_scan_on_startup),
            checked = settings.library.scanOnStartup,
            fg = fg,
            accent = accent
        ) { onSettingsChange(settings.copy(library = settings.library.copy(scanOnStartup = it))) }

        GroupDivider(fg)

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp, bottom = 6.dp)
        ) {
            Text(text = stringResource(R.string.settings_scan_dirs), color = fg, fontSize = 15.sp)
            Text(
                text = stringResource(R.string.settings_add_plus),
                color = accent,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clickable {
                        tutorialTargets?.notifyInteraction(DefaultTutorialPlugin.TARGET_SCAN_DIRS)
                        onPickDirectory()
                    }
                    .padding(4.dp)
            )
        }
        settings.library.scanDirectories.forEach { dir ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 3.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(fg.copy(alpha = 0.06f))
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Text(
                    text = formatDirLabel(dir),
                    color = fg,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                )
                Text(
                    text = "✕",
                    color = fgSecondary,
                    fontSize = 14.sp,
                    modifier = Modifier
                        .clickable {
                            val updated = settings.library.scanDirectories - dir
                            onSettingsChange(settings.copy(library = settings.library.copy(scanDirectories = updated)))
                        }
                        .padding(4.dp)
                )
            }
        }
    }

    SettingsGroupCard(
        surface = surface,
        fg = fg,
        modifier = Modifier.tutorialTarget(DefaultTutorialPlugin.TARGET_LIBRARY_TOGGLES)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
        ) {
            Text(text = stringResource(R.string.settings_view_mode), color = fg, fontSize = 15.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LibraryViewMode.entries.forEach { mode ->
                    ChipOption(
                        label = stringResource(
                            if (mode == LibraryViewMode.GRID) R.string.settings_view_grid else R.string.settings_view_list
                        ),
                        selected = settings.library.viewMode == mode,
                        fg = fg,
                        accent = accent,
                        onClick = { onSettingsChange(settings.copy(library = settings.library.copy(viewMode = mode))) }
                    )
                }
            }
        }

        if (settings.library.viewMode == LibraryViewMode.GRID) {
            GroupDivider(fg)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
            ) {
                Text(text = stringResource(R.string.settings_grid_columns), color = fg, fontSize = 15.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    (2..5).forEach { cols ->
                        ChipOption(
                            label = cols.toString(),
                            selected = settings.library.gridColumns == cols,
                            fg = fg,
                            accent = accent,
                            onClick = { onSettingsChange(settings.copy(library = settings.library.copy(gridColumns = cols))) }
                        )
                    }
                }
            }
        }

        GroupDivider(fg)

        ToggleRow(
            title = stringResource(R.string.settings_show_progress),
            checked = settings.library.showProgress,
            fg = fg,
            accent = accent
        ) { onSettingsChange(settings.copy(library = settings.library.copy(showProgress = it))) }

        GroupDivider(fg)

        ToggleRow(
            title = stringResource(R.string.settings_show_reader_progress),
            checked = settings.library.showReaderProgress,
            enabled = settings.library.showProgress,
            fg = fg,
            accent = accent
        ) { onSettingsChange(settings.copy(library = settings.library.copy(showReaderProgress = it))) }

        GroupDivider(fg)

        ToggleRow(
            title = stringResource(R.string.settings_reader_progress_percent),
            checked = settings.library.showReaderPercent,
            enabled = settings.library.canShowReaderProgress,
            fg = fg,
            accent = accent
        ) { onSettingsChange(settings.copy(library = settings.library.copy(showReaderPercent = it))) }

        GroupDivider(fg)

        ToggleRow(
            title = stringResource(R.string.settings_reader_progress_total_pages),
            checked = settings.library.showReaderTotalPages,
            enabled = settings.library.canShowReaderProgress,
            fg = fg,
            accent = accent
        ) { onSettingsChange(settings.copy(library = settings.library.copy(showReaderTotalPages = it))) }

        GroupDivider(fg)

        ToggleRow(
            title = stringResource(R.string.settings_reader_progress_chapter_pages),
            checked = settings.library.showReaderChapterPages,
            enabled = settings.library.canShowReaderProgress,
            fg = fg,
            accent = accent
        ) { onSettingsChange(settings.copy(library = settings.library.copy(showReaderChapterPages = it))) }

        GroupDivider(fg)

        Text(
            text = stringResource(R.string.settings_default_sort),
            color = fg,
            fontSize = 15.sp,
            modifier = Modifier.padding(top = 4.dp, bottom = 8.dp)
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            val sortRes = mapOf(
                LibrarySortBy.DATE_ADDED to R.string.settings_sort_date,
                LibrarySortBy.TITLE to R.string.settings_sort_title,
                LibrarySortBy.AUTHOR to R.string.settings_sort_author,
                LibrarySortBy.GENRE to R.string.settings_sort_genre,
                LibrarySortBy.PUBLISHED_DATE to R.string.settings_sort_published,
                LibrarySortBy.PERSONAL_RATING to R.string.settings_sort_rating
            )
            LibrarySortBy.entries.forEach { sort ->
                ChipOption(
                    label = stringResource(sortRes[sort] ?: R.string.settings_sort_title),
                    selected = settings.library.defaultSort == sort,
                    fg = fg,
                    accent = accent,
                    onClick = { onSettingsChange(settings.copy(library = settings.library.copy(defaultSort = sort))) }
                )
            }
        }
    }
}

@Composable
private fun NotificationsSectionContent(
    settings: AppSettings,
    surface: Color,
    fg: Color,
    accent: Color,
    onSettingsChange: (AppSettings) -> Unit
) {
    val notif = settings.notifications

    SettingsGroupCard(surface = surface, fg = fg) {
        ToggleRow(
            title = stringResource(R.string.settings_notif_hide_all),
            checked = notif.hideAll,
            fg = fg,
            accent = accent
        ) { onSettingsChange(settings.copy(notifications = notif.copy(hideAll = it))) }
    }

    SettingsGroupCard(surface = surface, fg = fg) {
        ToggleRow(
            title = stringResource(R.string.settings_notif_sync),
            checked = notif.showSyncMessages,
            fg = fg,
            accent = accent,
            enabled = !notif.hideAll
        ) { onSettingsChange(settings.copy(notifications = notif.copy(showSyncMessages = it))) }

        GroupDivider(fg)

        ToggleRow(
            title = stringResource(R.string.settings_notif_downloads),
            checked = notif.showDownloadMessages,
            fg = fg,
            accent = accent,
            enabled = !notif.hideAll
        ) { onSettingsChange(settings.copy(notifications = notif.copy(showDownloadMessages = it))) }

        GroupDivider(fg)

        ToggleRow(
            title = stringResource(R.string.settings_notif_errors),
            checked = notif.showErrorMessages,
            fg = fg,
            accent = accent,
            enabled = !notif.hideAll
        ) { onSettingsChange(settings.copy(notifications = notif.copy(showErrorMessages = it))) }

        GroupDivider(fg)

        ToggleRow(
            title = stringResource(R.string.settings_notif_permissions),
            checked = notif.showPermissionPrompts,
            fg = fg,
            accent = accent,
            enabled = !notif.hideAll
        ) { onSettingsChange(settings.copy(notifications = notif.copy(showPermissionPrompts = it))) }
    }
}

@SuppressLint("LocalContextGetResourceValueCall")
@Composable
private fun PluginsSectionContent(
    settings: AppSettings,
    host: PluginHost,
    availableThemes: List<ThemeTokens>,
    themeStore: ThemeStore,
    notifications: com.moreader.core.NotificationSettings,
    surface: Color,
    fg: Color,
    fgSecondary: Color,
    accent: Color,
    errorColor: Color,
    onSettingsChange: (AppSettings) -> Unit,
    onOpenThemePlugin: (String) -> Unit,
    onThemeImported: (ThemeTokens) -> Unit,
    onStartTutorial: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val plugins = remember(host) { host.getAllPlugins() }
    val otherPlugins = remember(plugins) { plugins.filterNot { it is ThemeProvider } }
    val configurableOther = remember(otherPlugins) { otherPlugins.filterIsInstance<ConfigurablePlugin>() }
    var importError by remember { mutableStateOf<String?>(null) }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val raw = runCatching {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() }
            }.getOrNull()
            if (raw.isNullOrBlank()) {
                if (notifications.canShowErrors) {
                    importError = context.getString(R.string.theme_import_error)
                }
                return@rememberLauncherForActivityResult
            }
            themeStore.importThemeJson(raw).fold(
                onSuccess = { imported ->
                    importError = null
                    onThemeImported(imported)
                },
                onFailure = {
                    if (notifications.canShowErrors) {
                        importError = context.getString(R.string.theme_import_error)
                    }
                }
            )
        }
    }

    if (importError != null && notifications.canShowErrors) {
        Text(
            text = importError.orEmpty(),
            color = errorColor,
            fontSize = 13.sp,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
    }

    // Плагины тем (включая импортированные темы) — открываются на редактирование
    SettingsGroupCard(
        surface = surface,
        fg = fg,
        modifier = Modifier.tutorialTarget(DefaultTutorialPlugin.TARGET_PLUGINS_THEMES)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 6.dp)
        ) {
            Text(
                text = stringResource(R.string.settings_plugins_themes),
                color = accent,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = stringResource(R.string.theme_import_json),
                color = accent,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clickable { importLauncher.launch(arrayOf("application/json", "text/*")) }
                    .padding(4.dp)
            )
        }

        availableThemes.forEachIndexed { idx, themeItem ->
            if (idx > 0) GroupDivider(fg)
            val pluginMeta = remember(host, themeItem.id) {
                host.getAllPlugins().firstOrNull { (it as? ThemeProvider)?.themeId == themeItem.id }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpenThemePlugin(themeItem.id) }
                    .padding(vertical = 8.dp)
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(
                        text = themeItem.name,
                        color = fg,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = pluginMeta?.let { "${it.id} · v${it.version}" } ?: themeItem.id,
                        color = fgSecondary,
                        fontSize = 12.sp
                    )
                }
                Text(
                    text = "›",
                    color = accent,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }

    val tutorialPlugin = remember(host) { host.getActiveTutorialPlugin() }
    if (tutorialPlugin != null && onStartTutorial != null) {
        SettingsGroupCard(
            surface = surface,
            fg = fg,
            modifier = Modifier.tutorialTarget(DefaultTutorialPlugin.TARGET_TUTORIAL_RESTART)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                    Text(
                        text = stringResource(R.string.settings_tutorial_plugin),
                        color = accent,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "${tutorialPlugin.name} · v${tutorialPlugin.version}",
                        color = fgSecondary,
                        fontSize = 12.sp
                    )
                }
                Text(
                    text = stringResource(R.string.settings_tutorial_start),
                    color = accent,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(accent.copy(alpha = 0.14f))
                        .clickable(onClick = onStartTutorial)
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                )
            }
        }
    }

    // Настройка плагина отзывов: выбор активного драйвера хранилища
    val storagePlugins = remember(host) { host.getStoragePlugins() }
    val hasReviewsPlugin = remember(host) { host.getActiveReviewPlugin() != null }
    if (hasReviewsPlugin && storagePlugins.isNotEmpty()) {
        val reviewPluginId = "plugin.reviews.default"
        val currentDriver = settings.pluginValues[reviewPluginId]?.get("storageDriver")
            ?.takeIf { id -> storagePlugins.any { it.driverId == id } }
            ?: storagePlugins.first().driverId

        SettingsGroupCard(surface = surface, fg = fg) {
            Text(
                text = stringResource(R.string.settings_reviews_plugin),
                color = accent,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(bottom = 4.dp)
            )
            Text(
                text = stringResource(R.string.settings_storage_driver),
                color = fgSecondary,
                fontSize = 12.sp,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                storagePlugins.forEach { storage ->
                    val label = (storage as? com.moreader.core.ReaderPlugin)?.name ?: storage.driverId
                    ChipOption(
                        label = label,
                        selected = storage.driverId == currentDriver,
                        fg = fg,
                        accent = accent
                    ) {
                        val updatedMap = settings.pluginValues.toMutableMap()
                        val reviewMap = (updatedMap[reviewPluginId].orEmpty() + ("storageDriver" to storage.driverId))
                        updatedMap[reviewPluginId] = reviewMap
                        onSettingsChange(settings.copy(pluginValues = updatedMap))
                    }
                }
            }
        }
    }

    // Настройка плагина перевода: выбор движка-переводчика и языковой пары из списка движка
    val translatorPlugins = remember(host) { host.getTranslatorPlugins() }
    val translatePlugin = remember(host) {
        host.getTextActionPlugins().firstOrNull { it.actionId == "translate" }
    }
    if (translatePlugin != null) {
        val translatePluginId = translatePlugin.id
        val currentValues = settings.pluginValues[translatePluginId].orEmpty()
        val activeTranslator = translatorPlugins.firstOrNull { it.engineId == currentValues["translatorEngine"] }
            ?: translatorPlugins.firstOrNull()
        val currentEngine = activeTranslator?.engineId
        val engineLanguages = activeTranslator?.supportedLanguages.orEmpty()
        val supportsAuto = activeTranslator?.supportsAutoDetect != false

        val sourceLang = currentValues["sourceLang"] ?: "auto"
        val targetLang = currentValues["targetLang"] ?: "ru"
        val autoLabel = stringResource(R.string.settings_lang_auto)
        val displayLocale = remember { Locale.getDefault() }

        fun formatLanguageLabel(code: String): String {
            if (code == "auto") return autoLabel
            val lang = engineLanguages.firstOrNull { it.code.equals(code, ignoreCase = true) }
            val localized = formatTranslatorLanguageDisplay(code, lang?.name ?: code, displayLocale)
            return "$localized (${lang?.code ?: code})"
        }

        fun updateTranslateSettings(vararg pairs: Pair<String, String>) {
            val updatedMap = settings.pluginValues.toMutableMap()
            updatedMap[translatePluginId] = currentValues + pairs.toMap()
            onSettingsChange(settings.copy(pluginValues = updatedMap))
        }

        var pickingTarget by remember { mutableStateOf<Boolean?>(null) } // false = source, true = target

        SettingsGroupCard(surface = surface, fg = fg) {
            Text(
                text = stringResource(R.string.settings_translate_plugin),
                color = accent,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(bottom = 6.dp)
            )
            if (translatorPlugins.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.settings_translator_engine),
                    color = fgSecondary,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(bottom = 6.dp)
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(bottom = 10.dp)
                ) {
                    translatorPlugins.forEach { engine ->
                        ChipOption(
                            label = engine.engineName,
                            selected = engine.engineId == currentEngine,
                            fg = fg,
                            accent = accent
                        ) {
                            val newLangs = engine.supportedLanguages
                            val nextSource = when {
                                sourceLang == "auto" && engine.supportsAutoDetect -> "auto"
                                newLangs.any { it.code.equals(sourceLang, ignoreCase = true) } -> sourceLang
                                engine.supportsAutoDetect -> "auto"
                                else -> newLangs.firstOrNull()?.code ?: sourceLang
                            }
                            val nextTarget = when {
                                newLangs.any { it.code.equals(targetLang, ignoreCase = true) } -> targetLang
                                else -> newLangs.firstOrNull()?.code ?: targetLang
                            }
                            updateTranslateSettings(
                                "translatorEngine" to engine.engineId,
                                "sourceLang" to nextSource,
                                "targetLang" to nextTarget
                            )
                        }
                    }
                }
            }

            LanguageSelectRow(
                label = stringResource(R.string.settings_translate_source_lang),
                selectedDisplay = formatLanguageLabel(sourceLang),
                fg = fg,
                fgSecondary = fgSecondary,
                accent = accent,
                onClick = { pickingTarget = false }
            )

            GroupDivider(fg)

            LanguageSelectRow(
                label = stringResource(R.string.settings_translate_target_lang),
                selectedDisplay = formatLanguageLabel(targetLang),
                fg = fg,
                fgSecondary = fgSecondary,
                accent = accent,
                onClick = { pickingTarget = true }
            )
        }

        pickingTarget?.let { isTarget ->
            TranslatorLanguagePickerDialog(
                title = stringResource(
                    if (isTarget) R.string.settings_translate_target_lang
                    else R.string.settings_translate_source_lang
                ),
                languages = engineLanguages,
                includeAuto = !isTarget && supportsAuto,
                autoLabel = autoLabel,
                selectedCode = if (isTarget) targetLang else sourceLang,
                surface = surface,
                fg = fg,
                fgSecondary = fgSecondary,
                accent = accent,
                onSelect = { chosenCode ->
                    updateTranslateSettings(
                        (if (isTarget) "targetLang" else "sourceLang") to chosenCode
                    )
                    pickingTarget = null
                },
                onDismiss = { pickingTarget = null }
            )
        }
    }

    // Остальные подключённые плагины (парсеры, каталоги и т.д.)
    if (otherPlugins.isNotEmpty()) {
        SettingsGroupCard(surface = surface, fg = fg) {
            Text(
                text = stringResource(R.string.settings_plugins_other),
                color = accent,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(bottom = 6.dp)
            )
            otherPlugins.forEachIndexed { idx, plugin ->
                if (idx > 0) GroupDivider(fg)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = plugin.name,
                            color = fg,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = plugin.id,
                            color = fgSecondary,
                            fontSize = 12.sp
                        )
                    }
                    Text(
                        text = "v${plugin.version}",
                        color = accent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }
    }

    if (configurableOther.isEmpty()) {
        Text(
            text = stringResource(R.string.settings_plugins_empty),
            color = fgSecondary,
            fontSize = 13.sp,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
    }
}

@Composable
private fun SettingsCategoryCard(
    title: String,
    summary: String,
    surface: Color,
    fg: Color,
    fgSecondary: Color,
    accent: Color,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(10.dp)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(surface)
            .border(1.dp, fg.copy(alpha = 0.10f), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = title,
                color = fg,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = summary,
                color = fgSecondary,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            text = "›",
            color = accent,
            fontSize = 22.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun SettingsGroupCard(
    surface: Color,
    fg: Color,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(10.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(surface)
            .border(1.dp, fg.copy(alpha = 0.10f), shape)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        content = content
    )
}

@Composable
private fun GroupDivider(fg: Color) {
    HorizontalDivider(
        color = fg.copy(alpha = 0.08f),
        modifier = Modifier.padding(vertical = 4.dp)
    )
}

@Composable
private fun ToggleRow(
    title: String,
    checked: Boolean,
    fg: Color,
    accent: Color,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(vertical = 4.dp)
    ) {
        Text(
            text = title,
            color = if (enabled) fg else fg.copy(alpha = 0.4f),
            fontSize = 15.sp,
            modifier = Modifier.weight(1f).padding(end = 12.dp)
        )
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(checkedThumbColor = accent, checkedTrackColor = accent.copy(alpha = 0.35f))
        )
    }
}

@Composable
private fun ChipOption(
    label: String,
    selected: Boolean,
    fg: Color,
    accent: Color,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(8.dp)
    Text(
        text = label,
        color = if (selected) accent else fg.copy(alpha = 0.8f),
        fontSize = 13.sp,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        modifier = Modifier
            .clip(shape)
            .background(if (selected) accent.copy(alpha = 0.16f) else fg.copy(alpha = 0.06f))
            .border(1.dp, if (selected) accent else fg.copy(alpha = 0.15f), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp)
    )
}

private fun formatDirLabel(raw: String): String {
    if (!raw.startsWith("content://")) return raw
    val decoded = Uri.decode(raw)
    return decoded.substringAfterLast("primary:", decoded.substringAfterLast('/'))
}

private fun formatTranslatorLanguageDisplay(
    code: String,
    fallbackName: String,
    displayLocale: Locale
): String {
    val locale = Locale.forLanguageTag(code)
    val display = locale.getDisplayName(displayLocale).trim()
    val chosen = if (display.isNotBlank() && !display.equals(code, ignoreCase = true)) {
        display
    } else {
        fallbackName
    }
    return chosen.replaceFirstChar { ch ->
        if (ch.isLowerCase()) ch.titlecase(displayLocale) else ch.toString()
    }
}

@Composable
private fun LanguageSelectRow(
    label: String,
    selectedDisplay: String,
    fg: Color,
    fgSecondary: Color,
    accent: Color,
    onClick: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp)
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = label,
                color = fgSecondary,
                fontSize = 12.sp
            )
            Text(
                text = selectedDisplay,
                color = fg,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            text = "▾",
            color = accent,
            fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun TranslatorLanguagePickerDialog(
    title: String,
    languages: List<TranslatorLanguage>,
    includeAuto: Boolean,
    autoLabel: String,
    selectedCode: String,
    surface: Color,
    fg: Color,
    fgSecondary: Color,
    accent: Color,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    val displayLocale = remember { Locale.getDefault() }

    val sortedItems = remember(languages, includeAuto, autoLabel, displayLocale) {
        val mapped = languages
            .map { lang ->
                val localized = formatTranslatorLanguageDisplay(lang.code, lang.name, displayLocale)
                Triple(lang.code, localized, lang.name)
            }
            .sortedBy { it.second.lowercase(displayLocale) }
        if (includeAuto) {
            listOf(Triple("auto", autoLabel, "auto")) + mapped
        } else {
            mapped
        }
    }

    val filtered = remember(sortedItems, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) {
            sortedItems
        } else {
            sortedItems.filter { [code, localized, englishName] ->
                code.lowercase().contains(q) ||
                    localized.lowercase().contains(q) ||
                    englishName.lowercase().contains(q)
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = surface,
        title = {
            Text(text = title, color = fg, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = {
                        Text(
                            text = stringResource(R.string.settings_search_language),
                            color = fgSecondary
                        )
                    },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = fg,
                        unfocusedTextColor = fg,
                        focusedBorderColor = accent,
                        unfocusedBorderColor = fgSecondary.copy(alpha = 0.45f)
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp)
                ) {
                    items(filtered, key = { it.first }) { [code, localized, _] ->
                        val isSelected = code.equals(selectedCode, ignoreCase = true)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelect(code) }
                                .padding(horizontal = 4.dp, vertical = 10.dp)
                        ) {
                            Text(
                                text = if (code == "auto") localized else "$localized ($code)",
                                color = if (isSelected) accent else fg,
                                fontSize = 14.sp,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).padding(end = 8.dp)
                            )
                            if (isSelected) {
                                Text(
                                    text = "✓",
                                    color = accent,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                        HorizontalDivider(color = fg.copy(alpha = 0.07f))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(R.string.action_close), color = accent)
            }
        }
    )
}
