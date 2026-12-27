package com.aijec.izmirtransit.widget

import android.content.Context
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.aijec.izmirtransit.R
import com.aijec.izmirtransit.core.model.AccentTheme
import com.aijec.izmirtransit.core.ui.Calm
import com.aijec.izmirtransit.core.ui.LocalHaptics
import com.aijec.izmirtransit.core.ui.Panel
import com.aijec.izmirtransit.core.ui.SectionLabel
import com.aijec.izmirtransit.core.ui.SegmentedControl
import com.aijec.izmirtransit.core.ui.accentSwatch
import kotlin.math.roundToInt

/** Look, colour and background of a widget; the same controls on both setup screens. */
@Composable
fun WidgetThemeControls(theme: WidgetTheme, onChange: (WidgetTheme) -> Unit, showBusColour: Boolean) {
    val colors = Calm.colors
    SectionLabel(stringResource(R.string.widget_theme_mode))
    SegmentedControl(
        options = WidgetMode.entries,
        selected = theme.mode,
        onSelect = { onChange(theme.copy(mode = it)) },
        label = {
            stringResource(
                when (it) {
                    WidgetMode.PHONE -> R.string.widget_theme_phone
                    WidgetMode.LIGHT -> R.string.widget_theme_light
                    WidgetMode.DARK -> R.string.widget_theme_dark
                    WidgetMode.AMOLED -> R.string.widget_theme_amoled
                },
            )
        },
    )

    SectionLabel(stringResource(R.string.widget_theme_colour), trailing = {
        Text(accentName(theme.accent), style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
    })
    Panel(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            val options: List<AccentTheme?> = AccentTheme.entries + if (WidgetTheme.wallpaperAccentAvailable) listOf(null) else emptyList()
            options.forEach { accent -> Swatch(accent, selected = accent == theme.accent) { onChange(theme.copy(accent = accent)) } }
        }
    }

    val percent = stringResource(R.string.widget_theme_percent, theme.opacity)
    val background = stringResource(R.string.widget_theme_background)
    SectionLabel(background, trailing = { Text(percent, style = MaterialTheme.typography.labelMedium, color = colors.textSecondary) })
    Panel(Modifier.fillMaxWidth()) {
        Slider(
            value = theme.opacity.toFloat(),
            onValueChange = { onChange(theme.copy(opacity = (it / 5).roundToInt() * 5)) },
            valueRange = WidgetTheme.MIN_OPACITY.toFloat()..100f,
            colors = SliderDefaults.colors(thumbColor = colors.accent, activeTrackColor = colors.accent, inactiveTrackColor = colors.hairline),
            modifier = Modifier.fillMaxWidth().semantics {
                contentDescription = background
                stateDescription = percent
            },
        )
    }

    if (showBusColour) {
        SectionLabel(stringResource(R.string.widget_theme_bus))
        SegmentedControl(
            options = listOf(true, false),
            selected = theme.busInLineColor,
            onSelect = { onChange(theme.copy(busInLineColor = it)) },
            label = { stringResource(if (it) R.string.widget_theme_bus_line else R.string.widget_theme_bus_accent) },
        )
    }
}

@Composable
private fun accentName(accent: AccentTheme?): String = stringResource(
    when (accent) {
        AccentTheme.OCEAN -> R.string.widget_theme_colour_ocean
        AccentTheme.TEAL -> R.string.widget_theme_colour_teal
        AccentTheme.VIOLET -> R.string.widget_theme_colour_violet
        AccentTheme.CORAL -> R.string.widget_theme_colour_coral
        AccentTheme.GRAPHITE -> R.string.widget_theme_colour_graphite
        null -> R.string.widget_theme_colour_wallpaper
    },
)

@Composable
private fun Swatch(accent: AccentTheme?, selected: Boolean, onClick: () -> Unit) {
    val colors = Calm.colors
    val haptics = LocalHaptics.current
    val name = accentName(accent)
    Box(
        Modifier
            .size(44.dp)
            .clip(CircleShape)
            .then(if (selected) Modifier.border(2.5.dp, colors.text, CircleShape) else Modifier)
            .selectable(selected, role = Role.RadioButton) {
                if (!selected) haptics.tick()
                onClick()
            }
            .semantics { contentDescription = name },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(30.dp).clip(CircleShape).background(accent?.let(::accentSwatch) ?: wallpaperAccent(LocalContext.current)))
    }
}

private fun wallpaperAccent(context: Context): Color =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Color(context.getColor(android.R.color.system_accent1_500)) else Color.Gray

/** Something like a home screen behind a widget preview, so its transparency can be judged. */
@Composable
fun WallpaperBackdrop(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(modifier.fillMaxWidth().clip(Calm.PanelShape).background(Color(0xFF3E6E8E))) {
        Box(Modifier.align(Alignment.BottomStart).padding(end = 120.dp).size(190.dp).clip(CircleShape).background(Color(0xFF2C5674)))
        Box(Modifier.align(Alignment.BottomEnd).size(170.dp).clip(CircleShape).background(Color(0xFFE0925E)))
        Box(Modifier.padding(12.dp).align(Alignment.Center)) { content() }
    }
}
