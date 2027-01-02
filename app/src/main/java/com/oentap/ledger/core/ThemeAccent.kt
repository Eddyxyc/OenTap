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
import androidx.core.graphics.ColorUtils
import com.google.android.material.R as MaterialR
import com.google.android.material.color.ColorResourcesOverride
import com.google.android.material.color.MaterialColors
import com.google.android.material.color.utilities.Hct
import com.oentap.ledger.R

/** XML、Compose 和非 Activity 上下文共用的主题色来源。 */
object ThemeAccent {
    internal enum class Preset(val key: String, val title: String, @StyleRes val overlay: Int) {
        Blue("blue", "蓝色", R.style.OenTapAccent_Blue),
        Teal("teal", "青绿", R.style.OenTapAccent_Teal),
        Violet("violet", "紫色", R.style.OenTapAccent_Violet),
        Orange("orange", "暖橙", R.style.OenTapAccent_Orange),
        Rose("rose", "玫红", R.style.OenTapAccent_Rose),
        Green("green", "草绿", R.style.OenTapAccent_Green),
        Custom("custom", "自定义", R.style.OenTapAccent_Custom)
    }

    internal data class Palette(
        @ColorInt val primary: Int,
        @ColorInt val onPrimary: Int,
        @ColorInt val primaryContainer: Int,
        @ColorInt val onPrimaryContainer: Int
    )

    internal val supportsDynamic get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    /** 自定义色需要 ResourcesLoader（ColorResourcesOverride），即 Android 11+。 */
    internal val supportsCustom get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R

    internal fun selected(settings: Settings): Preset {
        val key = settings.themeAccent
        return Preset.entries.firstOrNull { it.key == key } ?: Preset.Blue
    }

    internal fun dynamic(context: Context) = supportsDynamic && Settings.get(context).dynamicTheme

    /** 当前是否处于自定义主题色模式（不考虑旧系统回退）。 */
    internal fun isCustom(context: Context): Boolean {
        if (!supportsCustom) return false
        val settings = Settings.get(context)
        return !settings.dynamicTheme && selected(settings) == Preset.Custom
    }

