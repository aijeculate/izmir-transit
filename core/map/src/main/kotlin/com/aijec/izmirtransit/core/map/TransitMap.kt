package com.aijec.izmirtransit.core.map

import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.runtime.saveable.rememberSaveable
import android.graphics.Point
import android.os.SystemClock
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.aijec.izmirtransit.core.data.live.BusMotion
import com.aijec.izmirtransit.core.data.live.DrawnBus
import com.aijec.izmirtransit.core.model.Direction
import com.aijec.izmirtransit.core.model.LineRoute
import com.aijec.izmirtransit.core.model.LiveBus
import com.aijec.izmirtransit.core.model.OverviewRoute
import com.aijec.izmirtransit.core.model.Stop
import com.aijec.izmirtransit.core.model.TransitMode
import com.aijec.izmirtransit.core.model.geo.LatLng
import com.aijec.izmirtransit.core.model.geo.MeasuredPolyline
import com.aijec.izmirtransit.core.model.geo.distanceMeters
import com.aijec.izmirtransit.core.ui.Calm
import com.aijec.izmirtransit.core.ui.TransitColors
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.Dash
import com.google.android.gms.maps.model.Dot
import com.google.android.gms.maps.model.Gap
import com.google.android.gms.maps.model.JointType
import com.google.android.gms.maps.model.LatLngBounds
import com.google.android.gms.maps.model.Polyline
import com.google.android.gms.maps.model.PolylineOptions
import com.google.android.gms.maps.model.RoundCap
import com.google.android.gms.maps.model.StrokeStyle
import com.google.android.gms.maps.model.StyleSpan
import com.google.android.gms.maps.model.TextureStyle
import com.google.android.gms.maps.model.BitmapDescriptor
import com.google.maps.android.compose.ComposeMapColorScheme
import com.google.maps.android.compose.GoogleMapComposable
import com.google.maps.android.compose.TileOverlay
import com.google.maps.android.compose.GoogleMap
import com.google.maps.android.compose.MapEffect
import com.google.maps.android.compose.MapProperties
import com.google.maps.android.compose.MapUiSettings
import com.google.maps.android.compose.MapsComposeExperimentalApi
import com.google.maps.android.compose.Marker
import com.google.maps.android.compose.MarkerState
import com.google.maps.android.compose.rememberCameraPositionState
import com.google.maps.android.compose.rememberUpdatedMarkerState
import kotlinx.coroutines.delay
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.runtime.mutableFloatStateOf
import com.aijec.izmirtransit.core.ui.SettleEasing
import com.aijec.izmirtransit.core.ui.rememberReducedMotion
import kotlinx.coroutines.isActive
import kotlinx.coroutines.yield
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import com.google.android.gms.maps.model.LatLng as GLatLng

private val IZMIR_CENTER = GLatLng(38.4237, 27.1428)
private const val ROUTE_FADE_MILLIS = 200
private const val CAMERA_MILLIS = 450
private const val STOP_GLIDE_MILLIS = 220
private const val STOP_OPEN_MILLIS = 120
/** Waking a little early lands on the next screen frame instead of the one after it. */
private const val FRAME_SLACK_MILLIS = 4L
/** A tap on a bus or an arrow within this of a stop means the stop. */
private val STOP_TAP_REACH = 32.dp
/** One flowing chevron per this much route, at most [MAX_CHEVRONS] (each is a marker moved every frame). */
private const val CHEVRON_SPACING_METERS = 500.0
private const val MAX_CHEVRONS = 24
/** Time for a chevron to travel one spacing. */
private const val CHEVRON_PERIOD_MILLIS = 1_800L
private const val CHEVRON_FRAME_MILLIS = 66L

/** Zoom bands that change how stops are drawn. */
private enum class StopDetail { NONE, DOTS, BADGES, CLOSE }

private fun LatLng.toGoogle() = GLatLng(latitude, longitude)
private fun GLatLng.toModel() = LatLng(latitude, longitude)

/** Screen pixels per metre at [zoom]: Google's world is 256 dp wide at zoom 0. */
private fun pixelsPerMeter(zoom: Float, density: Float): Double =
    density * 256.0 * 2.0.pow(zoom.toDouble()) / (EARTH_CIRCUMFERENCE_METERS * cos(Math.toRadians(IZMIR_CENTER.latitude)))

private const val EARTH_CIRCUMFERENCE_METERS = 40_075_016.7

