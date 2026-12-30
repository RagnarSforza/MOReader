package com.moreader

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moreader.core.AppSettings
import com.moreader.core.NavigablePlugin
import com.moreader.core.PluginHost
import com.moreader.core.ReaderPlugin
import com.moreader.plugin.tutorial.DefaultTutorialPlugin
import com.moreader.core.ThemeTokens

sealed interface AppRoute {
    data object Bookshelf : AppRoute
    data object Settings : AppRoute
    data class Plugin(val routeId: String) : AppRoute

    fun toStorageKey(): String = when (this) {
        Bookshelf -> "bookshelf"
        Settings -> "settings"
        is Plugin -> "plugin:$routeId"
    }

    companion object {
        fun fromStorageKey(key: String): AppRoute = when {
            key == "bookshelf" -> Bookshelf
            key == "settings" -> Settings
            key.startsWith("plugin:") -> Plugin(key.removePrefix("plugin:"))
            else -> Bookshelf
        }
    }
}

class PluginStateStore {
    private val states = mutableMapOf<String, Any>()

    @Suppress("UNCHECKED_CAST")
    fun <T : Any> getOrPut(key: String, defaultValue: () -> T): T {
        return states.getOrPut(key, defaultValue) as T
    }
}

data class TopBarMenuItem(
    val label: String,
    val enabled: Boolean = true,
    val onClick: () -> Unit
)

data class PluginScreenContext(
    val host: PluginHost,
    val plugin: NavigablePlugin,
    val registry: PluginScreenRegistry,
    val settings: AppSettings,
    val tokens: ThemeTokens,
    val stateStore: PluginStateStore,
    val currentRoute: AppRoute,
    val onSettingsChange: (AppSettings) -> Unit,
    val onNavigate: (AppRoute) -> Unit,
    val onBackToShelf: () -> Unit,
    val onOpenBook: (ShelfBook) -> Unit,
    val onBookFileAdded: suspend (fileUri: String, fileName: String, metaHint: BookMetaHint?) -> Unit,
    val onBookFileRemoved: suspend (fileUri: String) -> Unit
)

class PluginScreenRegistry {
    private val screens = mutableMapOf<String, @Composable (PluginScreenContext) -> Unit>()
    private val titleResByKey = mutableMapOf<String, Int>()

    fun register(
        routeId: String,
        menuTitleKey: String? = null,
        @StringRes titleResId: Int? = null,
        content: @Composable (PluginScreenContext) -> Unit
    ) {
        screens[routeId] = content
        if (menuTitleKey != null && titleResId != null) {
            titleResByKey[menuTitleKey] = titleResId
        }
    }

    fun getScreen(routeId: String): (@Composable (PluginScreenContext) -> Unit)? = screens[routeId]

    @StringRes
    fun resolveTitleRes(menuTitleKey: String): Int? = titleResByKey[menuTitleKey]
}

val LocalActiveBookAction = compositionLocalOf<(() -> Unit)?> { null }

@Composable
fun resolvePluginMenuTitle(plugin: NavigablePlugin, registry: PluginScreenRegistry): String {
    val resId = registry.resolveTitleRes(plugin.menuTitleKey)
    if (resId != null) return stringResource(resId)
    return (plugin as? ReaderPlugin)?.name ?: plugin.routeId
}