    private fun isNight(context: Context): Boolean =
        (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    /** 从用户选的种子色生成主题色组：主色保留所选颜色，容器色按 Material 明暗色调生成。 */
    internal fun customPalette(color: Int, dark: Boolean): Palette {
        val primary = color or 0xFF000000.toInt()
        val onPrimary = if (ColorUtils.calculateLuminance(primary) > 0.5) {
            0xFF000000.toInt()
        } else {
            0xFFFFFFFF.toInt()
        }
        val hct = Hct.fromInt(primary)
        val container = (Hct.from(hct.hue, hct.chroma, if (dark) 30.0 else 90.0).toInt() and 0x00FFFFFF) or 0xFF000000.toInt()
        val onContainer = (Hct.from(hct.hue, hct.chroma, if (dark) 90.0 else 10.0).toInt() and 0x00FFFFFF) or 0xFF000000.toInt()
        return Palette(primary, onPrimary, container, onContainer)
    }

    internal fun customPalette(context: Context): Palette =
        customPalette(Settings.get(context).customAccentColor, isNight(context))

    @StyleRes
    internal fun overlay(context: Context): Int {
        val settings = Settings.get(context)
        if (dynamic(context)) {
            // Android 12/13 用系统色阶，Android 14 起使用含系统对比度设置的语义色。
            return if (isNight(context)) {
                R.style.ThemeOverlay_Material3_DynamicColors_Dark
            } else {
                R.style.ThemeOverlay_Material3_DynamicColors_Light
            }
        }
        val preset = selected(settings)
        if (preset == Preset.Custom && !supportsCustom) {
            return nearestPreset(context, settings.customAccentColor).overlay
        }
        return preset.overlay
    }

    internal var revision by mutableIntStateOf(0)
        private set

    internal fun notifyChanged() { revision++ }

    @ColorInt
    private fun read(context: Context, @AttrRes attr: Int, @StyleRes style: Int = overlay(context)): Int =
        context.obtainStyledAttributes(style, intArrayOf(attr)).use { it.getColor(0, 0) }

    @ColorInt internal fun swatch(context: Context, preset: Preset): Int = when {
        preset != Preset.Custom -> read(context, colorPrimary, preset.overlay)
        supportsCustom -> customPalette(context).primary
        else -> read(context, colorPrimary, nearestPreset(context, Settings.get(context).customAccentColor).overlay)
    }

    private fun nearestPreset(context: Context, color: Int): Preset {
        val r = (color shr 16) and 0xFF
        val g = (color shr 8) and 0xFF
        val b = color and 0xFF
        return Preset.entries.filter { it != Preset.Custom }.minByOrNull { preset ->
            val swatch = read(context, colorPrimary, preset.overlay)
            val dr = r - ((swatch shr 16) and 0xFF)
            val dg = g - ((swatch shr 8) and 0xFF)
            val db = b - (swatch and 0xFF)
            dr * dr + dg * dg + db * db
        } ?: Preset.Blue
    }

    private fun customActive(context: Context): Palette? {
        if (!supportsCustom) return null
        val settings = Settings.get(context)
        if (settings.dynamicTheme || selected(settings) != Preset.Custom) return null
        return customPalette(context)
    }

    @ColorInt @JvmStatic fun primary(context: Context): Int {
        customActive(context)?.let { return it.primary }
        return read(context, colorPrimary)
    }

    @ColorInt @JvmStatic fun onPrimary(context: Context): Int {
        customActive(context)?.let { return it.onPrimary }
        return read(context, MaterialR.attr.colorOnPrimary)
    }

    @ColorInt @JvmStatic fun primaryContainer(context: Context): Int {
        customActive(context)?.let { return it.primaryContainer }
        return read(context, MaterialR.attr.colorPrimaryContainer)
    }

    @ColorInt @JvmStatic fun onPrimaryContainer(context: Context): Int {
        customActive(context)?.let { return it.onPrimaryContainer }
        return read(context, MaterialR.attr.colorOnPrimaryContainer)
    }

    /**
     * Android 11+：给活动资源加 ResourcesLoader，把自定义主题色写进 OenTapAccent.Custom 引用的色值。
     * Material 的 ColorResourcesOverride 会顺带应用 PersonalizedColors 主题覆盖，因此把其余角色
     * 映射回当前主题已有颜色，避免表面色等被改掉。
     */
    internal fun applyCustomOverrides(context: Context) {
        if (!supportsCustom) return
        val settings = Settings.get(context)
        if (settings.dynamicTheme || selected(settings) != Preset.Custom) return
        val palette = customPalette(context)
        fun attr(@AttrRes attr: Int, fallback: Int): Int = MaterialColors.getColor(context, attr, fallback)
        val surface = attr(MaterialR.attr.colorSurface, 0xFFFEF7FF.toInt())
        val onSurface = attr(MaterialR.attr.colorOnSurface, 0xFF1B1B1F.toInt())
        val onSurfaceVariant = attr(MaterialR.attr.colorOnSurfaceVariant, onSurface)
        val surfaceInverse = attr(MaterialR.attr.colorSurfaceInverse, onSurface)
        val onSurfaceInverse = attr(MaterialR.attr.colorOnSurfaceInverse, surface)
        val outline = attr(MaterialR.attr.colorOutline, onSurfaceVariant)
        val outlineVariant = attr(MaterialR.attr.colorOutlineVariant, outline)
        val error = attr(R.attr.colorError, 0xFFB3261E.toInt())
        val onError = attr(MaterialR.attr.colorOnError, 0xFFFFFFFF.toInt())
        val errorContainer = attr(MaterialR.attr.colorErrorContainer, 0xFFF9DEDC.toInt())
        val onErrorContainer = attr(MaterialR.attr.colorOnErrorContainer, 0xFF410E0B.toInt())
        val map = HashMap<Int, Int>()
        // 自定义覆盖样式 OenTapAccent.Custom 引用的四个颜色资源。
        map[R.color.oen_custom_accent_primary] = palette.primary
        map[R.color.oen_custom_accent_on_primary] = palette.onPrimary
        map[R.color.oen_custom_accent_primary_container] = palette.primaryContainer
        map[R.color.oen_custom_accent_on_primary_container] = palette.onPrimaryContainer
        // 保留当前主题的其余颜色角色，让 PersonalizedColors 覆盖不改变界面表面。
        map[MaterialR.color.material_personalized_color_primary] = palette.primary
        map[MaterialR.color.material_personalized_color_on_primary] = palette.onPrimary
        map[MaterialR.color.material_personalized_color_primary_inverse] = attr(MaterialR.attr.colorPrimaryInverse, onSurface)
        map[MaterialR.color.material_personalized_color_primary_container] = palette.primaryContainer
        map[MaterialR.color.material_personalized_color_on_primary_container] = palette.onPrimaryContainer
        map[MaterialR.color.material_personalized_color_secondary] = attr(MaterialR.attr.colorSecondary, onSurfaceVariant)
        map[MaterialR.color.material_personalized_color_on_secondary] = attr(MaterialR.attr.colorOnSecondary, onSurface)
        map[MaterialR.color.material_personalized_color_secondary_container] = attr(MaterialR.attr.colorSecondaryContainer, palette.primaryContainer)
        map[MaterialR.color.material_personalized_color_on_secondary_container] = attr(MaterialR.attr.colorOnSecondaryContainer, onSurface)
        map[MaterialR.color.material_personalized_color_tertiary] = attr(MaterialR.attr.colorTertiary, palette.primary)
        map[MaterialR.color.material_personalized_color_on_tertiary] = attr(MaterialR.attr.colorOnTertiary, onSurface)
        map[MaterialR.color.material_personalized_color_tertiary_container] = attr(MaterialR.attr.colorTertiaryContainer, palette.primaryContainer)
        map[MaterialR.color.material_personalized_color_on_tertiary_container] = attr(MaterialR.attr.colorOnTertiaryContainer, onSurface)
        map[MaterialR.color.material_personalized_color_background] = attr(android.R.attr.colorBackground, surface)
        map[MaterialR.color.material_personalized_color_on_background] = attr(MaterialR.attr.colorOnBackground, onSurface)
        map[MaterialR.color.material_personalized_color_surface] = surface
        map[MaterialR.color.material_personalized_color_on_surface] = onSurface
        map[MaterialR.color.material_personalized_color_surface_variant] = attr(MaterialR.attr.colorSurfaceVariant, surface)
        map[MaterialR.color.material_personalized_color_on_surface_variant] = onSurfaceVariant
        map[MaterialR.color.material_personalized_color_surface_inverse] = surfaceInverse
        map[MaterialR.color.material_personalized_color_on_surface_inverse] = onSurfaceInverse
        map[MaterialR.color.material_personalized_color_surface_bright] = attr(MaterialR.attr.colorSurfaceBright, surface)
        map[MaterialR.color.material_personalized_color_surface_dim] = attr(MaterialR.attr.colorSurfaceDim, surface)
        map[MaterialR.color.material_personalized_color_surface_container] = attr(MaterialR.attr.colorSurfaceContainer, surface)
        map[MaterialR.color.material_personalized_color_surface_container_low] = attr(MaterialR.attr.colorSurfaceContainerLow, surface)
        map[MaterialR.color.material_personalized_color_surface_container_high] = attr(MaterialR.attr.colorSurfaceContainerHigh, surface)
        map[MaterialR.color.material_personalized_color_surface_container_lowest] = attr(MaterialR.attr.colorSurfaceContainerLowest, surface)
        map[MaterialR.color.material_personalized_color_surface_container_highest] = attr(MaterialR.attr.colorSurfaceContainerHighest, surface)
        map[MaterialR.color.material_personalized_color_outline] = outline
        map[MaterialR.color.material_personalized_color_outline_variant] = outlineVariant
        map[MaterialR.color.material_personalized_color_error] = error
        map[MaterialR.color.material_personalized_color_on_error] = onError
        map[MaterialR.color.material_personalized_color_error_container] = errorContainer
        map[MaterialR.color.material_personalized_color_on_error_container] = onErrorContainer
        map[MaterialR.color.material_personalized_color_primary_text] = onSurface
        map[MaterialR.color.material_personalized_color_primary_text_inverse] = onSurfaceInverse
        map[MaterialR.color.material_personalized_color_secondary_text] = onSurfaceVariant
        map[MaterialR.color.material_personalized_color_secondary_text_inverse] = onSurfaceInverse
        map[MaterialR.color.material_personalized_primary_text_disable_only] =
            (onSurface and 0x00FFFFFF) or 0x61000000
        map[MaterialR.color.material_personalized_primary_inverse_text_disable_only] =
            (onSurfaceInverse and 0x00FFFFFF) or 0x61000000
        map[MaterialR.color.material_personalized_hint_foreground] = onSurfaceVariant
        map[MaterialR.color.material_personalized_hint_foreground_inverse] = onSurfaceInverse
        map[MaterialR.color.material_personalized__highlighted_text] =
            (palette.primary and 0x00FFFFFF) or 0x66000000
        map[MaterialR.color.material_personalized__highlighted_text_inverse] =
            (palette.primary and 0x00FFFFFF) or 0x66000000
        map[MaterialR.color.material_personalized_color_control_activated] = palette.primary
        map[MaterialR.color.material_personalized_color_control_normal] = onSurfaceVariant
        map[MaterialR.color.material_personalized_color_control_highlight] =
            (palette.primary and 0x00FFFFFF) or 0x26000000
        ColorResourcesOverride.getInstance()?.applyIfPossible(context, map)
    }
}