/**
 * The app's Google map: the overview of every route, one selected line (both directions,
 * cased and chevroned so its direction reads), live vehicles that glide between polls,
 * stop badges, and a planned journey.
 *
 * Gestures are the map's own. [onViewportChanged] reports the visible area whenever the
 * camera settles, so the caller can load the stops in view.
 */
@OptIn(MapsComposeExperimentalApi::class)
@Composable
fun TransitMap(
    contentPadding: MapPadding,
    modifier: Modifier = Modifier,
    routes: List<LineRoute> = emptyList(),
    /** The selected line's mode, for its stop pictograms. */
    routeMode: TransitMode = TransitMode.BUS,
    buses: List<LiveBus> = emptyList(),
    /**
     * A ring line's starting direction, drawn as one round trip: the way out in blue, the way
     * back dashed in orange (so the halves stay apart where they share a street), stops in the
     * colour of their half.
     */
    ringStart: Direction? = null,
    overview: List<OverviewRoute> = emptyList(),
    areaStops: List<Stop> = emptyList(),
    highlightedStop: Stop? = null,
    plan: MapPlan? = null,
    pin: LatLng? = null,
    myLocationEnabled: Boolean = false,
    cameraRequest: CameraRequest? = null,
    /**
     * What the routes or plan belong to (a line code, a chosen journey). The camera fits them
     * only when this changes, never when the same line is redrawn (switching direction,
     * returning from another screen): the user's own zoom and position are kept.
     */
    fitKey: Any? = null,
    /**
     * Remembers the camera across screen rebuilds for this key (the Map tab is rebuilt
     * whenever the user goes Home and back): it reopens where it was, and an already fitted
     * line isn't fitted again.
     */
    memoryKey: String? = null,
    /**
     * Extra room to leave under a fitted line, for a card that is taller than
     * [contentPadding]. Kept out of the padding because changing that moves the map.
     */
    fitExtraBottom: Dp = 0.dp,
    onStopClick: (Stop) -> Unit = {},
    onMapClick: () -> Unit = {},
    onMapLongClick: (LatLng) -> Unit = {},
    onViewportChanged: (Viewport) -> Unit = {},
) {
    val colors = Calm.colors
    val density = LocalDensity.current
    val remembered = memoryKey?.let { CameraMemory.positions[it] }
    val camera = rememberCameraPositionState { position = remembered ?: CameraPosition.fromLatLngZoom(IZMIR_CENTER, 11f) }
    var loaded by remember { mutableStateOf(false) }
    // Survives navigating away and back, like the camera position itself.
    var fitted by rememberSaveable { mutableStateOf(memoryKey?.let { CameraMemory.fitted[it] }) }
    LaunchedEffect(fitted) { memoryKey?.let { CameraMemory.fitted[it] = fitted } }
    // A camera request is carried out once: coming back to the map must not jump to it again.
    var handledRequest by rememberSaveable { mutableStateOf(memoryKey?.let { CameraMemory.handledRequest[it] } ?: 0) }
    val pendingRequest = cameraRequest != null && cameraRequest.id != handledRequest
    var mapSize by remember { mutableStateOf(IntSize.Zero) }
    val currentOnViewport by rememberUpdatedState(onViewportChanged)

    val detail by remember {
        derivedStateOf {
            val zoom = camera.position.zoom
            when {
                zoom < 12.5f -> StopDetail.NONE
                zoom < 14.8f -> StopDetail.DOTS
                zoom < 16.2f -> StopDetail.BADGES
                else -> StopDetail.CLOSE
            }
        }
    }

    // Vehicles: each poll feeds the motion model, and [Vehicles] moves them along the route.
    val motion = remember { BusMotion() }
    val measuredRoutes = remember(routes) { routes.filter { it.shape.size >= 2 }.associate { it.direction to MeasuredPolyline(it.shape) } }
    LaunchedEffect(buses, measuredRoutes) { motion.update(buses, measuredRoutes, SystemClock.elapsedRealtime()) }

    // Buses and arrows lie over the line's stops and take their taps (Google gives a tap to the
    // topmost marker), so a tap on one opens the stop it is standing on.
    val tapStopAt by rememberUpdatedState<(GLatLng) -> Unit>({ point ->
        if (detail != StopDetail.NONE) {
            val reach = with(density) { STOP_TAP_REACH.toPx() } / pixelsPerMeter(camera.position.zoom, density.density)
            val at = point.toModel()
            (routes.flatMap { it.stops } + areaStops)
                .map { it to distanceMeters(at, it.location) }
                .filter { it.second <= reach }
                .minByOrNull { it.second }
                ?.let { onStopClick(it.first) }
        }
    })
    val onOverlayTap: (GLatLng) -> Unit = remember { { tapStopAt(it) } }

    // Marker artwork.
    val chevron = rememberChevron()
    val flowChevron = rememberFlowChevron()
    // With animations off, the route keeps its static stamped arrows instead of flowing ones.
    val reducedMotion = rememberReducedMotion()
    val ringOutbound = rememberRingDot(TransitColors.Outbound)
    val ringReturn = rememberRingDot(TransitColors.Return)
    val badgeOutbound = rememberFilledBadge(routeMode, TransitColors.Outbound)
    val badgeReturn = rememberFilledBadge(routeMode, TransitColors.Return)
    val vehicleIcon = rememberVehicleIcon(routeMode)
    val areaBadges = TransitMode.entries.associateWith { mode ->
        rememberOutlinedBadge(mode, TransitColors.forMode(mode, colors.accent), colors.panel)
    }
    val highlightBadges = TransitMode.entries.associateWith { mode ->
        rememberFilledBadge(mode, TransitColors.forMode(mode, colors.accent), size = 34.dp)
    }
    val planBadges = TransitMode.entries.associateWith { mode ->
        rememberFilledBadge(mode, TransitColors.forMode(mode, colors.accent), size = 28.dp)
    }
    val originDot = rememberOriginDot(colors.accent)

    val casing = if (colors.isDark) Color(0xFF1C1C1E) else Color.White
    val routeWidth = with(density) { 5.dp.toPx() }
    val casingWidth = with(density) { 8.dp.toPx() }
    // The selected line is wider so its direction chevrons are big enough to read.
    val selectedWidth = with(density) { 8.dp.toPx() }
    val selectedCasingWidth = with(density) { 11.dp.toPx() }

    GoogleMap(
        modifier = modifier.onSizeChanged { mapSize = it },
        cameraPositionState = camera,
        contentPadding = with(contentPadding) { PaddingValues(start, top, end, bottom) },
        mapColorScheme = if (colors.isDark) ComposeMapColorScheme.DARK else ComposeMapColorScheme.LIGHT,
        properties = MapProperties(
            isMyLocationEnabled = myLocationEnabled,
            minZoomPreference = 8f,
            // Monochrome base map, so our routes and stops carry all the colour. It also hides
            // Google's own transit station icons, which duplicated our stop badges (and stole taps).
            mapStyleOptions = if (colors.isDark) MapStyles.Dark else MapStyles.Light,
        ),
        uiSettings = MapUiSettings(
            compassEnabled = false,
            mapToolbarEnabled = false,
            myLocationButtonEnabled = false,
            rotationGesturesEnabled = false,
            tiltGesturesEnabled = false,
            zoomControlsEnabled = false,
            indoorLevelPickerEnabled = false,
        ),
        onMapLoaded = { loaded = true },
        onMapClick = { onMapClick() },
        onMapLongClick = { onMapLongClick(it.toModel()) },
    ) {
        // --- Overview. The ~900 bus routes are drawn into tiles in the background (as polylines
        // they made every pan stutter); rail and ferry stay polylines, a few dozen of them.
        // Fainter on dark themes: a light accent (Graphite is near white) shouts on black.
        val busColor = colors.accent.copy(alpha = if (colors.isDark) 0.2f else 0.3f).toArgb()
        val busRoutes = remember(overview) { overview.filter { it.mode == TransitMode.BUS }.map { it.points } }
        val busTiles = remember(busRoutes, busColor) { if (busRoutes.isEmpty()) null else RouteTileProvider(busRoutes, busColor, widthPx = 1.6f) }
        // At street level the faint bus web reads as extra roads; the stop badges take over.
        busTiles?.let { TileOverlay(it, fadeIn = false, visible = detail < StopDetail.BADGES, zIndex = 0f) }

        val drawnOverview = remember { mutableListOf<Polyline>() }
        MapEffect(overview, colors.accent, colors.isDark) { map ->
            drawnOverview.forEach { it.remove() }
            drawnOverview.clear()
            overview.forEachIndexed { i, route ->
                if (route.points.size < 2 || route.mode == TransitMode.BUS) return@forEachIndexed
                val points = route.points.map { it.toGoogle() }
                val options = when (route.mode) {
                    TransitMode.FERRY -> PolylineOptions()
                        .color(route.color ?: busColor)
                        .width(with(density) { 2.5.dp.toPx() })
                        .pattern(listOf(Dash(with(density) { 8.dp.toPx() }), Gap(with(density) { 6.dp.toPx() })))
                        .zIndex(1f)
                    else -> PolylineOptions().color(route.color ?: busColor).width(with(density) { 4.dp.toPx() }).zIndex(2f)
                }
                drawnOverview += map.addPolyline(options.addAll(points).jointType(JointType.ROUND))
                if (i % 60 == 59) yield()
            }
        }

        // --- Selected line: return first so outbound draws on top where they share a street.
        val drawOrder = if (ringStart != null) listOf(ringStart.opposite, ringStart) else listOf(Direction.RETURN, Direction.OUTBOUND)
        for (direction in drawOrder) key("route", direction) {
            val route = routes.firstOrNull { it.direction == direction }
            if (route != null && route.shape.size >= 2) {
            val points = remember(route) { route.shape.map { it.toGoogle() } }
            // A route fades in when it appears (a line chosen, a direction switched).
            val fade = remember(route) { Animatable(if (reducedMotion) 1f else 0f) }
            LaunchedEffect(route) { fade.animateTo(1f, tween(ROUTE_FADE_MILLIS)) }
            val firstLook = if (ringStart != null) direction == ringStart else direction == Direction.OUTBOUND
            val dashed = ringStart != null && direction != ringStart
            val color = (if (firstLook) TransitColors.Outbound else TransitColors.Return).copy(alpha = fade.value)
            com.google.maps.android.compose.Polyline(
                points = points,
                color = casing.copy(alpha = casing.alpha * fade.value),
                width = selectedCasingWidth,
                jointType = JointType.ROUND,
                startCap = RoundCap(),
                endCap = RoundCap(),
                zIndex = 3f,
            )
            if (dashed) {
                com.google.maps.android.compose.Polyline(
                    points = points,
                    color = color,
                    width = selectedWidth,
                    pattern = listOf(Dash(with(density) { 14.dp.toPx() }), Gap(with(density) { 9.dp.toPx() })),
                    jointType = JointType.ROUND,
                    zIndex = 4f,
                )
            } else if (reducedMotion) {
                com.google.maps.android.compose.Polyline(
                    points = points,
                    spans = listOf(
                        StyleSpan(StrokeStyle.colorBuilder(color.toArgb()).stamp(TextureStyle.newBuilder(chevron).build()).build()),
                    ),
                    width = selectedWidth,
                    jointType = JointType.ROUND,
                    startCap = RoundCap(),
                    endCap = RoundCap(),
                    zIndex = 4f,
                )
            } else {
                // A plain colour: phones with old Play services ignore spans and draw them black.
                com.google.maps.android.compose.Polyline(
                    points = points,
                    color = color,
                    width = selectedWidth,
                    jointType = JointType.ROUND,
                    startCap = RoundCap(),
                    endCap = RoundCap(),
                    zIndex = 4f,
                )
            }
            }
        }

        // --- The selected line's stops: dots when zoomed out, pictogram badges closer in. Close
        // up, badges glide aside to the kerb (right of travel) so a bus at the stop doesn't cover
        // them; the one that is opened glides back to its place on the road first.
        val kerbs = remember(routes, detail >= StopDetail.BADGES) {
            if (detail >= StopDetail.BADGES) routes.associate { it.direction to kerbSides(it) } else emptyMap()
        }
        val aside = animateFloatAsState(if (detail == StopDetail.CLOSE) 1f else 0f, stopGlide(reducedMotion), label = "kerb")
        if (detail != StopDetail.NONE) {
            for (route in routes) key("line-stops", route.direction) {
                val outboundLook = if (ringStart != null) route.direction == ringStart else route.direction == Direction.OUTBOUND
                val color = if (outboundLook) TransitColors.Outbound else TransitColors.Return
                LineStops(
                    route = route,
                    kerbs = kerbs[route.direction].orEmpty(),
                    aside = aside,
                    openCode = highlightedStop?.code,
                    icon = when {
                        detail == StopDetail.DOTS && outboundLook -> ringOutbound
                        detail == StopDetail.DOTS -> ringReturn
                        outboundLook -> badgeOutbound
                        else -> badgeReturn
                    },
                    roomyIcon = rememberRoomyBadge(routeMode, color),
                    stem = rememberKerbStem(color),
                    reducedMotion = reducedMotion,
                    onStopClick = onStopClick,
                )
            }
        }

        // --- Every stop in view (any line) when zoomed in.
        val lineStopCodes = remember(routes) { routes.flatMap { r -> r.stops.map { it.code } }.toSet() }
        for (stop in areaStops) {
            if (stop.code in lineStopCodes || stop.code == highlightedStop?.code) continue
            key("area-stop", stop.code) {
                Marker(
                    state = rememberUpdatedMarkerState(stop.location.toGoogle()),
                    icon = areaBadges.getValue(stop.mode),
                    anchor = CENTER,
                    zIndex = 4.5f,
                    contentDescription = stop.name,
                    onClick = { onStopClick(stop); true },
                )
            }
        }

        // --- Chevrons flowing along the selected line, the way its vehicles travel.
        if (!reducedMotion) {
            for (route in routes) key("flow", route.direction) {
                if (route.shape.size >= 2) {
                    FlowingChevrons(route, flowChevron, area = { nearbyArea(camera.position, mapSize, density.density) }, onTap = onOverlayTap)
                }
            }
        }

        // --- Live vehicles.
        if (buses.isNotEmpty()) {
            Vehicles(motion, vehicleIcon, pixelsPerMeter = { pixelsPerMeter(camera.position.zoom, density.density) }, onTap = onOverlayTap)
        }

        // --- A planned journey.
        plan?.let { journey ->
            journey.legs.forEachIndexed { index, leg -> key("plan-leg", index) {
                val points = remember(leg) { leg.points.map { it.toGoogle() } }
                if (leg.mode == null) {
                    com.google.maps.android.compose.Polyline(
                        points = points,
                        color = colors.textSecondary,
                        width = with(density) { 4.dp.toPx() },
                        pattern = listOf(Dot(), Gap(with(density) { 5.dp.toPx() })),
                        zIndex = 6f,
                    )
                } else {
                    val color = leg.color?.let(::Color) ?: TransitColors.forMode(leg.mode, colors.accent)
                    com.google.maps.android.compose.Polyline(points, color = casing, width = casingWidth, jointType = JointType.ROUND, zIndex = 6f)
                    com.google.maps.android.compose.Polyline(points, color = color, width = routeWidth, jointType = JointType.ROUND, zIndex = 7f)
                    for (stop in listOfNotNull(leg.board, leg.alight)) {
                        key("plan-stop", index, stop.code) {
                            Marker(
                                state = rememberUpdatedMarkerState(stop.location.toGoogle()),
                                icon = planBadges.getValue(leg.mode),
                                anchor = CENTER,
                                zIndex = 9f,
                                contentDescription = stop.name,
                                onClick = { onStopClick(stop); true },
                            )
                        }
                    }
                }
            } }
            Marker(
                state = rememberUpdatedMarkerState(journey.origin.toGoogle()),
                icon = originDot,
                anchor = CENTER,
                zIndex = 10f,
                onClick = { true },
            )
            Marker(state = rememberUpdatedMarkerState(journey.destination.toGoogle()), zIndex = 10f, onClick = { true })
        }

        pin?.let { Marker(state = rememberUpdatedMarkerState(it.toGoogle()), icon = BitmapDescriptorFactory.defaultMarker(), zIndex = 10f, onClick = { true }) }

        highlightedStop?.let { stop ->
            key("open-stop", stop.code) {
                OpenedStop(
                    stop = stop,
                    kerb = kerbs.values.firstNotNullOfOrNull { it[stop.code] },
                    aside = aside,
                    small = planBadges.getValue(stop.mode),
                    large = highlightBadges.getValue(stop.mode),
                    reducedMotion = reducedMotion,
                )
            }
        }
    }

    // --- Camera.
    LaunchedEffect(loaded, routes, fitKey) {
        if (!loaded || fitKey == null) return@LaunchedEffect
        val key = "routes:$fitKey"
        val all = routes.flatMap { it.shape }
        if (all.size < 2 || fitted == key) return@LaunchedEffect
        fitted = key
        val free = with(density) { mapSize.height - (contentPadding.top + contentPadding.bottom).toPx() }
        val extra = with(density) { fitExtraBottom.toPx() }
        val area = if (extra > 0 && free > 2 * extra) bounds(all).extendedSouth(extra / (free - extra)) else bounds(all)
        camera.animate(CameraUpdateFactory.newLatLngBounds(area, 0), CAMERA_MILLIS)
    }
    LaunchedEffect(loaded, plan, fitKey) {
        val journey = plan ?: return@LaunchedEffect
        if (!loaded) return@LaunchedEffect
        val key = "plan:$fitKey"
        if (fitted == key) return@LaunchedEffect
        fitted = key
        val all = journey.legs.flatMap { it.points } + journey.origin + journey.destination
        camera.animate(CameraUpdateFactory.newLatLngBounds(bounds(all), with(density) { 24.dp.roundToPx() }), CAMERA_MILLIS)
    }
    LaunchedEffect(loaded, overview.isNotEmpty() && routes.isEmpty() && plan == null) {
        // Only on a fresh map: a remembered camera is where the user left it.
        if (loaded && remembered == null && !pendingRequest && overview.isNotEmpty() && routes.isEmpty() && plan == null && camera.position.zoom < 11.5f) {
            camera.animate(CameraUpdateFactory.newLatLngZoom(IZMIR_CENTER, 10.6f), CAMERA_MILLIS)
        }
    }
    LaunchedEffect(loaded, cameraRequest) {
        val request = cameraRequest ?: return@LaunchedEffect
        if (!loaded || request.id == handledRequest) return@LaunchedEffect
        handledRequest = request.id
        memoryKey?.let { CameraMemory.handledRequest[it] = request.id }
        camera.animate(CameraUpdateFactory.newLatLngZoom(request.target.toGoogle(), request.zoom), CAMERA_MILLIS)
    }
    LaunchedEffect(loaded, camera.isMoving) {
        if (!loaded || camera.isMoving) return@LaunchedEffect
        memoryKey?.let { CameraMemory.positions[it] = camera.position }
        val projection = camera.projection ?: return@LaunchedEffect
        // The whole screen, not Google's "visible region": that excludes the content padding
        // (under the search bar and the cards), and stops there vanished. A margin loads the
        // stops just off screen too, so a small pan doesn't show empty streets first.
        val marginX = (mapSize.width * 0.15f).toInt()
        val marginY = (mapSize.height * 0.15f).toInt()
        val corners = listOf(
            Point(-marginX, -marginY),
            Point(mapSize.width + marginX, -marginY),
            Point(-marginX, mapSize.height + marginY),
            Point(mapSize.width + marginX, mapSize.height + marginY),
        ).map { projection.fromScreenLocation(it) }
        currentOnViewport(
            Viewport(
                minLatitude = corners.minOf { it.latitude },
                maxLatitude = corners.maxOf { it.latitude },
                minLongitude = corners.minOf { it.longitude },
                maxLongitude = corners.maxOf { it.longitude },
                zoom = camera.position.zoom,
            ),
        )
    }
}

