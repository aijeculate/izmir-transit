package com.aijec.izmirtransit.core.data.importer

import com.aijec.izmirtransit.core.data.source.eshot.EshotStop
import com.aijec.izmirtransit.core.data.text.TurkishText
import com.aijec.izmirtransit.core.model.Direction
import com.aijec.izmirtransit.core.model.geo.LatLng
import com.aijec.izmirtransit.core.model.geo.MeasuredPolyline
import com.aijec.izmirtransit.core.model.geo.PolylineProjection
import com.aijec.izmirtransit.core.model.geo.distanceMeters
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Puts one bus line's stops in order along its two routes.
 *
 * ESHOT's GTFS has the real order but lags behind: on 28 Dec 2026 it still described the
 * August routes, while the stops file (which lines call at a stop) and the route shapes were
 * newer. Line 277 lacked its whole Adatepe extension, 253 listed stops 1 km off its new
 * route, and 793 skipped 14 new stops. So the GTFS order is kept where it still fits the
 * route, stops the line has left are dropped, and the ones it lacks are put in their place
 * on the side of the road they stand on. Lines without GTFS order get all stops that way.
 *
 * Checked on the lines where GTFS and the files agree: 97 % of stops land in the right
 * direction (91 % with the side-of-road rule this replaces).
 */
