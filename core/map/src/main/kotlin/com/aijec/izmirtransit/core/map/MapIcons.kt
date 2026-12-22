package com.aijec.izmirtransit.core.map

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DirectionsBoat
import androidx.compose.material.icons.filled.DirectionsBus
import androidx.compose.material.icons.filled.Subway
import androidx.compose.material.icons.filled.Train
import androidx.compose.material.icons.filled.Tram
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.lerp
import com.aijec.izmirtransit.core.model.TransitMode
import com.aijec.izmirtransit.core.ui.ModeBrands
import com.aijec.izmirtransit.core.ui.modeGlyph
import com.google.android.gms.maps.model.BitmapDescriptor
import com.google.maps.android.compose.MapsComposeExperimentalApi
import com.google.maps.android.compose.rememberComposeBitmapDescriptor

// Marker artwork is drawn with Compose and turned into bitmaps once per look (the keys).
// Stops are rounded badges with the mode's pictogram rather than bare dots, so a bus stop,
// a tram stop and a pier read differently at a glance.

fun glyphFor(mode: TransitMode): ImageVector = modeGlyph(mode)

/** A filled badge: the stops of the selected line, and boarding points of a plan. */
@OptIn(MapsComposeExperimentalApi::class)
@Composable
internal fun rememberFilledBadge(mode: TransitMode, color: Color, size: Dp = 24.dp): BitmapDescriptor =
    rememberComposeBitmapDescriptor(mode, color, size) { FilledBadge(mode, color, size) }

@Composable
private fun FilledBadge(mode: TransitMode, color: Color, size: Dp, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(size)
            .clip(RoundedCornerShape(size / 3.5f))
            .background(Color.White)
            .padding(1.5.dp)
            .clip(RoundedCornerShape(size / 4f))
            .background(color),
        contentAlignment = Alignment.Center,
    ) {
        Icon(glyphFor(mode), contentDescription = null, tint = Color.White, modifier = Modifier.size(size * 0.62f))
    }
}

/** The eight ways a [rememberSideBadge] can point, clockwise from north in 45 degree steps. */
internal const val SIDE_STEPS = 8

/** The [rememberSideBadge] step nearest to [degrees] clockwise from north. */
internal fun sideStep(degrees: Double): Int = Math.floorMod(Math.round(degrees / 45.0).toInt(), SIDE_STEPS)

/**
 * A stop close up: a dot on the road and its badge standing beside it on a short stem, so a
 * bus at the stop never covers the badge. [step] is the side it stands on ([sideStep]). The
 * marker is anchored at its centre, the dot.
 */
@OptIn(MapsComposeExperimentalApi::class)
@Composable
internal fun rememberSideBadge(mode: TransitMode, color: Color, step: Int, size: Dp = 26.dp, reach: Dp = 28.dp): BitmapDescriptor =
    rememberComposeBitmapDescriptor("side", mode, color, step, size) {
        val angle = Math.toRadians(step * 45.0)
        val dx = reach * kotlin.math.sin(angle).toFloat()
        val dy = -reach * kotlin.math.cos(angle).toFloat()
        Box(Modifier.size(reach * 2 + size), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(reach * 2 + size)) {
                val badge = center + Offset(dx.toPx(), dy.toPx())
                drawLine(color, center, badge, strokeWidth = 5.dp.toPx(), cap = StrokeCap.Round)
                drawLine(Color.White, center, badge, strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
                drawCircle(color, radius = 5.5.dp.toPx())
                drawCircle(Color.White, radius = 3.5.dp.toPx())
            }
            FilledBadge(mode, color, size, Modifier.offset(dx, dy))
        }
    }