/** The glide of a stop's badge between the road and the kerb. */
private fun stopGlide(reducedMotion: Boolean): AnimationSpec<Float> =
    if (reducedMotion) snap() else tween(STOP_GLIDE_MILLIS, easing = SettleEasing)

/** The point [fraction] of the way from [from] to [to]; they are metres apart. */
private fun between(from: LatLng, to: LatLng, fraction: Float) = LatLng(
    from.latitude + (to.latitude - from.latitude) * fraction,
    from.longitude + (to.longitude - from.longitude) * fraction,
)

/**
 * One direction's stops, in their own composable so the glide doesn't recompose the map.
 * [aside] runs from 0 (badges on the stop) to 1 (dots on the road, badges at the kerb).
 */
@Composable
@GoogleMapComposable
private fun LineStops(
    route: LineRoute,
    kerbs: Map<String, KerbSide>,
    aside: State<Float>,
    openCode: String?,
    icon: BitmapDescriptor,
    roomyIcon: BitmapDescriptor,
    stem: BitmapDescriptor,
    reducedMotion: Boolean,
    onStopClick: (Stop) -> Unit,
) {
    for (stop in route.stops) {
        key(stop.code) {
            val kerb = kerbs[stop.code]
            val closed by animateFloatAsState(if (stop.code == openCode) 0f else 1f, stopGlide(reducedMotion), label = "stop")
            val spread = if (kerb == null) 0f else aside.value
            val reach = spread * closed
            val at = if (kerb == null) stop.location else between(stop.location, kerb.onRoad, spread)
            if (kerb != null && reach > 0f) {
                Marker(
                    state = rememberUpdatedMarkerState(at.toGoogle()),
                    icon = stem,
                    anchor = CENTER,
                    rotation = kerb.angle,
                    // The stem appears once the badge has left the road, not through it.
                    alpha = ((reach - 0.4f) / 0.6f).coerceIn(0f, 1f),
                    zIndex = 4.8f,
                    onClick = { onStopClick(stop); true },
                )
            }
            Marker(
                state = rememberUpdatedMarkerState(at.toGoogle()),
                icon = if (reach > 0f) roomyIcon else icon,
                anchor = if (kerb != null && reach > 0f) kerbAnchor(kerb.angle, reach) else CENTER,
                zIndex = 5f,
                contentDescription = stop.name,
                onClick = { onStopClick(stop); true },
            )
        }
    }
}

