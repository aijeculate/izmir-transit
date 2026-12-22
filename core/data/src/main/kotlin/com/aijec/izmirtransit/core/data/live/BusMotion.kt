package com.aijec.izmirtransit.core.data.live

import com.aijec.izmirtransit.core.model.Direction
import com.aijec.izmirtransit.core.model.LiveBus
import com.aijec.izmirtransit.core.model.geo.LatLng
import com.aijec.izmirtransit.core.model.geo.MeasuredPolyline
import com.aijec.izmirtransit.core.model.geo.distanceMeters
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min

/**
 * Keeps buses moving between server updates. The İztek positions change less often than
 * we poll, so drawing them as-is makes buses jump. Each bus is tracked as a distance
 * along its route with a speed measured from successive real updates; between updates it
 * is extrapolated along the route, capped so a stale bus never drifts far. When a real
 * update arrives the drawn position glides to the corrected one instead of snapping.
 *
 * Not thread-safe; use from one thread (the UI).
 */
class BusMotion(
    /** Upper bound for a plausible city-bus speed (about 58 km/h). */
    private val maxSpeedMps: Double = 16.0,
    /** Never extrapolate further than this past the last real update. */
    private val maxExtrapolationMillis: Long = 45_000,
    /** Buses further than this from their route are drawn as reported, without prediction. */
    private val onRouteMeters: Double = 60.0,
    /** How long a correction glide takes. */
    private val correctionMillis: Long = 1_500,
    /**
     * Predicted speed is a little below measured, because buses stop at stops and the
     * glide back after an overshoot looks worse than lagging slightly.
     */
    private val speedFactor: Double = 0.85,
) {
    private sealed interface Track {
        val direction: Direction
    }

    /** Off-route or no shape: drawn where reported, gliding between reports. */
    private class Free(
        override val direction: Direction,
        var from: LatLng,
        var to: LatLng,
        var changedAt: Long,
        /** The way it faced before this move, kept while it stands still. */
        var heading: Double? = null,
    ) : Track

    private class OnRoute(
        override val direction: Direction,
        val route: MeasuredPolyline,
        var lastAlong: Double,
        var lastAt: Long,
        var speed: Double?,
        var correctionFrom: Double,
        var correctionAt: Long,
    ) : Track

    private val tracks = HashMap<Int, Track>()

    /** Feeds a fresh poll result. Buses missing from [buses] are dropped. */
    fun update(buses: List<LiveBus>, routes: Map<Direction, MeasuredPolyline>, nowMillis: Long) {
        val seen = HashSet<Int>()
        for (bus in buses) {
            seen += bus.busId
            val route = routes[bus.direction]
            val projection = route?.project(bus.position)
            val existing = tracks[bus.busId]
            if (route == null || projection == null || projection.distanceFromLineMeters > onRouteMeters) {
                val drawn = existing?.let { positionOf(it, nowMillis).first } ?: bus.position
                val heading = existing?.let { headingOf(it, nowMillis) }
                tracks[bus.busId] = Free(bus.direction, from = drawn, to = bus.position, changedAt = nowMillis, heading = heading)
                continue
            }
            val along = projection.distanceAlongMeters
            if (existing !is OnRoute || existing.direction != bus.direction || existing.route !== route) {
                tracks[bus.busId] = OnRoute(bus.direction, route, along, nowMillis, speed = null, correctionFrom = along, correctionAt = 0)
                continue
            }
            // Same coordinates as before: the server hasn't updated this bus. Keep
            // extrapolating from the last real update rather than restarting the clock.
            if (abs(along - existing.lastAlong) < 1.0) continue

            val seconds = (nowMillis - existing.lastAt) / 1000.0
            val observed = if (seconds > 0) (along - existing.lastAlong) / seconds else 0.0
            existing.correctionFrom = drawnAlong(existing, nowMillis)
            existing.correctionAt = nowMillis
            existing.speed = when {
                // Backwards or teleport: stop predicting until it settles.
                observed < 0 || observed > maxSpeedMps -> 0.0
                existing.speed == null -> observed
                else -> 0.5 * existing.speed!! + 0.5 * observed
            }
            existing.lastAlong = along
            existing.lastAt = nowMillis
        }
        tracks.keys.retainAll(seen)
    }

    /** Where to draw every tracked bus at [nowMillis]. */
    fun positionsAt(nowMillis: Long): Map<Int, Pair<LatLng, Direction>> =
        tracks.mapValues { (_, track) -> positionOf(track, nowMillis) }

    /**
     * Every tracked bus at [nowMillis] with the way it faces, for drawing it turned along the
     * road: degrees clockwise from north. On its route that is the route's direction where the
     * bus is; off its route, the way it last moved. Null until an off-route bus has moved.
     */
    fun drawnAt(nowMillis: Long): Map<Int, DrawnBus> =
        tracks.mapValues { (_, track) ->
            val (position, direction) = positionOf(track, nowMillis)
            DrawnBus(position, direction, headingOf(track, nowMillis))
        }

    /**
     * How long the next frame can wait at [nowMillis] without the motion looking stepped: the
     * time the fastest bus needs to cross half a pixel. Zoomed in that is every screen frame
     * (60 fps); zoomed out, where a bus creeps a pixel or two a second, a few frames a second
     * look exactly the same and cost far less. Nothing moving needs only the idle rate.
     */
    fun frameDelayMillis(nowMillis: Long, pixelsPerMeter: Double): Long {
        val pixelsPerSecond = (tracks.values.maxOfOrNull { drawnSpeed(it, nowMillis) } ?: 0.0) * pixelsPerMeter
        if (pixelsPerSecond <= 0.0) return IDLE_FRAME_MILLIS
        return (1_000.0 * PIXELS_PER_FRAME / pixelsPerSecond).toLong().coerceIn(MIN_FRAME_MILLIS, IDLE_FRAME_MILLIS)
    }

    /** How fast a bus is drawn moving, in m/s: its predicted speed plus any correction glide. */
    private fun drawnSpeed(track: Track, nowMillis: Long): Double = when (track) {
        is Free -> if (nowMillis - track.changedAt < correctionMillis) glideSpeed(distanceMeters(track.from, track.to)) else 0.0
        is OnRoute -> {
            val predicting = nowMillis - track.lastAt < maxExtrapolationMillis
            val predicted = if (predicting) (track.speed ?: 0.0) * speedFactor else 0.0
            val gliding = nowMillis - track.correctionAt < correctionMillis
            predicted + if (gliding) glideSpeed(abs(track.lastAlong - track.correctionFrom)) else 0.0
        }
    }

    /** The glide's top speed: it eases out, so it starts at twice its average. */
    private fun glideSpeed(meters: Double) = 2 * meters / (correctionMillis / 1_000.0)

    private fun headingOf(track: Track, nowMillis: Long): Double? = when (track) {
        is OnRoute -> {
            val along = drawnAlong(track, nowMillis)
            val behind = track.route.pointAt(max(along - HEADING_SPAN_METERS, 0.0))
            val ahead = track.route.pointAt(min(along + HEADING_SPAN_METERS, track.route.lengthMeters))
            bearing(behind, ahead)
        }
        is Free -> if (track.from == track.to) track.heading else bearing(track.from, track.to) ?: track.heading
    }

    private fun positionOf(track: Track, nowMillis: Long): Pair<LatLng, Direction> = when (track) {
        is Free -> {
            val t = easedFraction(nowMillis - track.changedAt)
            LatLng(
                track.from.latitude + (track.to.latitude - track.from.latitude) * t,
                track.from.longitude + (track.to.longitude - track.from.longitude) * t,
            ) to track.direction
        }
        is OnRoute -> track.route.pointAt(drawnAlong(track, nowMillis)) to track.direction
    }

    /** Predicted distance along the route, blended out of the last correction. */
    private fun drawnAlong(track: OnRoute, nowMillis: Long): Double {
        val elapsed = min(max(nowMillis - track.lastAt, 0), maxExtrapolationMillis)
        val predicted = track.lastAlong + (track.speed ?: 0.0) * speedFactor * elapsed / 1000.0
        val clamped = min(predicted, track.route.lengthMeters)
        val t = easedFraction(nowMillis - track.correctionAt)
        return track.correctionFrom + (clamped - track.correctionFrom) * t
    }

    /** Compass bearing from [from] to [to], degrees clockwise from north; null if they coincide. */
    private fun bearing(from: LatLng, to: LatLng): Double? {
        val dLon = Math.toRadians(to.longitude - from.longitude) * cos(Math.toRadians(from.latitude))
        val dLat = Math.toRadians(to.latitude - from.latitude)
        if (dLon == 0.0 && dLat == 0.0) return null
        return (Math.toDegrees(atan2(dLon, dLat)) + 360.0) % 360.0
    }

    private fun easedFraction(elapsedMillis: Long): Double {
        val x = (elapsedMillis.toDouble() / correctionMillis).coerceIn(0.0, 1.0)
        return 1 - (1 - x) * (1 - x) // ease-out
    }
}

/** A bus as drawn: where, in which direction of its line, and facing which way. */
data class DrawnBus(val position: LatLng, val direction: Direction, val heading: Double?)

/** Half the stretch of route used to tell which way a bus faces. */
private const val HEADING_SPAN_METERS = 12.0

/** A step this small between frames still looks continuous. */
private const val PIXELS_PER_FRAME = 0.5
private const val MIN_FRAME_MILLIS = 16L
private const val IDLE_FRAME_MILLIS = 250L
