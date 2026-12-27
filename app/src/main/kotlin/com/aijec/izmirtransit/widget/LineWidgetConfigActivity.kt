package com.aijec.izmirtransit.widget

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aijec.izmirtransit.R
import com.aijec.izmirtransit.core.data.repository.AppSettings
import com.aijec.izmirtransit.core.data.repository.FavouritesRepository
import com.aijec.izmirtransit.core.data.repository.LineRepository
import com.aijec.izmirtransit.core.data.repository.SettingsRepository
import com.aijec.izmirtransit.core.data.repository.TimetableRepository
import com.aijec.izmirtransit.core.model.Direction
import com.aijec.izmirtransit.core.model.Line
import com.aijec.izmirtransit.core.model.LineRoute
import com.aijec.izmirtransit.core.model.TransitMode
import com.aijec.izmirtransit.core.ui.Calm
import com.aijec.izmirtransit.core.ui.CalmRow
import com.aijec.izmirtransit.core.ui.CircleIconButton
import com.aijec.izmirtransit.core.ui.Hairline
import com.aijec.izmirtransit.core.ui.IzmirTheme
import com.aijec.izmirtransit.core.ui.LineBadge
import com.aijec.izmirtransit.core.ui.Panel
import com.aijec.izmirtransit.core.ui.PillButton
import com.aijec.izmirtransit.core.ui.PillSearchField
import com.aijec.izmirtransit.core.ui.ScreenHeader
import com.aijec.izmirtransit.core.ui.SectionLabel
import com.aijec.izmirtransit.core.ui.SegmentedControl
import com.aijec.izmirtransit.core.ui.TextAction
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.time.Clock
import javax.inject.Inject

/** A chosen line with what the setup screen needs to show it. */
internal class LineOption(val line: Line, val routes: List<LineRoute>) {
    fun route(direction: Direction) = routes.firstOrNull { it.direction == direction }
}

/**
 * Setup of the line widget, when it is placed and later from long-press → settings: up to
 * three bus lines, each with a direction and optionally a stop, and the widget's theme.
 */