private val CENTER = Offset(0.5f, 0.5f)

/** The anchor that draws a [rememberRoomyBadge] [reach] (0 to 1) of the way to the kerb at [angle]. */
private fun kerbAnchor(angle: Float, reach: Float): Offset {
    val radians = Math.toRadians(angle.toDouble())
    val share = reach * (KERB_REACH / (KERB_REACH * 2 + BADGE_SIZE))
    return Offset(0.5f - share * sin(radians).toFloat(), 0.5f + share * cos(radians).toFloat())
}

/**
 * The stop whose card is open: larger, in its mode's colour, above everything. On a line close
 * up it appears where the badge arrives, just as it gets there.
 */
@Composable
@GoogleMapComposable
private fun OpenedStop(
    stop: Stop,
    kerb: KerbSide?,
    aside: State<Float>,
    small: BitmapDescriptor,
    large: BitmapDescriptor,
    reducedMotion: Boolean,
) {
    val shown = remember { Animatable(if (reducedMotion) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (reducedMotion) return@LaunchedEffect
        if (kerb != null && aside.value > 0f) delay(STOP_GLIDE_MILLIS * 2L / 3)
        shown.animateTo(1f, tween(STOP_OPEN_MILLIS))
    }
    val at = if (kerb == null) stop.location else between(stop.location, kerb.onRoad, aside.value)
    Marker(
        state = rememberUpdatedMarkerState(at.toGoogle()),
        // Two sizes are enough to read as growing.
        icon = if (shown.value < 0.6f) small else large,
        anchor = CENTER,
        alpha = shown.value,
        zIndex = 11f,
        contentDescription = stop.name,
        // Its card is already open; without this Google moves the camera to it.
        onClick = { true },
    )
}

/**
 * Moving vehicles, in their own composable: only these markers should recompose as they move,
 * not every stop on the map.
 *
 * The frame rate follows what can be seen ([BusMotion.frameDelayMillis]): every screen frame
 * at street level, a few a second over the whole city, and none at all while the app is in
 * the background.
 */
@Composable
@GoogleMapComposable
private fun Vehicles(motion: BusMotion, icon: BitmapDescriptor, pixelsPerMeter: () -> Double, onTap: (GLatLng) -> Unit) {
    var vehicles by remember { mutableStateOf<Map<Int, DrawnBus>>(emptyMap()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(motion, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                withFrameNanos { vehicles = motion.drawnAt(SystemClock.elapsedRealtime()) }
                val wait = motion.frameDelayMillis(SystemClock.elapsedRealtime(), pixelsPerMeter())
                delay((wait - FRAME_SLACK_MILLIS).coerceAtLeast(1))
            }
        }
    }
    for ((id, bus) in vehicles) {
        key(id) {
            val state = remember { MarkerState(bus.position.toGoogle()) }
            state.position = bus.position.toGoogle()
            // Keep the last known heading while an off-route bus hasn't moved yet.
            var heading by remember { mutableFloatStateOf(0f) }
            bus.heading?.let { heading = it.toFloat() }
            Marker(
                state = state,
                icon = icon,
                // Flat, so the bus turns along the road and stays aligned with the map.
                flat = true,
                rotation = heading,
                anchor = CENTER,
                zIndex = 8f,
                onClick = { onTap(it.position); true },
            )
        }
    }
}

/**
 * Chevrons gliding along a route in its direction of travel, evenly spaced: each moves one
 * spacing per cycle, so the row looks endless. Flat markers turn with the map. In their own
 * composable, like [Vehicles], so only they recompose on each frame. Those outside [area]
 * aren't drawn, and all of them rest while the app is in the background.
 */
@Composable
@GoogleMapComposable
private fun FlowingChevrons(route: LineRoute, icon: BitmapDescriptor, area: () -> LatLngBounds?, onTap: (GLatLng) -> Unit) {
    val path = remember(route) { MeasuredPolyline(route.shape) }
    val count = remember(path) { (path.lengthMeters / CHEVRON_SPACING_METERS).toInt().coerceIn(3, MAX_CHEVRONS) }
    val spacing = path.lengthMeters / count
    var phase by remember { mutableFloatStateOf(0f) }
    var visible by remember { mutableStateOf<LatLngBounds?>(null) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(path, lifecycle) {
        val start = SystemClock.elapsedRealtime()
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                visible = area()
                phase = ((SystemClock.elapsedRealtime() - start) % CHEVRON_PERIOD_MILLIS) / CHEVRON_PERIOD_MILLIS.toFloat()
                delay(CHEVRON_FRAME_MILLIS)
            }
        }
    }
    for (i in 0 until count) {
        key(i) {
            val along = (i + phase) * spacing
            val point = path.pointAt(along).toGoogle()
            if (visible?.contains(point) != false) {
                val state = remember { MarkerState(point) }
                state.position = point
                Marker(
                    state = state,
                    icon = icon,
                    flat = true,
                    rotation = path.bearingAt(along),
                    anchor = CENTER,
                    zIndex = 4.2f,
                    onClick = { onTap(it.position); true },
                )
            }
        }
    }
}

