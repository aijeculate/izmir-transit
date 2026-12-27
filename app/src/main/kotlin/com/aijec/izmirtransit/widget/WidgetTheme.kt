package com.aijec.izmirtransit.widget

import android.content.Context
import android.os.Build
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
import com.aijec.izmirtransit.core.model.AccentTheme
import com.aijec.izmirtransit.core.ui.accentColors

/** Light or dark: with the phone, or fixed. */
enum class WidgetMode { PHONE, LIGHT, DARK, AMOLED }

/** How one widget looks, set per widget on its setup screen. The defaults are the look widgets always had. */
data class WidgetTheme(
    val mode: WidgetMode = WidgetMode.PHONE,
    /** Null takes the accent from the wallpaper (Android 12 and later). */
    val accent: AccentTheme? = AccentTheme.OCEAN,
    /** Background strength in percent; lower lets the wallpaper through. */
    val opacity: Int = 100,
    /** Buses in ESHOT red, or in the accent. */
    val busInLineColor: Boolean = true,
) {
    companion object {
        const val MIN_OPACITY = 20
        val wallpaperAccentAvailable: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    }
}

/** Themes of placed widgets, by app-widget id (unique across both kinds of widget). */
object WidgetThemes {
    private const val WALLPAPER = "WALLPAPER"

    private fun prefs(context: Context) = context.getSharedPreferences("widget_themes", Context.MODE_PRIVATE)

    fun get(context: Context, appWidgetId: Int): WidgetTheme = decode(prefs(context).getString("$appWidgetId", null))

    fun set(context: Context, appWidgetId: Int, theme: WidgetTheme) = prefs(context).edit().putString("$appWidgetId", encode(theme)).apply()

    fun remove(context: Context, appWidgetId: Int) = prefs(context).edit().remove("$appWidgetId").apply()

    fun encode(theme: WidgetTheme): String =
        listOf(theme.mode.name, theme.accent?.name ?: WALLPAPER, theme.opacity, theme.busInLineColor).joinToString("|")

    fun decode(text: String?): WidgetTheme {
        val parts = text?.split('|') ?: return WidgetTheme()
        val default = WidgetTheme()
        return WidgetTheme(
            mode = WidgetMode.entries.firstOrNull { it.name == parts.getOrNull(0) } ?: default.mode,
            accent = if (parts.getOrNull(1) == WALLPAPER) null else AccentTheme.entries.firstOrNull { it.name == parts.getOrNull(1) } ?: default.accent,
            opacity = parts.getOrNull(2)?.toIntOrNull()?.coerceIn(WidgetTheme.MIN_OPACITY, 100) ?: default.opacity,
            busInLineColor = parts.getOrNull(3)?.toBooleanStrictOrNull() ?: default.busInLineColor,
        )
    }
}

/** The colours a theme comes to, as ARGB. */
data class WidgetPalette(
    val panel: Int,
    /** [panel] without its transparency, for the inside of hollow stops. */
    val panelSolid: Int,
    val text: Int,
    val secondary: Int,
    /** The part of the line the bus has left behind. */
    val past: Int,
    val accent: Int,
    val soft: Int,
    val onSoft: Int,
    val bus: Int,
    val busRim: Int,
    val busText: Int,
    val wheel: Int,
    val live: Int,
)

fun WidgetTheme.palette(context: Context, phoneIsDark: Boolean): WidgetPalette {
    val dark = when (mode) {
        WidgetMode.PHONE -> phoneIsDark
        WidgetMode.LIGHT -> false
        WidgetMode.DARK, WidgetMode.AMOLED -> true
    }
    val amoled = mode == WidgetMode.AMOLED
    val solid = if (amoled) 0xFF000000.toInt() else if (dark) 0xFF192028.toInt() else 0xFFFFFFFF.toInt()
    val text = if (amoled) 0xFFFFFFFF.toInt() else if (dark) 0xFFE8EDF3.toInt() else 0xFF1C2430.toInt()
    // Grey text gets lost on a wallpaper, so a see-through widget uses the main text colour.
    val seeThrough = opacity < 60
    val secondary = if (seeThrough) text else if (dark) 0xFFA9B4C1.toInt() else 0xFF55606E.toInt()
    val accentTheme = accent
    val accentArgb: Int
    val softArgb: Int
    val onSoftArgb: Int
    if (accentTheme == null && WidgetTheme.wallpaperAccentAvailable) {
        accentArgb = context.getColor(if (dark) android.R.color.system_accent1_200 else android.R.color.system_accent1_600)
        softArgb = context.getColor(if (dark) android.R.color.system_accent1_800 else android.R.color.system_accent1_100)
        onSoftArgb = context.getColor(if (dark) android.R.color.system_accent1_100 else android.R.color.system_accent1_900)
    } else {
        val colors = accentColors(accentTheme ?: AccentTheme.OCEAN, dark)
        accentArgb = colors.accent.toArgb()
        softArgb = colors.soft.toArgb()
        onSoftArgb = colors.onSoft.toArgb()
    }
    val alpha = opacity * 255 / 100
    return WidgetPalette(
        panel = ColorUtils.setAlphaComponent(solid, alpha),
        panelSolid = solid,
        text = text,
        secondary = secondary,
        // On a wallpaper the usual quiet grey would vanish.
        past = if (opacity < 90) (if (dark) 0xFF8D99A8.toInt() else 0xFF7C8896.toInt()) else if (amoled) 0xFF3A4450.toInt() else if (dark) 0xFF4A5767.toInt() else 0xFFC3CBD5.toInt(),
        accent = accentArgb,
        soft = ColorUtils.setAlphaComponent(softArgb, alpha),
        onSoft = if (seeThrough) text else onSoftArgb,
        bus = if (busInLineColor) ESHOT_RED else accentArgb,
        busRim = if (busInLineColor || dark) 0xFFFFFFFF.toInt() else 0xFF1C2430.toInt(),
        busText = if (busInLineColor || !dark) 0xFFFFFFFF.toInt() else 0xFF0B1A2E.toInt(),
        wheel = 0xFF192028.toInt(),
        live = if (dark) 0xFF38C172.toInt() else 0xFF1F9D57.toInt(),
    )
}

private const val ESHOT_RED = 0xFFD71920.toInt()