internal class RouteStops(
    private val routes: Map<Direction, MeasuredPolyline>,
    /** The stops whose record names this line. */
    listed: List<EshotStop>,
    /** Which way buses pass a stop, from every GTFS route calling there. */
    private val headings: Map<String, Double>,
) {
    private val listed = listed.distinctBy { it.code }
    private val listedCodes = listed.mapTo(HashSet()) { it.code }

    /** A stretch of route going by a stop. */
    private class Pass(val direction: Direction, val at: PolylineProjection, val heading: Double, val onRight: Boolean)

    private class Placed(val along: Double, val stop: EshotStop)

    private val passesByStop = HashMap<String, List<Pass>>()

    private fun passes(stop: EshotStop): List<Pass> = passesByStop.getOrPut(stop.code) {
        routes.flatMap { (direction, route) ->
            route.passes(stop.location, ON_ROUTE_METERS, SEPARATE_METERS).map { at ->
                val heading = route.headingAt(at.distanceAlongMeters)
                Pass(direction, at, heading, cross(heading, at.snapped, stop.location) < 0)
            }
        }
    }

    /** Ordered stops per direction. [known] holds the GTFS order of the directions that have one. */
    fun build(known: Map<Direction, List<EshotStop>>): Map<Direction, List<EshotStop>> {
        val byShape = if (known.keys.containsAll(routes.keys)) emptyMap() else place(listed).also(::tidyEnds)
        val result = LinkedHashMap<Direction, MutableList<Placed>>()
        val misplaced = ArrayList<EshotStop>()
        for ((direction, route) in routes) {
            val order = known[direction]
            if (order == null) {
                result[direction] = byShape.getValue(direction)
                continue
            }
            val kept = order.filter { stillCalledAt(it, direction, route) }
            val positions = positionsInOrder(kept, route)
            var last = 0.0
            val sequence = ArrayList<Placed>()
            kept.forEachIndexed { i, stop ->
                val along = positions[i]
                // Out of order with the rest: the route was changed. Put back below, by its place on the road.
                if (along == null && passes(stop).any { it.direction == direction }) { misplaced += stop; return@forEachIndexed }
                last = along ?: last
                sequence += Placed(last, stop)
            }
            result[direction] = sequence
        }

        val have = result.values.flatten().mapTo(HashSet()) { it.stop.code }
        val missing = listed.filter { it.code !in have } + misplaced.filter { it.code in have || it.code !in listedCodes }
        for ((direction, stops) in place(missing.distinctBy { it.code })) {
            val sequence = result.getValue(direction)
            for (placed in stops) {
                if (sequence.any { it.stop.code == placed.stop.code }) continue
                val index = sequence.indexOfFirst { it.along > placed.along }
                sequence.add(if (index < 0) sequence.size else index, placed)
            }
        }
        return result.mapValues { (_, stops) -> stops.map { it.stop } }.filterValues { it.isNotEmpty() }
    }

    private fun stillCalledAt(stop: EshotStop, direction: Direction, route: MeasuredPolyline): Boolean {
        val distance = route.project(stop.location)?.distanceFromLineMeters ?: return true
        if (distance <= LEFT_METERS) return true
        if (stop.code !in listedCodes) return false
        // Named for the line, but on the other direction's road (839 listed four such stops).
        return distance <= END_METERS || passes(stop).none { it.direction != direction }
    }

    /**
     * Positions along the route that never go backwards, for as many stops as possible and as
     * close to the route as possible; null for the stops that don't fit in. A route may pass a
     * stop several times (village spurs, loops), so each has a few candidates.
     */
    private fun positionsInOrder(stops: List<EshotStop>, route: MeasuredPolyline): List<Double?> {
        class State(val stop: Int, val along: Double, val count: Int, val cost: Double, val previous: State?)
        val states = ArrayList<State>()
        stops.forEachIndexed { i, stop ->
            val nearest = route.project(stop.location)?.distanceFromLineMeters ?: return@forEachIndexed
            val candidates = route.passes(stop.location, max(nearest + 25.0, min(LEFT_METERS, nearest + 40.0)), 40.0).take(8)
            val before = states.size
            for (candidate in candidates) {
                val d = candidate.distanceFromLineMeters
                var best = State(i, candidate.distanceAlongMeters, 1, d, null)
                for (k in 0 until before) {
                    val s = states[k]
                    if (s.along > candidate.distanceAlongMeters + BACKWARDS_SLACK_METERS) continue
                    if (s.count + 1 > best.count || (s.count + 1 == best.count && s.cost + d < best.cost)) {
                        best = State(i, candidate.distanceAlongMeters, s.count + 1, s.cost + d, s)
                    }
                }
                states += best
            }
        }
        val positions = arrayOfNulls<Double>(stops.size)
        var state = states.maxWithOrNull(compareBy({ it.count }, { -it.cost }))
        while (state != null) {
            positions[state.stop] = state.along
            state = state.previous
        }
        return positions.asList()
    }

    /** Each stop on the direction whose buses go by on its side of the road, sorted along the route. */
    private fun place(stops: List<EshotStop>): Map<Direction, MutableList<Placed>> {
        val result = routes.mapValues { ArrayList<Placed>() }
        for (stop in stops) {
            val passes = passes(stop)
            if (passes.isEmpty()) continue
            val way = wayAt(stop, passes)
            val alone = twinsOf(stop, TWIN_METERS).isEmpty()
            var placed = false
            for ((direction, route) in routes) {
                val calls = passes.filter {
                    it.direction == direction &&
                        (turn(it.heading, way) <= SAME_WAY_DEGREES || (alone && isEnd(it.at.distanceAlongMeters, route)))
                }
                val best = calls.minByOrNull { it.at.distanceFromLineMeters } ?: continue
                result.getValue(direction) += Placed(best.at.distanceAlongMeters, stop)
                placed = true
            }
            if (!placed) {
                val nearest = passes.minBy { it.at.distanceFromLineMeters }
                result.getValue(nearest.direction) += Placed(nearest.at.distanceAlongMeters, stop)
            }
        }
        result.values.forEach { list -> list.sortBy { it.along } }
        return result
    }

    /** The way buses go at a stop: known from other routes, else the way that has it on the right. */
    private fun wayAt(stop: EshotStop, passes: List<Pass>): Double {
        fun fits(heading: Double) = passes.any { turn(it.heading, heading) <= SAME_WAY_DEGREES }
        val nearest = passes.minBy { it.at.distanceFromLineMeters }
        headings[stop.code]?.takeIf(::fits)?.let { return it }
        val back = (nearest.heading + 180.0) % 360.0
        if (passes.none { turn(it.heading, nearest.heading) > 120.0 }) return nearest.heading // only driven one way
        // The shape is the road's centre line and off by up to 10 m, but two stops facing each
        // other are still on the right sides of one another.
        val twin = twinsOf(stop, TWIN_METERS).minByOrNull { distanceMeters(it.location, stop.location) }
        if (twin != null) {
            headings[twin.code]?.let { (it + 180.0) % 360.0 }?.takeIf(::fits)?.let { return it }
            val side = cross(nearest.heading, twin.location, stop.location)
            if (abs(side) > 2.0) return if (side < 0) nearest.heading else back
        }
        return if (nearest.onRight) nearest.heading else back
    }

    private fun twinsOf(stop: EshotStop, within: Double): List<EshotStop> {
        val name = TurkishText.fold(stop.name)
        return listed.filter { it.code != stop.code && distanceMeters(it.location, stop.location) <= within && TurkishText.fold(it.name) == name }
    }

    /**
     * Buses turn at the ends, where headings say little: every direction gets a stop at each
     * end that has one, and only one of a facing pair, the one the other direction doesn't use.
     */
    private fun tidyEnds(placed: Map<Direction, MutableList<Placed>>) {
        for ((direction, stops) in placed) {
            val length = routes.getValue(direction).lengthMeters
            val ends = listOf<(Double) -> Boolean>({ it < TERMINUS_METERS }, { it > length - TERMINUS_METERS })
            for (atEnd in ends) {
                if (stops.any { atEnd(it.along) }) continue
                val (pass, stop) = listed.flatMap { stop -> passes(stop).filter { it.direction == direction && atEnd(it.at.distanceAlongMeters) }.map { it to stop } }
                    .minByOrNull { it.first.at.distanceFromLineMeters } ?: continue
                stops += Placed(pass.at.distanceAlongMeters, stop)
                stops.sortBy { it.along }
            }
        }
        for ((direction, stops) in placed) {
            val length = routes.getValue(direction).lengthMeters
            val elsewhere = placed.filterKeys { it != direction }.values.flatten().mapTo(HashSet()) { it.stop.code }
            var i = 1
            while (i < stops.size) {
                val (a, b) = stops[i - 1] to stops[i]
                val sameEnd = (a.along < END_METERS && b.along < END_METERS) || (a.along > length - END_METERS && b.along > length - END_METERS)
                val facing = TurkishText.fold(a.stop.name) == TurkishText.fold(b.stop.name) && distanceMeters(a.stop.location, b.stop.location) <= 70.0
                val aUsed = a.stop.code in elsewhere
                if (sameEnd && facing && aUsed != (b.stop.code in elsewhere)) stops.removeAt(if (aUsed) i - 1 else i) else i++
            }
        }
    }

    private fun isEnd(along: Double, route: MeasuredPolyline) = along < TERMINUS_METERS || along > route.lengthMeters - TERMINUS_METERS

    companion object {
        /** A stop this close to a route is on it. */
        private const val ON_ROUTE_METERS = 25.0

        /** Two passes of a stop are at least this far apart along the route. */
        private const val SEPARATE_METERS = 60.0

        /** Further than this from the route, a stop the line isn't named at is no longer served. */
        private const val LEFT_METERS = 60.0
        private const val TERMINUS_METERS = 100.0
        private const val END_METERS = 150.0

        /** Stops of one name this close together are the two sides of the road. */
        private const val TWIN_METERS = 120.0
        private const val SAME_WAY_DEGREES = 60.0
        private const val BACKWARDS_SLACK_METERS = 12.0

        /**
         * Whether both directions are the same closed loop driven the same way round. Nine ring
         * lines are published like that (21, 27, 49, 259, 327, 399, 483, 557, 598), and drawing
         * both put two routes and two sets of stops on top of each other.
         */
        fun isSameLoop(outbound: MeasuredPolyline, inbound: MeasuredPolyline): Boolean {
            if (outbound.points.size < 2 || inbound.points.size < 2) return false
            if (distanceMeters(outbound.points.first(), outbound.points.last()) > 400.0) return false
            val same = (1 until 40).count { i ->
                val along = inbound.lengthMeters * i / 40
                val heading = inbound.headingAt(along)
                outbound.passes(inbound.pointAt(along), 20.0, 40.0).any { turn(outbound.headingAt(it.distanceAlongMeters), heading) <= SAME_WAY_DEGREES }
            }
            return same >= 35
        }

        private fun MeasuredPolyline.headingAt(along: Double) = bearingDegrees(pointAt(along - 10.0), pointAt(along + 10.0))

        fun bearingDegrees(from: LatLng, to: LatLng): Double {
            val dx = (to.longitude - from.longitude) * cos(from.latitude * PI / 180.0)
            val dy = to.latitude - from.latitude
            return (Math.toDegrees(atan2(dx, dy)) + 360.0) % 360.0
        }

        /** The angle between two headings, 0..180. */
        private fun turn(a: Double, b: Double) = abs((a - b + 540.0) % 360.0 - 180.0)

        /** Metres [point] is left (positive) or right (negative) of a line through [from] towards [heading]. */
        private fun cross(heading: Double, from: LatLng, point: LatLng): Double {
            val r = heading * PI / 180.0
            val dx = (point.longitude - from.longitude) * METERS_PER_DEGREE * cos(from.latitude * PI / 180.0)
            val dy = (point.latitude - from.latitude) * METERS_PER_DEGREE
            return sin(r) * dy - cos(r) * dx
        }

        private const val METERS_PER_DEGREE = 111_320.0
    }
}