/** Where a close-up stop is drawn: its point on the road, and the way to its kerb. */
private data class KerbSide(val onRoad: LatLng, /** Degrees clockwise from north. */ val angle: Float)

/** Each stop's place on [route] and its kerb: the right-hand side of the direction of travel. */
private fun kerbSides(route: LineRoute): Map<String, KerbSide> {
    if (route.shape.size < 2) return emptyMap()
    val path = MeasuredPolyline(route.shape)
    return route.stops.mapNotNull { stop ->
        val spot = path.project(stop.location)?.takeIf { it.distanceFromLineMeters <= MAX_KERB_METERS } ?: return@mapNotNull null
        stop.code to KerbSide(path.pointAt(spot.distanceAlongMeters), path.bearingAt(spot.distanceAlongMeters) + 90f)
    }.toMap()
}

/** A stop further than this from its line's shape is drawn where it is. */
private const val MAX_KERB_METERS = 60.0

/** The way the route runs at [along], degrees clockwise from north. */
private fun MeasuredPolyline.bearingAt(along: Double): Float =
    bearing(pointAt((along - 10.0).coerceAtLeast(0.0)), pointAt((along + 10.0).coerceAtMost(lengthMeters)))

/**
 * The area within a screen's size of the camera's target in every direction: generous, since
 * the target sits above the middle of the screen. Null until the map has a size.
 */