@Composable
fun AppNavigationMenuButton(
    tokens: ThemeTokens,
    host: PluginHost,
    registry: PluginScreenRegistry,
    currentRoute: AppRoute,
    onNavigate: (AppRoute) -> Unit,
    modifier: Modifier = Modifier,
    isReading: Boolean = false,
    onOpenActiveBook: (() -> Unit)? = LocalActiveBookAction.current,
    extraMenuItems: List<TopBarMenuItem> = emptyList()
) {
    val fg = Color(tokens.textPrimary)
    val surface = Color(tokens.surface)
    val accent = Color(tokens.accent)
    var menuExpanded by remember { mutableStateOf(false) }
    val navigablePlugins = remember(host) { host.getNavigablePlugins() }

    val tutorialTargets = LocalTutorialTargets.current
    Box(modifier = modifier.tutorialTarget(DefaultTutorialPlugin.TARGET_TOPBAR_MENU)) {
        Text(
            text = "⋮",
            color = accent,
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
                .clickable {
                    tutorialTargets?.notifyInteraction(DefaultTutorialPlugin.TARGET_TOPBAR_MENU)
                    menuExpanded = true
                }
                .padding(horizontal = 8.dp, vertical = 4.dp)
        )

        DropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = { menuExpanded = false },
            modifier = Modifier.background(surface)
        ) {
            val bookshelfSelected = !isReading && currentRoute == AppRoute.Bookshelf
            DropdownMenuItem(
                text = {
                    Text(
                        text = stringResource(R.string.menu_bookshelf),
                        color = if (bookshelfSelected) accent else fg,
                        fontWeight = if (bookshelfSelected) FontWeight.SemiBold else FontWeight.Normal
                    )
                },
                onClick = {
                    menuExpanded = false
                    onNavigate(AppRoute.Bookshelf)
                }
            )

            DropdownMenuItem(
                enabled = isReading || onOpenActiveBook != null,
                text = {
                    Text(
                        text = stringResource(R.string.action_read),
                        color = when {
                            isReading -> accent
                            onOpenActiveBook != null -> fg
                            else -> fg.copy(alpha = 0.45f)
                        },
                        fontWeight = if (isReading) FontWeight.SemiBold else FontWeight.Normal
                    )
                },
                onClick = {
                    menuExpanded = false
                    onOpenActiveBook?.invoke()
                }
            )

            navigablePlugins.forEach { plugin ->
                val pluginRoute = AppRoute.Plugin(plugin.routeId)
                val selected = !isReading && currentRoute == pluginRoute
                val label = resolvePluginMenuTitle(plugin, registry)
                DropdownMenuItem(
                    text = {
                        Text(
                            text = label,
                            color = if (selected) accent else fg,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                        )
                    },
                    onClick = {
                        menuExpanded = false
                        onNavigate(pluginRoute)
                    }
                )
            }

            val settingsSelected = !isReading && currentRoute == AppRoute.Settings
            DropdownMenuItem(
                text = {
                    Text(
                        text = stringResource(R.string.settings_title),
                        color = if (settingsSelected) accent else fg,
                        fontWeight = if (settingsSelected) FontWeight.SemiBold else FontWeight.Normal
                    )
                },
                onClick = {
                    menuExpanded = false
                    onNavigate(AppRoute.Settings)
                }
            )

            if (extraMenuItems.isNotEmpty()) {
                HorizontalDivider(
                    color = fg.copy(alpha = 0.14f),
                    modifier = Modifier.padding(vertical = 4.dp)
                )
            }

            extraMenuItems.forEach { item ->
                DropdownMenuItem(
                    enabled = item.enabled,
                    text = {
                        Text(
                            text = item.label,
                            color = if (item.enabled) fg else fg.copy(alpha = 0.45f),
                            fontWeight = FontWeight.Normal
                        )
                    },
                    onClick = {
                        menuExpanded = false
                        item.onClick()
                    }
                )
            }
        }
    }
}

@Composable
fun AppTopBar(
    title: String,
    tokens: ThemeTokens,
    host: PluginHost,
    registry: PluginScreenRegistry,
    currentRoute: AppRoute,
    onNavigate: (AppRoute) -> Unit,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    onOpenActiveBook: (() -> Unit)? = LocalActiveBookAction.current,
    extraMenuItems: List<TopBarMenuItem> = emptyList(),
    actions: @Composable RowScope.() -> Unit = {}
) {
    val fg = Color(tokens.textPrimary)
    val accent = Color(tokens.accent)

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f)
        ) {
            if (onBack != null) {
                Text(
                    text = "←",
                    color = accent,
                    fontSize = 24.sp,
                    modifier = Modifier
                        .clickable(onClick = onBack)
                        .padding(end = 14.dp, top = 4.dp, bottom = 4.dp)
                )
            }
            Text(
                text = title,
                color = fg,
                fontSize = 22.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            actions()

            AppNavigationMenuButton(
                tokens = tokens,
                host = host,
                registry = registry,
                currentRoute = currentRoute,
                onNavigate = onNavigate,
                onOpenActiveBook = onOpenActiveBook,
                extraMenuItems = extraMenuItems
            )
        }
    }
}
