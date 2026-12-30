package com.moreader

import android.annotation.SuppressLint
import android.content.Context
import android.provider.Settings
import android.view.Window
import android.view.WindowManager
import kotlin.math.roundToInt

object BrightnessController {

    const val MIN_HARDWARE_BRIGHTNESS = 0.01f
    const val MIN_CSS_BRIGHTNESS = 0.01f
    // От 1.00f (100% экрана) до 0.01f (1% экрана), затем ещё 99% вниз средствами CSS (-0.98f -> CSS brightness 1%)
    const val MIN_BRIGHTNESS = MIN_HARDWARE_BRIGHTNESS - 0.99f
    const val MAX_BRIGHTNESS = 1.0f

    fun applyDelta(current: Float, deltaFraction: Float): Float =
        (current + deltaFraction).coerceIn(MIN_BRIGHTNESS, MAX_BRIGHTNESS)

    /**
     * Аппаратная яркость окна Android (0.01f..1.0f).
     * Значения ниже 0.01f фиксируют аппаратную яркость на минимуме 1%, а дальнейшее
     * затемнение выполняется через [cssBrightness].
     */
    fun windowBrightness(level: Float): Float =
        level.coerceIn(MIN_HARDWARE_BRIGHTNESS, MAX_BRIGHTNESS)

    /**
     * Коэффициент CSS `filter: brightness(...)` в диапазоне `0.01f..1.0f`.
     * Для аппаратной зоны (`>= 0.01f`) равен `1.0f`; ниже `0.01f` линейно снижается
     * ещё на 99% (до `0.01f`).
     */
    fun cssBrightness(level: Float): Float {
        if (level >= MIN_HARDWARE_BRIGHTNESS) return 1.0f
        val extraDim = (MIN_HARDWARE_BRIGHTNESS - level).coerceIn(0f, 0.99f)
        return (1.0f - extraDim).coerceIn(MIN_CSS_BRIGHTNESS, 1.0f)
    }

    fun isCssDimmed(level: Float): Boolean = level < MIN_HARDWARE_BRIGHTNESS - 0.0005f

    /**
     * Процент для отображения пользователю:
     * - `1..100` — аппаратная яркость экрана (1%..100%),
     * - `-1..-99` — дополнительное CSS-затемнение ниже 1% аппаратной яркости.
     */
    fun toPercent(brightness: Float): Int {
        val clamped = brightness.coerceIn(MIN_BRIGHTNESS, MAX_BRIGHTNESS)
        return if (clamped >= MIN_HARDWARE_BRIGHTNESS - 0.0005f) {
            (clamped.coerceIn(MIN_HARDWARE_BRIGHTNESS, MAX_BRIGHTNESS) * 100f)
                .roundToInt()
                .coerceIn(1, 100)
        } else {
            -(((MIN_HARDWARE_BRIGHTNESS - clamped) * 100f).roundToInt().coerceIn(1, 99))
        }
    }

    fun normalizeSystemBrightness(raw: Int, maxValue: Int = 255): Float {
        val safeMax = maxValue.coerceAtLeast(1)
        return (raw.toFloat() / safeMax.toFloat()).coerceIn(MIN_HARDWARE_BRIGHTNESS, MAX_BRIGHTNESS)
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
            current.coerceIn(MIN_HARDWARE_BRIGHTNESS, MAX_BRIGHTNESS)
        } else {
            readSystemBrightness(context)
        }
    }

    fun applyWindowBrightness(window: Window, brightness: Float, force: Boolean = false) {
        val clamped = windowBrightness(brightness)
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