/** An outlined badge on the map's panel colour: any stop in view, not tied to a line. */
@OptIn(MapsComposeExperimentalApi::class)
@Composable
internal fun rememberOutlinedBadge(mode: TransitMode, color: Color, panel: Color, size: Dp = 22.dp): BitmapDescriptor =
    rememberComposeBitmapDescriptor(mode, color, panel, size) {
        Box(
            Modifier
                .size(size)
                .clip(RoundedCornerShape(size / 3.5f))
                .background(panel)
                .border(1.5.dp, color, RoundedCornerShape(size / 3.5f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(glyphFor(mode), contentDescription = null, tint = color, modifier = Modifier.size(size * 0.6f))
        }
    }

/** A small ringed disc: the selected line's stops when zoomed out, where badges would crowd. */
@OptIn(MapsComposeExperimentalApi::class)
@Composable
internal fun rememberRingDot(color: Color, size: Dp = 11.dp): BitmapDescriptor =
    rememberComposeBitmapDescriptor(color, size) {
        Box(
            Modifier
                .size(size)
                .clip(CircleShape)
                .background(Color.White)
                .border(2.5.dp, color, CircleShape),
        )
    }

/**
 * A live vehicle, seen from above: a bus in its mode's brand colour (ESHOT red) with a white
 * outline, the windscreen at the front. Drawn pointing north; the marker's rotation turns it
 * along the road, so it reads as a vehicle and never as one of the line's round stops.
 */
@OptIn(MapsComposeExperimentalApi::class)
@Composable
internal fun rememberVehicleIcon(mode: TransitMode, length: Dp = 40.dp): BitmapDescriptor {
    val body = ModeBrands.of(mode).primary
    return rememberComposeBitmapDescriptor("vehicle-top", mode, length) {
        Canvas(Modifier.size(width = length * 0.5f, height = length)) {
            val w = size.width
            val h = size.height
            val outline = w * 0.09f
            val radius = CornerRadius(w * 0.24f)
            // White outline, then the body inside it.
            drawRoundRect(Color.White, cornerRadius = radius)
            drawRoundRect(
                body,
                topLeft = Offset(outline, outline),
                size = Size(w - 2 * outline, h - 2 * outline),
                cornerRadius = CornerRadius(w * 0.18f),
            )
            // Windscreen at the front (top), rear window at the back.
            drawRoundRect(
                Color(0xFFCFE3F5),
                topLeft = Offset(w * 0.2f, h * 0.08f),
                size = Size(w * 0.6f, h * 0.15f),
                cornerRadius = CornerRadius(w * 0.08f),
            )
            drawRoundRect(
                lerp(body, Color.Black, 0.35f),
                topLeft = Offset(w * 0.24f, h * 0.88f),
                size = Size(w * 0.52f, h * 0.05f),
                cornerRadius = CornerRadius(w * 0.04f),
            )
            // Roof air-conditioning unit.
            drawRoundRect(
                lerp(body, Color.Black, 0.18f),
                topLeft = Offset(w * 0.26f, h * 0.36f),
                size = Size(w * 0.48f, h * 0.26f),
                cornerRadius = CornerRadius(w * 0.08f),
            )
        }
    }
}

/**
 * A white chevron stamped along a route line to show its direction of travel. Google Maps
 * scales the texture to the line's width and stamps it with the image's bottom facing the
 * line's end, so the chevron points down and fills the full width; the tall canvas spaces
 * the arrows out instead of packing them nose to tail.
 */
@OptIn(MapsComposeExperimentalApi::class)
@Composable
internal fun rememberChevron(width: Dp = 14.dp): BitmapDescriptor =
    rememberComposeBitmapDescriptor("chevron", width) {
        Canvas(Modifier.size(width, width * 2.6f)) {
            val w = size.width
            val stroke = w * 0.2f
            val tipY = size.height / 2 + w * 0.22f
            val chevron = Path().apply {
                moveTo(stroke * 0.7f, tipY - w * 0.42f)
                lineTo(w / 2, tipY)
                lineTo(w - stroke * 0.7f, tipY - w * 0.42f)
            }
            drawPath(chevron, Color.White, style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }

/**
 * A chevron for [FlowingChevrons]: white with a dark outline so it reads on any route
 * colour, pointing north (the marker's rotation turns it along the route).
 */
@OptIn(MapsComposeExperimentalApi::class)
@Composable
internal fun rememberFlowChevron(size: Dp = 16.dp): BitmapDescriptor =
    rememberComposeBitmapDescriptor("flow-chevron", size) {
        Canvas(Modifier.size(size)) {
            val w = size.toPx()
            val chevron = Path().apply {
                moveTo(w * 0.22f, w * 0.68f)
                lineTo(w * 0.5f, w * 0.36f)
                lineTo(w * 0.78f, w * 0.68f)
            }
            drawPath(chevron, Color(0xCC0B1220), style = Stroke(width = w * 0.30f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawPath(chevron, Color.White, style = Stroke(width = w * 0.16f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }

/** Start of a planned journey: a white-ringed accent disc. */
@OptIn(MapsComposeExperimentalApi::class)
@Composable
internal fun rememberOriginDot(color: Color, size: Dp = 16.dp): BitmapDescriptor =
    rememberComposeBitmapDescriptor("origin", color, size) {
        Box(
            Modifier
                .size(size)
                .clip(CircleShape)
                .background(Color.White)
                .padding(3.dp)
                .clip(CircleShape)
                .background(color),
        )
    }
