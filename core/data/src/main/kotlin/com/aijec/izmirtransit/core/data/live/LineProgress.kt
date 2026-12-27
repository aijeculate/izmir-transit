package com.aijec.izmirtransit.core.data.live

import com.aijec.izmirtransit.core.model.LiveBus
import com.aijec.izmirtransit.core.model.LineRoute
import com.aijec.izmirtransit.core.model.geo.MeasuredPolyline
import java.time.Duration
import java.time.Instant

/** One direction of a line with every stop's distance along the drawn route. */
class LineStops(val route: LineRoute) {
    val line = MeasuredPolyline(if (route.shape.size >= 2) route.shape else route.stops.map { it.location })

    /** Metres from the start of the route to each stop, never decreasing. */
    val along: List<Double> = buildList {
        var from = 0.0
        route.stops.forEach { stop ->
            from = line.projectAfter(stop.location, from)?.distanceAlongMeters ?: from
            add(from)
        }
    }
}

/** Where one bus is on its line. Stops are indices into [LineRoute.stops]. */
data class LineProgress(
    val busId: Int,
    /** The stop it passed last; the next one is `lastStop + 1`. */
    val lastStop: Int,
    /** About when it passed [lastStop]. */
    val passedAt: Instant,
    /** About when it reaches each later stop: `arrivals[0]` is the next stop. */
    val arrivals: List<Instant>,
) {
    fun arrivalAt(stop: Int): Instant? = arrivals.getOrNull(stop - lastStop - 1)
}

/**
 * Turns bus positions into "passed Selvi at 18:08, at İnkılap about 18:10" for the line widget.
 * The feed has positions only, so both times are estimates from the distance along the route.
 * The time a stop was passed is worked out once and then kept: recalculating it on each poll
 * would move it later and later while the bus waits in traffic.
 *
 * Keeps memory between polls; use one per line and direction.
 */
class LineProgressTracker(
    private val stops: LineStops,
    /** Same average speed as [EtaEstimator]. */
    private val metersPerMinute: Double = 300.0,
) {
    private data class Sighting(val lastStop: Int, val passedAt: Instant, val along: Double, val at: Instant)

    private val seen = mutableMapOf<Int, Sighting>()

    /**
     * The bus to show out of [buses] (those going this way): the next one to reach stop
     * [target], or without one the bus furthest along. Null when none qualifies.
     */
    fun progress(buses: List<LiveBus>, target: Int?, now: Instant): LineProgress? {
        val along = stops.along
        if (along.size < 2) return null
        val positions = buses.mapNotNull { bus -> stops.line.project(bus.position)?.let { bus.busId to it.distanceAlongMeters } }
        seen.keys.retainAll(positions.map { it.first }.toSet())
        val sightings = positions.associate { (busId, at) -> busId to sight(busId, at, now) }
        val limit = target?.let { along[it] + AT_STOP_METERS } ?: (along.last() - AT_STOP_METERS)
        val (busId, position) = positions.filter { it.second <= limit }.maxByOrNull { it.second } ?: return null
        val sighting = sightings.getValue(busId)
        // Pulling in at the chosen stop still counts as "arriving there", not as past it.
        val last = if (target != null && target > 0) sighting.lastStop.coerceAtMost(target - 1) else sighting.lastStop
        return LineProgress(
            busId = busId,
            lastStop = last,
            passedAt = if (last == sighting.lastStop) sighting.passedAt else now.minus(travel(position - along[last])),
            arrivals = (last + 1..along.lastIndex).map { now.plus(travel(along[it] - position)) },
        )
    }

    private fun sight(busId: Int, position: Double, now: Instant): Sighting {
        val along = stops.along
        val last = along.indexOfLast { it <= position + AT_STOP_METERS }.coerceIn(0, along.lastIndex - 1)
        val before = seen[busId]
        val passedAt = when {
            before != null && before.lastStop == last -> before.passedAt
            // Seen on both sides of the stop a moment apart: it passed somewhere in between.
            before != null && last > before.lastStop && position > before.along && Duration.between(before.at, now) <= FRESH -> {
                val share = ((along[last] - before.along) / (position - before.along)).coerceIn(0.0, 1.0)
                before.at.plusMillis((Duration.between(before.at, now).toMillis() * share).toLong())
            }
            else -> now.minus(travel(position - along[last]))
        }
        return Sighting(last, passedAt, position, now).also { seen[busId] = it }
    }

    private fun travel(meters: Double): Duration = Duration.ofMillis((meters.coerceAtLeast(0.0) / metersPerMinute * 60_000).toLong())

    private companion object {
        const val AT_STOP_METERS = 25.0
        val FRESH: Duration = Duration.ofMinutes(2)
    }
}
