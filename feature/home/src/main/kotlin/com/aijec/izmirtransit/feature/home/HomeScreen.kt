package com.aijec.izmirtransit.feature.home

import androidx.compose.material.icons.filled.Map
import com.aijec.izmirtransit.core.ui.ModeIcon
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Work
import com.aijec.izmirtransit.core.data.repository.SavedPlaces
import com.aijec.izmirtransit.core.model.geo.LatLng
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.IconButton
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material.icons.filled.Directions
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aijec.izmirtransit.core.data.repository.FavouriteItem
import com.aijec.izmirtransit.core.location.LocationProvider
import com.aijec.izmirtransit.core.model.ApproachingBus
import com.aijec.izmirtransit.core.model.EtaBasis
import com.aijec.izmirtransit.core.model.Line
import com.aijec.izmirtransit.core.model.LiveSnapshot
import com.aijec.izmirtransit.core.model.LiveStatus
import com.aijec.izmirtransit.core.model.Stop
import com.aijec.izmirtransit.core.model.TransitMode
import com.aijec.izmirtransit.core.ui.Calm
import com.aijec.izmirtransit.core.ui.CalmRow
import com.aijec.izmirtransit.core.ui.CircleIconButton
import com.aijec.izmirtransit.core.ui.EtaText
import com.aijec.izmirtransit.core.ui.FloatingBarClearance
import com.aijec.izmirtransit.core.ui.Hairline
import com.aijec.izmirtransit.core.ui.LineBadge
import com.aijec.izmirtransit.core.ui.LocalHaptics
import com.aijec.izmirtransit.core.ui.bouncySpring
import com.aijec.izmirtransit.core.ui.Panel
import com.aijec.izmirtransit.core.ui.PillButton
import com.aijec.izmirtransit.core.ui.PillSearchField
import androidx.compose.ui.platform.LocalFocusManager
import com.aijec.izmirtransit.core.ui.SectionLabel
import com.aijec.izmirtransit.core.ui.entrance
import com.aijec.izmirtransit.core.ui.rememberEntrance
import com.aijec.izmirtransit.core.ui.liveErrorText
import com.aijec.izmirtransit.core.ui.rememberNow
import com.aijec.izmirtransit.core.ui.stopKindLabel
import com.aijec.izmirtransit.core.ui.tabular
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun HomeRoute(
    onOpenStop: (String) -> Unit,
    onOpenLine: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onPlanTrip: () -> Unit = {},
    onShowOnMap: () -> Unit = {},
    onPlanTo: (name: String, location: LatLng) -> Unit = { _, _ -> },
    /** Something typed that isn't a line or a stop: find it in the trip planner. */
    onSearchPlace: (String) -> Unit = {},
    viewModel: HomeViewModel = hiltViewModel(),
) {
    val saved by viewModel.saved.collectAsStateWithLifecycle()
    val favourites by viewModel.favourites.collectAsStateWithLifecycle()
    val arrivals by viewModel.arrivals.collectAsStateWithLifecycle()
    val boards by viewModel.boards.collectAsStateWithLifecycle()
    val nearby by viewModel.nearby.collectAsStateWithLifecycle()
    val search by viewModel.search.collectAsStateWithLifecycle()

    // Refresh the location each time the screen comes back into view.
    LifecycleEventEffect(Lifecycle.Event.ON_START) { viewModel.refreshNearby() }

    HomeScreen(
        favourites = favourites,
        arrivals = arrivals,
        boards = boards,
        nearby = nearby,
        onRefreshNearby = viewModel::refreshNearby,
        onOpenStop = onOpenStop,
        onOpenLine = onOpenLine,
        onOpenSettings = onOpenSettings,
        onPlanTrip = onPlanTrip,
        onShowOnMap = { code -> viewModel.showOnMap(code); onShowOnMap() },
        saved = saved,
        onPlanTo = onPlanTo,
        onSearchPlace = onSearchPlace,
        editActions = FavouriteEditActions(viewModel::moveFavourite, viewModel::removeFavourite),
        search = search,
        onQueryChange = viewModel::onQueryChange,
    )
}

/** What the favourites' edit mode can do: move a stop or line by some places, or remove it. */
class FavouriteEditActions(
    val move: (FavouriteItem, Int) -> Unit = { _, _ -> },
    val remove: (FavouriteItem) -> Unit = {},
)

