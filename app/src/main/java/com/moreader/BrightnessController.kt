package com.moreader

import android.annotation.SuppressLint
import android.content.Context
import android.provider.Settings
import android.view.Window
import android.view.WindowManager
import kotlin.math.roundToInt

object BrightnessController {

    const val MIN_BRIGHTNESS = 0.01f
    const val MAX_BRIGHTNESS = 1.0f

    fun applyDelta(current: Float, deltaFraction: Float): Float =
        (current + deltaFraction).coerceIn(MIN_BRIGHTNESS, MAX_BRIGHTNESS)

    fun toPercent(brightness: Float): Int =
        (brightness.coerceIn(MIN_BRIGHTNESS, MAX_BRIGHTNESS) * 100f).roundToInt().coerceIn(1, 100)

    fun normalizeSystemBrightness(raw: Int, maxValue: Int = 255): Float {
        val safeMax = maxValue.coerceAtLeast(1)
        return (raw.toFloat() / safeMax.toFloat()).coerceIn(MIN_BRIGHTNESS, MAX_BRIGHTNESS)
    }

    @SuppressLint("DiscouragedApi")
    fun readSystemBrightness(context: Context): Float = runCatching {
        val raw = Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS)
        val maxId = context.resources.getIdentifier("config_screenBrightnessSettingMaximum", "integer", "android")
        val maxFromRes = if (maxId != 0) {
            runCatching { context.resources.getInteger(maxId) }.getOrDefault(255)
        } else {
            255
        }
        val effectiveMax = when {
            raw > maxFromRes && raw <= 4095 -> 4095
            raw > maxFromRes -> raw
            else -> maxFromRes.coerceAtLeast(255)
        }
        normalizeSystemBrightness(raw, effectiveMax)
    }.getOrDefault(0.5f)

    fun resolveCurrentBrightness(window: Window, context: Context): Float {
        val current = window.attributes.screenBrightness
        return if (current in 0f..1f) {
            current.coerceIn(MIN_BRIGHTNESS, MAX_BRIGHTNESS)
        } else {
            readSystemBrightness(context)
        }
    }

    fun applyWindowBrightness(window: Window, brightness: Float, force: Boolean = false) {
        val clamped = brightness.coerceIn(MIN_BRIGHTNESS, MAX_BRIGHTNESS)
        val attrs = window.attributes
        if (force || attrs.screenBrightness != clamped) {
            attrs.screenBrightness = clamped
            window.attributes = attrs
        }
    }

    fun resetWindowBrightness(window: Window) {
        val attrs = window.attributes
        if (attrs.screenBrightness != WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE) {
            attrs.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            window.attributes = attrs
        }
    }
}