private fun nearbyArea(position: CameraPosition, size: IntSize, density: Float): LatLngBounds? {
    if (size == IntSize.Zero) return null
    val scale = pixelsPerMeter(position.zoom, density)
    val latitude = size.height / scale / METERS_PER_DEGREE
    val longitude = size.width / scale / (METERS_PER_DEGREE * cos(Math.toRadians(position.target.latitude)))
    val target = position.target
    return LatLngBounds(
        GLatLng(target.latitude - latitude, target.longitude - longitude),
        GLatLng(target.latitude + latitude, target.longitude + longitude),
    )
}

private const val METERS_PER_DEGREE = 111_320.0

/** These bounds with their south edge moved down by [fraction] of their height. */
private fun LatLngBounds.extendedSouth(fraction: Float): LatLngBounds =
    LatLngBounds(GLatLng(southwest.latitude - (northeast.latitude - southwest.latitude) * fraction, southwest.longitude), northeast)

/** Compass bearing from [from] to [to], degrees clockwise from north. */
private fun bearing(from: LatLng, to: LatLng): Float {
    val dLon = Math.toRadians(to.longitude - from.longitude) * kotlin.math.cos(Math.toRadians(from.latitude))
    val dLat = Math.toRadians(to.latitude - from.latitude)
    return Math.toDegrees(kotlin.math.atan2(dLon, dLat)).toFloat()
}

/** Camera positions kept for the life of the app process, by [TransitMap]'s memoryKey. */
private object CameraMemory {
    val positions = HashMap<String, CameraPosition>()
    val fitted = HashMap<String, String?>()
    val handledRequest = HashMap<String, Int>()
}

private fun bounds(points: List<LatLng>): LatLngBounds =
    LatLngBounds.builder().apply { points.forEach { include(it.toGoogle()) } }.build()