@Composable
fun HomeScreen(
    favourites: FavouritesState,
    arrivals: Map<String, LiveSnapshot<List<ApproachingBus>>>,
    boards: Map<String, StationBoard> = emptyMap(),
    nearby: NearbyState,
    onRefreshNearby: () -> Unit,
    onOpenStop: (String) -> Unit,
    onOpenLine: (String) -> Unit,
    onOpenSettings: () -> Unit = {},
    onPlanTrip: () -> Unit = {},
    onShowOnMap: (String) -> Unit = {},
    editActions: FavouriteEditActions = FavouriteEditActions(),
    saved: SavedPlaces = SavedPlaces(),
    onPlanTo: (name: String, location: LatLng) -> Unit = { _, _ -> },
    onSearchPlace: (String) -> Unit = {},
    search: HomeSearch = HomeSearch(),
    onQueryChange: (String) -> Unit = {},
) {
    val focus = LocalFocusManager.current
    // Opening a result clears the search, so Back returns to the usual Home.
    val openStop: (String) -> Unit = { code -> focus.clearFocus(); onQueryChange(""); onOpenStop(code) }
    val openLine: (String) -> Unit = { code -> focus.clearFocus(); onQueryChange(""); onOpenLine(code) }
    val hasFavourites = favourites.entries.isNotEmpty()
    var editMode by rememberSaveable { mutableStateOf(false) }
    val editing = editMode && hasFavourites
    // Cards rise in one after another the first time Home is shown.
    val entrance = rememberEntrance()
    val groups = favouriteGroups(favourites.entries)
    LazyColumn(
        Modifier
            .fillMaxSize()
            .background(Calm.colors.canvas)
            .windowInsetsPadding(WindowInsets.statusBars),
        // The list scrolls behind the floating tab bar and the gesture bar.
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = 12.dp,
            bottom = 24.dp + FloatingBarClearance + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(),
        ),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item("header") {
            Row(Modifier.entrance(entrance, 0), verticalAlignment = Alignment.Top) {
                Box(Modifier.weight(1f)) { Greeting() }
                CircleIconButton(Icons.Filled.Settings, stringResource(R.string.home_settings), onOpenSettings, tint = Calm.colors.textSecondary)
            }
        }
        item("search") {
            SearchCard(search.query, onQueryChange, onPlanTrip, saved, onPlanTo, Modifier.entrance(entrance, 1))
        }
        if (search.active) {
            searchResults(search, openLine, openStop, onSearchPlace = { focus.clearFocus(); onQueryChange(""); onSearchPlace(it) })
            return@LazyColumn
        }

        item("fav-label") {
            SectionLabel(stringResource(R.string.home_favourites), Modifier.entrance(entrance, 2)) {
                if (hasFavourites) {
                    Text(
                        stringResource(if (editing) R.string.home_favourites_done else R.string.home_favourites_edit),
                        style = MaterialTheme.typography.labelLarge,
                        color = Calm.colors.accent,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(role = Role.Button) { editMode = !editing }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }
        }
        if (favourites.loaded && !hasFavourites) {
            item("fav-empty") { EmptyFavourites() }
        }
        if (editing) {
            item("fav-edit") {
                EditFavouritesPanel(favourites.entries, onMove = editActions.move, onRemove = editActions.remove) { entry ->
                    when (entry) {
                        is FavouriteEntry.StopEntry -> {
                            ModeIcon(entry.favourite.stop.mode, size = 30.dp)
                            Spacer(Modifier.width(12.dp))
                            Text(entry.favourite.stop.name, style = MaterialTheme.typography.bodyLarge, color = Calm.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        is FavouriteEntry.LineEntry -> {
                            LineBadge(entry.line, strong = true)
                            Spacer(Modifier.width(12.dp))
                            Text(entry.line.name, style = MaterialTheme.typography.bodyLarge, color = Calm.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        } else {
            // In the user's order; neighbouring lines share one panel.
            groups.forEachIndexed { i, group ->
                when (group) {
                    is FavouriteEntry.StopEntry -> item("fav-stop-${group.favourite.stop.code}") {
                        Box(Modifier.entrance(entrance, 3 + i)) {
                            FavouriteStopPanel(
                                group.favourite,
                                arrivals[group.favourite.stop.code],
                                boards[group.favourite.stop.code],
                                onClick = { onOpenStop(group.favourite.stop.code) },
                                onShowOnMap = { onShowOnMap(group.favourite.stop.code) },
                            )
                        }
                    }
                    is List<*> -> {
                        @Suppress("UNCHECKED_CAST")
                        val lines = (group as List<FavouriteEntry.LineEntry>).map { it.line }
                        item("fav-lines-${lines.first().code}") { Box(Modifier.entrance(entrance, 3 + i)) { FavouriteLinesPanel(lines, onOpenLine) } }
                    }
                }
            }
        }

        item("nearby-label") {
            SectionLabel(stringResource(R.string.home_nearby), Modifier.entrance(entrance, 3 + groups.size)) {
                if (nearby is NearbyState.Found || nearby is NearbyState.Unavailable) {
                    Box(
                        Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .clickable(role = Role.Button, onClick = onRefreshNearby),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Filled.Refresh,
                            contentDescription = stringResource(R.string.home_nearby_refresh),
                            tint = Calm.colors.accent,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }
        nearbySection(nearby, onRefreshNearby, onOpenStop)
    }
}

/** Lines and stops matching Home's search, in place of the usual cards while something is typed. */
private fun LazyListScope.searchResults(
    search: HomeSearch,
    onOpenLine: (String) -> Unit,
    onOpenStop: (String) -> Unit,
    onSearchPlace: (String) -> Unit,
) {
    // An address or a venue is for the trip planner; a bare number is always a line or a stop.
    val offersPlace = search.query.any { it.isLetter() }
    if (offersPlace) {
        item("search-place") {
            Panel(Modifier.fillMaxWidth(), padding = PaddingValues(0.dp)) {
                CalmRow(onClick = { onSearchPlace(search.query.trim()) }, padding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)) {
                    Icon(Icons.Filled.Directions, contentDescription = null, tint = Calm.colors.accent, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(12.dp))
                    Text(
                        stringResource(R.string.home_search_place, search.query.trim()),
                        style = MaterialTheme.typography.bodyLarge,
                        color = Calm.colors.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
    if (!search.hasResults) {
        if (!offersPlace) item("search-none") {
            Panel(Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.home_search_no_results), style = MaterialTheme.typography.bodyMedium, color = Calm.colors.textSecondary)
            }
        }
        return
    }
    if (search.lines.isNotEmpty()) {
        item("search-lines-label") { SectionLabel(stringResource(R.string.home_search_lines)) }
        item("search-lines") {
            Panel(Modifier.fillMaxWidth(), padding = PaddingValues(vertical = 6.dp)) {
                search.lines.forEach { line ->
                    CalmRow(onClick = { onOpenLine(line.code) }, padding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)) {
                        LineBadge(line, strong = true)
                        Spacer(Modifier.width(12.dp))
                        Text(line.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge, color = Calm.colors.text)
                    }
                }
            }
        }
    }
    if (search.stops.isNotEmpty()) {
        item("search-stops-label") { SectionLabel(stringResource(R.string.home_search_stops)) }
        item("search-stops") {
            Panel(Modifier.fillMaxWidth(), padding = PaddingValues(vertical = 6.dp)) {
                search.stops.forEach { (stop, lines) ->
                    CalmRow(onClick = { onOpenStop(stop.code) }, padding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)) {
                        ModeIcon(stop.mode, size = 30.dp)
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(stop.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge, color = Calm.colors.text)
                            Text(
                                when {
                                    stop.mode != TransitMode.BUS ->
                                        stopKindLabel(stop) + lines.map { it.displayCode }.distinct().filter { stop.mode != TransitMode.FERRY }
                                            .joinToString(", ").let { if (it.isEmpty()) "" else " · $it" }
                                    lines.isEmpty() -> stringResource(R.string.home_stop_code, stop.code)
                                    else -> stringResource(R.string.home_stop_code_lines, stop.code, lines.joinToString(", ") { it.displayCode })
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodySmall,
                                color = Calm.colors.textSecondary,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Home's one search box: lines, stops and places. The button beside it opens the trip planner,
 * and home and work are one tap away once they are saved there.
 */
@Composable
private fun SearchCard(
    query: String,
    onQueryChange: (String) -> Unit,
    onPlanTrip: () -> Unit,
    saved: SavedPlaces,
    onPlanTo: (String, LatLng) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Calm.colors
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillSearchField(
                value = query,
                onValueChange = onQueryChange,
                placeholder = stringResource(R.string.home_search_hint),
                modifier = Modifier.weight(1f),
            )
            CircleIconButton(Icons.Filled.Directions, stringResource(R.string.home_plan_trip), onPlanTrip, tint = colors.accent)
        }
        // "Take me home" in one tap; set them in the trip planner's search.
        val shortcuts = listOfNotNull(
            saved.home?.let { Triple(Icons.Filled.Home, R.string.home_go_home, it) },
            saved.work?.let { Triple(Icons.Filled.Work, R.string.home_go_work, it) },
        )
        if (shortcuts.isNotEmpty() && query.isBlank()) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((icon, label, place) in shortcuts) {
                    Row(
                        Modifier
                            .heightIn(min = 44.dp)
                            .clip(CircleShape)
                            .background(colors.accentSoft)
                            .clickable(role = Role.Button) { onPlanTo(place.name, place.location) }
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(icon, contentDescription = null, tint = colors.onAccentSoft, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(label), style = MaterialTheme.typography.labelLarge, color = colors.onAccentSoft)
                    }
                }
            }
        }
    }
}

/** Date line and a time-of-day greeting in İzmir time. */
@Composable
private fun Greeting() {
    val now by rememberNow()
    val local = LocalDateTime.ofInstant(now, ZoneId.of("Europe/Istanbul"))
    val locale = LocalConfiguration.current.locales[0]
    val greeting = stringResource(
        when (local.hour) {
            in 5..11 -> R.string.home_greeting_morning
            in 12..17 -> R.string.home_greeting_day
            in 18..22 -> R.string.home_greeting_evening
            else -> R.string.home_greeting_night
        },
    )
    Column(Modifier.padding(horizontal = 4.dp, vertical = 8.dp)) {
        Text(
            local.format(DateTimeFormatter.ofPattern("EEEE · HH:mm", locale)),
            style = MaterialTheme.typography.labelMedium.tabular(),
            color = Calm.colors.textSecondary,
        )
        Text(greeting, style = MaterialTheme.typography.displaySmall, color = Calm.colors.text)
    }
}

@Composable
private fun EmptyFavourites() {
    Panel(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.FavoriteBorder, contentDescription = null, tint = Calm.colors.heart, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(12.dp))
            Text(stringResource(R.string.home_favourites_empty), style = MaterialTheme.typography.bodyMedium, color = Calm.colors.textSecondary)
        }
    }
}

@Composable
private fun FavouriteStopPanel(
    favourite: FavouriteStop,
    arrivals: LiveSnapshot<List<ApproachingBus>>?,
    board: StationBoard?,
    onClick: () -> Unit,
    onShowOnMap: () -> Unit = {},
) {
    val snapshot = arrivals ?: LoadingArrivals
    val colors = Calm.colors
    Panel(Modifier.fillMaxWidth(), padding = PaddingValues(0.dp)) {
        CalmRow(onClick = onClick, padding = PaddingValues(start = 16.dp, end = 12.dp, top = 14.dp, bottom = 6.dp)) {
            ModeIcon(favourite.stop.mode, size = 34.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(favourite.stop.name, style = MaterialTheme.typography.titleMedium, color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    linesText(favourite.stop, favourite.lines),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            CircleIconButton(Icons.Filled.Map, stringResource(R.string.home_show_on_map), onShowOnMap, tint = colors.accent, plain = true)
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = colors.textSecondary)
        }
        Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val buses = snapshot.data.orEmpty()
            val linesByCode = favourite.lines.associateBy { it.code }
            when {
                favourite.stop.mode != TransitMode.BUS -> when {
                    board == null -> {
                        Spacer(Modifier.height(4.dp))
                        LinearProgressIndicator(Modifier.fillMaxWidth(), color = colors.accent, trackColor = colors.accentSoft)
                    }
                    board.departures.isEmpty() -> Text(stringResource(R.string.home_departures_none), style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
                    else -> board.departures.forEach { departure ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            LineBadge(departure.line)
                            Spacer(Modifier.width(10.dp))
                            Text(
                                departure.headsign,
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            EtaText(departure.minutesAfterMidnight - board.nowMinute)
                        }
                    }
                }
                snapshot.status == LiveStatus.LOADING -> {
                    Spacer(Modifier.height(4.dp))
                    LinearProgressIndicator(Modifier.fillMaxWidth(), color = colors.accent, trackColor = colors.accentSoft)
                }
                snapshot.status == LiveStatus.UNAVAILABLE -> Text(liveErrorText(snapshot.lastError), style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
                buses.isEmpty() -> Text(stringResource(R.string.home_arrivals_none), style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
                else -> buses.take(3).forEach { bus ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        linesByCode[bus.lineCode]?.let { LineBadge(it) } ?: LineBadge(bus.lineCode)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            pluralStringResource(R.plurals.home_stops_away, bus.stopsRemaining, bus.stopsRemaining),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textSecondary,
                            modifier = Modifier.weight(1f),
                        )
                        EtaText(bus.eta.minutes, uncertain = bus.eta.basis == EtaBasis.UNRELIABLE)
                    }
                }
            }
            if (snapshot.status == LiveStatus.STALE) {
                Text(liveErrorText(snapshot.lastError), style = MaterialTheme.typography.bodySmall, color = colors.onWarningSoft)
            }
        }
    }
}

/** Stops on their own, runs of neighbouring lines as one list each. */
private fun favouriteGroups(entries: List<FavouriteEntry>): List<Any> {
    val groups = mutableListOf<Any>()
    for (entry in entries) {
        when (entry) {
            is FavouriteEntry.StopEntry -> groups.add(entry)
            is FavouriteEntry.LineEntry -> {
                @Suppress("UNCHECKED_CAST")
                val run = groups.lastOrNull() as? MutableList<FavouriteEntry.LineEntry>
                if (run != null) run.add(entry) else groups.add(mutableListOf(entry))
            }
        }
    }
    return groups
}

/** Favourites as a compact list with up, down and remove buttons on each row. */
@Composable
private fun EditFavouritesPanel(
    items: List<FavouriteEntry>,
    onMove: (FavouriteItem, Int) -> Unit,
    onRemove: (FavouriteItem) -> Unit,
    label: @Composable RowScope.(FavouriteEntry) -> Unit,
) {
    val colors = Calm.colors
    val haptics = LocalHaptics.current
    Panel(Modifier.fillMaxWidth(), padding = PaddingValues(vertical = 4.dp)) {
        items.forEachIndexed { index, item ->
            if (index > 0) Hairline()
            val code = item.item
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) { label(item) }
                IconButton(onClick = { haptics.tick(); onMove(code, -1) }, enabled = index > 0) {
                    Icon(Icons.Filled.KeyboardArrowUp, stringResource(R.string.home_favourite_move_up), tint = if (index > 0) colors.accent else colors.hairline)
                }
                IconButton(onClick = { haptics.tick(); onMove(code, 1) }, enabled = index < items.lastIndex) {
                    Icon(Icons.Filled.KeyboardArrowDown, stringResource(R.string.home_favourite_move_down), tint = if (index < items.lastIndex) colors.accent else colors.hairline)
                }
                IconButton(onClick = { haptics.toggle(false); onRemove(code) }) {
                    Icon(Icons.Filled.Close, stringResource(R.string.home_favourite_remove), tint = colors.textSecondary)
                }
            }
        }
    }
}

@Composable
private fun FavouriteLinesPanel(lines: List<Line>, onOpenLine: (String) -> Unit) {
    Panel(Modifier.fillMaxWidth(), padding = PaddingValues(vertical = 4.dp)) {
        lines.forEachIndexed { index, line ->
            if (index > 0) Hairline()
            CalmRow(onClick = { onOpenLine(line.code) }) {
                LineBadge(line, strong = true)
                Spacer(Modifier.width(12.dp))
                Text(line.name, style = MaterialTheme.typography.bodyLarge, color = Calm.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = Calm.colors.textSecondary)
            }
        }
    }
}

/** Nearby stops shown before "show more". */
private const val NEARBY_FIRST = 3

private fun LazyListScope.nearbySection(nearby: NearbyState, onRefresh: () -> Unit, onOpenStop: (String) -> Unit) {
    when (nearby) {
        NearbyState.Idle, NearbyState.Locating -> item("nearby-locating") {
            Panel(Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.home_nearby_locating), style = MaterialTheme.typography.bodyMedium, color = Calm.colors.textSecondary)
                Spacer(Modifier.height(10.dp))
                LinearProgressIndicator(Modifier.fillMaxWidth(), color = Calm.colors.accent, trackColor = Calm.colors.accentSoft)
            }
        }
        NearbyState.PermissionNeeded -> item("nearby-permission") { PermissionPanel(onGranted = onRefresh) }
        NearbyState.LocationOff -> item("nearby-off") {
            MessagePanel(stringResource(R.string.home_nearby_location_off), stringResource(R.string.home_nearby_retry), onRefresh)
        }
        NearbyState.Unavailable -> item("nearby-unavailable") {
            MessagePanel(stringResource(R.string.home_nearby_unavailable), stringResource(R.string.home_nearby_retry), onRefresh)
        }
        is NearbyState.Found ->
            if (nearby.stops.isEmpty()) {
                item("nearby-none") { MessagePanel(stringResource(R.string.home_nearby_none)) }
            } else {
                item("nearby-list") {
                    // The closest few first; the rest behind a button, so Home stays short.
                    var showAll by rememberSaveable { mutableStateOf(false) }
                    val shown = if (showAll) nearby.stops else nearby.stops.take(NEARBY_FIRST)
                    val hidden = nearby.stops.size - NEARBY_FIRST
                    Panel(Modifier.fillMaxWidth().animateContentSize(bouncySpring()), padding = PaddingValues(vertical = 4.dp)) {
                        shown.forEachIndexed { index, item ->
                            if (index > 0) Hairline()
                            CalmRow(onClick = { onOpenStop(item.stop.code) }) {
                                ModeIcon(item.stop.mode, size = 30.dp)
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(item.stop.name, style = MaterialTheme.typography.bodyLarge, color = Calm.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        linesText(item.stop, item.lines),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Calm.colors.textSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Spacer(Modifier.width(12.dp))
                                Text(
                                    stringResource(R.string.home_distance_m, item.distanceMeters),
                                    style = MaterialTheme.typography.labelMedium.tabular(),
                                    color = Calm.colors.textSecondary,
                                )
                            }
                        }
                        if (hidden > 0) {
                            Hairline()
                            CalmRow(onClick = { showAll = !showAll }) {
                                Text(
                                    if (showAll) {
                                        stringResource(R.string.home_nearby_show_fewer)
                                    } else {
                                        pluralStringResource(R.plurals.home_nearby_show_more, hidden, hidden)
                                    },
                                    style = MaterialTheme.typography.labelLarge,
                                    color = Calm.colors.accent,
                                    modifier = Modifier.weight(1f),
                                )
                                Icon(
                                    if (showAll) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                                    contentDescription = null,
                                    tint = Calm.colors.accent,
                                )
                            }
                        }
                    }
                }
            }
    }
}

@Composable
private fun linesText(stop: Stop, lines: List<Line>): String = when {
    // Stations say what they are ("Metro istasyonu · M1"); every ferry route is just "Vapur".
    stop.mode == TransitMode.FERRY -> stopKindLabel(stop)
    stop.mode != TransitMode.BUS -> stopKindLabel(stop) + " · " + lines.map { it.displayCode }.distinct().joinToString(", ")
    lines.isEmpty() -> stringResource(R.string.home_stop_code, stop.code)
    else -> stringResource(R.string.home_stop_code_lines, stop.code, lines.joinToString(", ") { it.displayCode })
}

/**
 * Asks for location only when the user taps the button. If Android stops showing the
 * dialog (denied twice), the button opens the app's settings instead.
 */
@Composable
private fun PermissionPanel(onGranted: () -> Unit) {
    val activity = LocalActivity.current
    val context = LocalContext.current
    var permanentlyDenied by rememberSaveable { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result.values.any { it }) {
            onGranted()
        } else {
            permanentlyDenied = activity != null && LocationProvider.PERMISSIONS.none { ActivityCompat.shouldShowRequestPermissionRationale(activity, it) }
        }
    }
    MessagePanel(
        text = stringResource(if (permanentlyDenied) R.string.home_nearby_permission_settings else R.string.home_nearby_permission),
        action = stringResource(if (permanentlyDenied) R.string.home_nearby_open_settings else R.string.home_nearby_allow),
        onAction = {
            if (permanentlyDenied) {
                context.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            } else {
                launcher.launch(LocationProvider.PERMISSIONS)
            }
        },
    )
}

@Composable
private fun MessagePanel(text: String, action: String? = null, onAction: () -> Unit = {}) {
    Panel(Modifier.fillMaxWidth()) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = Calm.colors.textSecondary)
        if (action != null) {
            Spacer(Modifier.height(14.dp))
            PillButton(action, onAction)
        }
    }
}
