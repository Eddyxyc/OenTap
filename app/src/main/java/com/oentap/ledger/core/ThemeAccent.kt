package com.oentap.ledger.core

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import androidx.annotation.AttrRes
import androidx.annotation.ColorInt
import androidx.annotation.StyleRes
import androidx.appcompat.R.attr.colorPrimary
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.res.use
import com.google.android.material.R.attr.colorOnPrimary
import com.google.android.material.R.attr.colorOnPrimaryContainer
import com.google.android.material.R.attr.colorPrimaryContainer
import com.oentap.ledger.R

/** XML、Compose 和非 Activity 上下文共用的主题色来源。 */
object ThemeAccent {
    internal enum class Preset(val key: String, val title: String, @StyleRes val overlay: Int) {
        Blue("blue", "蓝色", R.style.OenTapAccent_Blue),
        Teal("teal", "青绿", R.style.OenTapAccent_Teal),
        Violet("violet", "紫色", R.style.OenTapAccent_Violet),
        Orange("orange", "暖橙", R.style.OenTapAccent_Orange),
        Rose("rose", "玫红", R.style.OenTapAccent_Rose),
        Green("green", "草绿", R.style.OenTapAccent_Green)
    }

    internal val supportsDynamic get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    internal fun selected(settings: Settings): Preset {
        val key = settings.themeAccent
        return Preset.entries.firstOrNull { it.key == key } ?: Preset.Blue
    }

    internal fun dynamic(context: Context) = supportsDynamic && Settings.get(context).dynamicTheme

    @StyleRes
    internal fun overlay(context: Context): Int {
        if (!dynamic(context)) return selected(Settings.get(context)).overlay
        // Android 12/13 用系统色阶，Android 14 起使用含系统对比度设置的语义色。
        val night = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        return if (night == Configuration.UI_MODE_NIGHT_YES) {
            R.style.ThemeOverlay_Material3_DynamicColors_Dark
        } else {
            R.style.ThemeOverlay_Material3_DynamicColors_Light
        }
    }

    internal var revision by mutableIntStateOf(0)
        private set

    internal fun notifyChanged() { revision++ }

    @ColorInt
    private fun read(context: Context, @AttrRes attr: Int, @StyleRes style: Int = overlay(context)): Int =
        context.obtainStyledAttributes(style, intArrayOf(attr)).use { it.getColor(0, 0) }

    @ColorInt internal fun swatch(context: Context, preset: Preset) = read(context, colorPrimary, preset.overlay)
    @ColorInt @JvmStatic fun primary(context: Context) = read(context, colorPrimary)
    @ColorInt @JvmStatic fun onPrimary(context: Context) = read(context, colorOnPrimary)
    @ColorInt @JvmStatic fun primaryContainer(context: Context) = read(context, colorPrimaryContainer)
    @ColorInt @JvmStatic fun onPrimaryContainer(context: Context) = read(context, colorOnPrimaryContainer)
}