@AndroidEntryPoint
class LineWidgetConfigActivity : AppCompatActivity() {
    @Inject lateinit var favourites: FavouritesRepository
    @Inject lateinit var lines: LineRepository
    @Inject lateinit var settings: SettingsRepository
    @Inject lateinit var clock: Clock

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val id = intent?.extras?.getInt(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID) ?: AppWidgetManager.INVALID_APPWIDGET_ID
        // Backing out leaves the widget unplaced (or unchanged).
        setResult(RESULT_CANCELED, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }
        val saved = LineChoices.get(this, id)
        setContent {
            val appSettings by produceState<AppSettings?>(null) { value = settings.settings.first() }
            val current = appSettings ?: return@setContent
            IzmirTheme(themeMode = current.themeMode, accentTheme = current.accent, style = current.style, haptics = current.haptics) {
                var choices by rememberSaveable(stateSaver = Saver({ LineChoices.encode(it) }, { LineChoices.decode(it) })) { mutableStateOf(saved) }
                var theme by rememberSaveable(stateSaver = Saver({ WidgetThemes.encode(it) }, { WidgetThemes.decode(it) })) { mutableStateOf(WidgetThemes.get(this, id)) }
                var picking by rememberSaveable { mutableStateOf<String?>(null) }
                var options by remember { mutableStateOf(emptyMap<String, LineOption>()) }
                LaunchedEffect(choices.map { it.lineCode }) {
                    choices.map { it.lineCode }.filter { it !in options }.forEach { code ->
                        lines.line(code)?.let { options = options + (code to LineOption(it, lines.routes(code).filter { r -> r.stops.size >= 2 })) }
                    }
                }
                val pickingRoute = choices.firstOrNull { it.lineCode == picking }?.let { options[it.lineCode]?.route(it.direction) }
                if (pickingRoute != null) {
                    BackHandler { picking = null }
                    StopPicker(
                        route = pickingRoute,
                        selected = choices.first { it.lineCode == picking }.stopCode,
                        onBack = { picking = null },
                        onChoose = { stop ->
                            choices = choices.map { if (it.lineCode == picking) it.copy(stopCode = stop) else it }
                            picking = null
                        },
                    )
                } else {
                    SetupScreen(
                        choices = choices,
                        options = options,
                        theme = theme,
                        isNew = saved.isEmpty(),
                        starred = ::starredLines,
                        search = ::searchLines,
                        clock = clock,
                        onChoices = { choices = it },
                        onTheme = { theme = it },
                        onPickStop = { picking = it },
                        onSave = { save(id, choices, theme) },
                    )
                }
            }
        }
    }

    /** Buses only: nothing else has live positions. */
    private suspend fun starredLines() = favourites.favourites.first().lineCodes.mapNotNull { lines.line(it) }.filter { it.mode == TransitMode.BUS }

    private suspend fun searchLines(query: String) = lines.search(query, limit = 40).filter { it.mode == TransitMode.BUS }

    private fun save(id: Int, choices: List<LineChoice>, theme: WidgetTheme) {
        LineChoices.set(this, id, choices)
        WidgetThemes.set(this, id, theme)
        LineWidgets.forget(id)
        setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
        WidgetRefreshWorker.schedule(applicationContext)
        // Starts live, so the first look at the widget is an up-to-date one.
        LineWidgetWorker.live(applicationContext)
        finish()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SetupScreen(
    choices: List<LineChoice>,
    options: Map<String, LineOption>,
    theme: WidgetTheme,
    isNew: Boolean,
    starred: suspend () -> List<Line>,
    search: suspend (String) -> List<Line>,
    clock: Clock,
    onChoices: (List<LineChoice>) -> Unit,
    onTheme: (WidgetTheme) -> Unit,
    onPickStop: (String) -> Unit,
    onSave: () -> Unit,
) {
    val colors = Calm.colors
    var adding by rememberSaveable { mutableStateOf(choices.isEmpty()) }
    Column(Modifier.fillMaxSize().background(colors.canvas).windowInsetsPadding(WindowInsets.safeDrawing)) {
        Text(
            stringResource(R.string.line_widget_setup_title), style = MaterialTheme.typography.headlineSmall, color = colors.text,
            modifier = Modifier.padding(16.dp),
        )
        // Stays in view while the theme changes below it; the keyboard needs its room, though.
        if (choices.isNotEmpty() && !WindowInsets.isImeVisible) Preview(choices, options, theme, clock, Modifier.padding(horizontal = 16.dp))
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
            SectionLabel(stringResource(R.string.line_widget_setup_lines))
            Column(Modifier.animateContentSize()) {
                choices.forEach { choice ->
                    options[choice.lineCode]?.let { option ->
                        ChosenLine(
                            choice, option,
                            onChange = { changed -> onChoices(choices.map { if (it.lineCode == changed.lineCode) changed else it }) },
                            onPickStop = { onPickStop(choice.lineCode) },
                            onRemove = {
                                onChoices(choices.filter { it.lineCode != choice.lineCode })
                                if (choices.size == 1) adding = true
                            },
                        )
                        Spacer(Modifier.height(8.dp))
                    }
                }
                if (choices.size < LineChoices.MAX_LINES) {
                    if (adding) {
                        AddLine(starred, search, taken = choices.map { it.lineCode }) { line, direction ->
                            onChoices(choices + LineChoice(line.code, direction))
                            adding = false
                        }
                    } else {
                        Panel(Modifier.fillMaxWidth(), padding = PaddingValues(0.dp)) {
                            CalmRow(onClick = { adding = true }) {
                                Icon(Icons.Filled.Add, contentDescription = null, tint = colors.accent)
                                Spacer(Modifier.width(10.dp))
                                Text(stringResource(R.string.line_widget_setup_add), style = MaterialTheme.typography.bodyLarge, color = colors.accent)
                            }
                        }
                    }
                }
            }
            Text(
                stringResource(R.string.line_widget_setup_hint),
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
                modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 8.dp),
            )
            WidgetThemeControls(theme, onTheme, showBusColour = true)
        }
        if (choices.isNotEmpty()) {
            PillButton(
                stringResource(if (isNew) R.string.widget_setup_add else R.string.widget_setup_save),
                onClick = onSave,
                modifier = Modifier.fillMaxWidth().padding(16.dp),
            )
        }
    }
}

/** The widget as it will look, with a bus drawn somewhere sensible on each line. */
@Composable
private fun Preview(choices: List<LineChoice>, options: Map<String, LineOption>, theme: WidgetTheme, clock: Clock, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val dark = androidx.compose.foundation.isSystemInDarkTheme()
    val height = if (choices.size == 1) 190f else 32f + choices.size * 92f
    val shown = height.coerceAtMost(200f)
    val now = remember { clock.instant() }
    val updated = stringResource(R.string.widget_updated, LineWidgets.clock(now))
    val picture by produceState<ImageBitmap?>(null, choices, options, theme, dark) {
        value = withContext(Dispatchers.Default) {
            val rows = choices.mapNotNull { choice ->
                val option = options[choice.lineCode] ?: return@mapNotNull null
                val route = option.route(choice.direction) ?: return@mapNotNull null
                val target = choice.stopCode?.let { code -> route.stops.indexOfFirst { it.code == code } }?.takeIf { it > 0 }
                val last = (if (target != null) target - 2 else route.stops.size / 3).coerceIn(0, route.stops.size - 2)
                LineRow(
                    option.line.displayCode, LineWidgets.towards(context, option.line, choice.direction), route.stops.map { it.name }, target,
                    LineRow.State.Bus(
                        last = last,
                        passed = LineWidgets.clock(now.minusSeconds(60)),
                        times = (last + 1..route.stops.lastIndex).map { LineWidgets.clock(now.plusSeconds(60L + (it - last - 1) * 80L)) },
                        targetMinutes = target?.let { 1 + (it - last - 1) * 80 / 60 },
                    ),
                )
            }
            if (rows.isEmpty()) return@withContext null
            LineWidgetPictures.render(
                context, PREVIEW_WIDTH, height, rows, theme.palette(context, dark),
                WidgetStatus(updated, live = false),
            ).asImageBitmap()
        }
    }
    WallpaperBackdrop(modifier.height((shown + 24f).dp)) {
        picture?.let { Image(it, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.height(shown.dp).widthIn(max = PREVIEW_WIDTH.dp)) }
    }
}

