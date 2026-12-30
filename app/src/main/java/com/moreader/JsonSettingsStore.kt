package com.moreader

import android.content.Context
import com.moreader.core.AppSettings
import com.moreader.core.AppearanceSettings
import com.moreader.core.LibrarySettings
import com.moreader.core.LibrarySortBy
import com.moreader.core.LibraryViewMode
import com.moreader.core.NotificationSettings
import com.moreader.core.OpdsCatalog
import com.moreader.core.OpdsProxyType
import com.moreader.core.SettingsStore
import com.moreader.core.TorProxySettings
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class JsonSettingsStore(context: Context) : SettingsStore {

    private val file = File(context.filesDir, "settings.json")

    override fun load(): AppSettings {
        if (!file.exists()) return AppSettings()
        return runCatching { fromJson(file.readText()) }.getOrElse { AppSettings() }
    }

    override fun save(settings: AppSettings) {
        file.writeText(toJson(settings))
    }

    override fun exportJson(): String = toJson(load())

    override fun importJson(json: String): AppSettings {
        val parsed = fromJson(json)
        save(parsed)
        return parsed
    }

    private fun toJson(s: AppSettings): String {
        val root = JSONObject()
        root.put("schemaVersion", 2)

        root.put("appearance", JSONObject().apply {
            put("languageTag", s.appearance.languageTag)
            put("themeId", s.appearance.themeId)
            put("useSystemTheme", s.appearance.useSystemTheme)
            put("showStatusBar", s.appearance.showStatusBar)
            put("showActionBar", s.appearance.showActionBar)
            put("brightnessSwipeEnabled", s.appearance.brightnessSwipeEnabled)
            s.appearance.customBrightness?.let { put("customBrightness", it.toDouble()) }
            put("keepScreenOn", s.appearance.keepScreenOn)
            put("volumeKeysTurnPages", s.appearance.volumeKeysTurnPages)
        })

        root.put("library", JSONObject().apply {
            put("scanOnStartup", s.library.scanOnStartup)
            put("scanDirectories", JSONArray(s.library.scanDirectories))
            put("showProgress", s.library.showProgress)
            put("showReaderProgress", s.library.showReaderProgress)
            put("showReaderPercent", s.library.showReaderPercent)
            put("showReaderTotalPages", s.library.showReaderTotalPages)
            put("showReaderChapterPages", s.library.showReaderChapterPages)
            put("viewMode", s.library.viewMode.name)
            put("gridColumns", s.library.gridColumns.coerceIn(2, 5))
            put("defaultSort", s.library.defaultSort.name)
            put("opdsCatalogs", JSONArray().apply {
                s.library.opdsCatalogs.forEach { cat ->
                    put(JSONObject().apply {
                        put("id", cat.id)
                        put("name", cat.name)
                        put("url", cat.url)
                        if (cat.torUrl.isNotBlank()) put("torUrl", cat.torUrl)
                        if (cat.useTor) put("useTor", true)
                    })
                }
            })
            put("torProxy", JSONObject().apply {
                put("type", s.library.torProxy.type.name)
                put("host", s.library.torProxy.host)
                put("port", s.library.torProxy.port)
            })
        })

        root.put("notifications", JSONObject().apply {
            put("hideAll", s.notifications.hideAll)
            put("showSyncMessages", s.notifications.showSyncMessages)
            put("showDownloadMessages", s.notifications.showDownloadMessages)
            put("showErrorMessages", s.notifications.showErrorMessages)
            put("showPermissionPrompts", s.notifications.showPermissionPrompts)
        })

        root.put("plugins", JSONObject().apply {
            s.pluginValues.forEach { (pluginId, map) ->
                put(pluginId, JSONObject(map))
            }
        })

        return root.toString(2)
    }

    private fun fromJson(raw: String): AppSettings {
        val root = JSONObject(raw)
        val defA = AppearanceSettings()
        val defL = LibrarySettings()
        val defN = NotificationSettings()

        val aObj = root.optJSONObject("appearance")
        val appearance = if (aObj == null) defA else AppearanceSettings(
            languageTag = aObj.optString("languageTag", defA.languageTag),
            themeId = aObj.optString("themeId", defA.themeId),
            useSystemTheme = aObj.optBoolean("useSystemTheme", defA.useSystemTheme),
            showStatusBar = aObj.optBoolean("showStatusBar", defA.showStatusBar),
            showActionBar = aObj.optBoolean("showActionBar", defA.showActionBar),
            brightnessSwipeEnabled = aObj.optBoolean("brightnessSwipeEnabled", defA.brightnessSwipeEnabled),
            customBrightness = if (aObj.has("customBrightness") && !aObj.isNull("customBrightness")) {
                val rawVal = aObj.optDouble("customBrightness", Double.NaN)
                if (rawVal.isFinite()) rawVal.toFloat().coerceIn(BrightnessController.MIN_BRIGHTNESS, BrightnessController.MAX_BRIGHTNESS) else null
            } else {
                defA.customBrightness
            },
            keepScreenOn = aObj.optBoolean("keepScreenOn", defA.keepScreenOn),
            volumeKeysTurnPages = aObj.optBoolean("volumeKeysTurnPages", defA.volumeKeysTurnPages)
        )

        val lObj = root.optJSONObject("library")
        val library = if (lObj == null) defL else LibrarySettings(
            scanOnStartup = lObj.optBoolean("scanOnStartup", defL.scanOnStartup),
            scanDirectories = lObj.optJSONArray("scanDirectories")?.let { arr ->
                (0 until arr.length())
                    .map { arr.getString(it).trim() }
                    .filter { it.isNotEmpty() }
                    .map { dir ->
                        when {
                            dir.equals("Downloads", ignoreCase = true) ||
                                dir.equals("Download", ignoreCase = true) ||
                                dir.equals("Books", ignoreCase = true) -> "Download/MOReader"
                            else -> dir
                        }
                    }
                    .distinct()
            } ?: defL.scanDirectories,
            showProgress = lObj.optBoolean("showProgress", defL.showProgress),
            showReaderProgress = lObj.optBoolean("showReaderProgress", defL.showReaderProgress),
            showReaderPercent = lObj.optBoolean("showReaderPercent", defL.showReaderPercent),
            showReaderTotalPages = lObj.optBoolean("showReaderTotalPages", defL.showReaderTotalPages),
            showReaderChapterPages = lObj.optBoolean("showReaderChapterPages", defL.showReaderChapterPages),
            viewMode = runCatching { LibraryViewMode.valueOf(lObj.optString("viewMode")) }.getOrDefault(defL.viewMode),
            gridColumns = lObj.optInt("gridColumns", defL.gridColumns).coerceIn(2, 5),
            defaultSort = runCatching { LibrarySortBy.valueOf(lObj.optString("defaultSort")) }.getOrDefault(defL.defaultSort),
            opdsCatalogs = lObj.optJSONArray("opdsCatalogs")?.let { arr ->
                (0 until arr.length()).mapNotNull { i ->
                    val o = arr.optJSONObject(i) ?: return@mapNotNull null
                    OpdsCatalog(
                        id = o.optString("id"),
                        name = o.optString("name"),
                        url = o.optString("url"),
                        torUrl = o.optString("torUrl", ""),
                        useTor = o.optBoolean("useTor", false)
                    )
                }
            } ?: defL.opdsCatalogs,
            torProxy = lObj.optJSONObject("torProxy")?.let { tp ->
                val defTp = defL.torProxy
                TorProxySettings(
                    type = runCatching { OpdsProxyType.valueOf(tp.optString("type")) }.getOrDefault(defTp.type),
                    host = tp.optString("host", defTp.host).trim().ifBlank { defTp.host },
                    port = tp.optInt("port", defTp.port).coerceIn(1, 65535)
                )
            } ?: defL.torProxy
        )

        val nObj = root.optJSONObject("notifications")
        val notifications = if (nObj == null) defN else NotificationSettings(
            hideAll = nObj.optBoolean("hideAll", defN.hideAll),
            showSyncMessages = nObj.optBoolean("showSyncMessages", defN.showSyncMessages),
            showDownloadMessages = nObj.optBoolean("showDownloadMessages", defN.showDownloadMessages),
            showErrorMessages = nObj.optBoolean("showErrorMessages", defN.showErrorMessages),
            showPermissionPrompts = nObj.optBoolean("showPermissionPrompts", defN.showPermissionPrompts)
        )

        val plugins = mutableMapOf<String, Map<String, String>>()
        root.optJSONObject("plugins")?.let { pObj ->
            pObj.keys().forEach { pluginId ->
                val mapObj = pObj.optJSONObject(pluginId) ?: return@forEach
                val map = mutableMapOf<String, String>()
                mapObj.keys().forEach { k -> map[k] = mapObj.optString(k) }
                plugins[pluginId] = map
            }
        }

        return AppSettings(appearance, library, notifications, plugins)
    }
}