private const val PREVIEW_WIDTH = 328f

@Composable
private fun ChosenLine(choice: LineChoice, option: LineOption, onChange: (LineChoice) -> Unit, onPickStop: () -> Unit, onRemove: () -> Unit) {
    val colors = Calm.colors
    val context = LocalContext.current
    Panel(Modifier.fillMaxWidth(), padding = PaddingValues(0.dp)) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            LineBadge(option.line, strong = true)
            Spacer(Modifier.width(10.dp))
            Text(option.line.name, style = MaterialTheme.typography.bodyMedium, color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            CircleIconButton(
                Icons.Filled.Close, stringResource(R.string.line_widget_setup_remove, option.line.displayCode), onRemove,
                tint = colors.textSecondary, plain = true,
            )
        }
        val directions = option.routes.map { it.direction }
        if (directions.size > 1) {
            SegmentedControl(
                options = directions,
                selected = choice.direction,
                // The other way has other stops.
                onSelect = { if (it != choice.direction) onChange(choice.copy(direction = it, stopCode = null)) },
                label = { LineWidgets.towards(context, option.line, it) },
                modifier = Modifier.padding(horizontal = 12.dp),
            )
        }
        CalmRow(onClick = onPickStop) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.line_widget_setup_stop), style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                val stop = option.route(choice.direction)?.stops?.firstOrNull { it.code == choice.stopCode }
                Text(
                    stop?.name ?: stringResource(R.string.line_widget_setup_stop_none),
                    style = MaterialTheme.typography.bodyLarge, color = colors.text, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = colors.textSecondary)
        }
    }
}

@Composable
private fun AddLine(starred: suspend () -> List<Line>, search: suspend (String) -> List<Line>, taken: List<String>, onAdd: (Line, Direction) -> Unit) {
    val colors = Calm.colors
    var query by rememberSaveable { mutableStateOf("") }
    val suggested by produceState(emptyList<Line>(), taken) { value = starred().filter { it.code !in taken } }
    val results by produceState<List<Line>?>(null, query, taken) {
        if (query.isBlank()) {
            value = null
        } else {
            delay(120)
            value = search(query).filter { it.code !in taken }.take(12)
        }
    }
    PillSearchField(query, { query = it }, placeholder = stringResource(R.string.line_widget_setup_search))
    val shown = results ?: suggested
    if (results == null && suggested.isNotEmpty()) SectionLabel(stringResource(R.string.line_widget_setup_favourites))
    if (results != null && shown.isEmpty()) {
        Text(
            stringResource(R.string.line_widget_setup_no_results), style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 12.dp),
        )
    }
    if (shown.isNotEmpty()) {
        if (results != null) Spacer(Modifier.height(8.dp))
        Panel(Modifier.fillMaxWidth(), padding = PaddingValues(vertical = 4.dp)) {
            shown.forEachIndexed { i, line ->
                if (i > 0) Hairline()
                CalmRow(onClick = { onAdd(line, Direction.OUTBOUND) }) {
                    LineBadge(line)
                    Spacer(Modifier.width(12.dp))
                    Text(line.name, style = MaterialTheme.typography.bodyLarge, color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
internal fun StopPicker(route: LineRoute, selected: String?, onBack: () -> Unit, onChoose: (String?) -> Unit) {
    val colors = Calm.colors
    LazyColumn(
        Modifier.fillMaxSize().background(colors.canvas).windowInsetsPadding(WindowInsets.safeDrawing),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        item { ScreenHeader(stringResource(R.string.line_widget_setup_pick_stop, route.lineCode), onBack = onBack) }
        item {
            CalmRow(onClick = { onChoose(null) }, padding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.line_widget_setup_stop_any), style = MaterialTheme.typography.bodyLarge, color = colors.accent)
                }
                if (selected == null) Icon(Icons.Filled.Check, contentDescription = null, tint = colors.accent)
            }
        }
        // Not the first stop: buses only leave from there, they never come to it.
        items(route.stops.drop(1)) { stop ->
            Hairline(inset = 20.dp)
            CalmRow(onClick = { onChoose(stop.code) }, padding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)) {
                Text(stop.name, style = MaterialTheme.typography.bodyLarge, color = colors.text, modifier = Modifier.weight(1f))
                if (selected == stop.code) Icon(Icons.Filled.Check, contentDescription = null, tint = colors.accent)
            }
        }
    }
}
