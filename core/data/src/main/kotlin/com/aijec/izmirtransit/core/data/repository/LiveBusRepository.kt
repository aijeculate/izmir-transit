package com.aijec.izmirtransit.core.data.repository

import com.aijec.izmirtransit.core.data.live.EtaEstimator
import com.aijec.izmirtransit.core.data.live.FetchResult
import com.aijec.izmirtransit.core.data.live.DirectionResolver
import com.aijec.izmirtransit.core.data.live.GhostFilter
import com.aijec.izmirtransit.core.data.live.LiveCache
import com.aijec.izmirtransit.core.data.live.map
import com.aijec.izmirtransit.core.data.live.pollLive
import com.aijec.izmirtransit.core.data.source.eshot.live.IztekLiveDataSource
import com.aijec.izmirtransit.core.data.source.eshot.live.RawBusPosition
import com.aijec.izmirtransit.core.model.ApproachingBus
import com.aijec.izmirtransit.core.model.LiveBus
import com.aijec.izmirtransit.core.model.LiveSnapshot
import com.aijec.izmirtransit.core.model.geo.LatLng
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onEach
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Live positions and arrivals as polling flows. Collect them only for what is on screen
 * and only while started; polling stops as soon as collection does. The last results are kept
 * for a short while (one instance app-wide), so coming back to a screen doesn't blank it.
 */
@Singleton
class LiveBusRepository @Inject constructor(
    private val source: IztekLiveDataSource,
    private val lines: LineRepository,
    private val stops: StopRepository,
    private val ghostFilter: GhostFilter,
    private val etaEstimator: EtaEstimator,
    private val clock: Clock,
) {
    private val lastArrivals = LiveCache<List<ApproachingBus>>(clock, MAX_ARRIVALS_AGE)
    private val lastBuses = LiveCache<List<LiveBus>>(clock, MAX_POSITIONS_AGE)

    fun observeLine(lineCode: String, interval: Duration = DEFAULT_INTERVAL): Flow<LiveSnapshot<List<LiveBus>>> = flow {
        val routes = lines.measuredRoutes(lineCode)
        var previousRaw = emptyList<RawBusPosition>()
        var previousSelected = emptyMap<Int, LatLng>()
        val directions = DirectionResolver()
        emitAll(
            pollLive(interval, clock, initial = lastBuses[lineCode]) {
                source.lineBusPositions(lineCode).map { raw ->
                    val result = ghostFilter.filter(lineCode, raw, routes, previousRaw, previousSelected)
                    previousRaw = raw
                    previousSelected = result.buses.associate { it.busId to it.position }
                    directions.resolve(result.buses, routes)
                }
            }.onEach { lastBuses[lineCode] = it },
        )
    }.flowOn(Dispatchers.Default) // Ghost filtering projects every bus onto the route.

    /** Buses approaching a stop, sorted by stops remaining, each with an approximate ETA. */
    fun observeStop(stopCode: String, interval: Duration = DEFAULT_INTERVAL): Flow<LiveSnapshot<List<ApproachingBus>>> = flow {
        val stopLocation = stops.stop(stopCode)?.location
        emitAll(
            pollLive(interval, clock, initial = lastArrivals[stopCode]) { fetchArrivals(stopCode, stopLocation) }
                .onEach { lastArrivals[stopCode] = it },
        )
    }.flowOn(Dispatchers.Default)

    /** A single fetch of [observeStop]'s data, for places that can't poll (the widget). */
    suspend fun stopArrivalsOnce(stopCode: String): FetchResult<List<ApproachingBus>> =
        fetchArrivals(stopCode, stops.stop(stopCode)?.location)

    private suspend fun fetchArrivals(stopCode: String, stopLocation: LatLng?): FetchResult<List<ApproachingBus>> =
        when (val result = source.approachingBuses(stopCode)) {
            is FetchResult.Failure -> result
            is FetchResult.Success -> {
                val buses = result.value
                    .distinctBy { it.busId to it.lineCode }
                    .filter { ghostFilter.isPlausible(it.position, lines.measuredRoutes(it.lineCode)) }
                    .map { bus ->
                        val route = lines.measuredRoutes(bus.lineCode)[bus.direction]
                        ApproachingBus(
                            busId = bus.busId,
                            lineCode = bus.lineCode,
                            lineName = bus.lineName,
                            direction = bus.direction,
                            stopsRemaining = bus.stopsRemaining,
                            position = bus.position,
                            wheelchairAccessible = bus.wheelchairAccessible,
                            bikeRack = bus.bikeRack,
                            eta = etaEstimator.estimate(bus.position, bus.stopsRemaining, stopLocation, route),
                        )
                    }
                    .sortedWith(compareBy({ it.stopsRemaining }, { it.eta.minutes }))
                FetchResult.Success(buses, result.skippedRecords)
            }
        }

    companion object {
        /** Brief: 10–15 s. Each screen's poll costs one request from the shared 1/s budget. */
        val DEFAULT_INTERVAL = 15.seconds

        /** How old remembered arrivals may be when a screen comes back; a bus passes a stop in about a minute. */
        private val MAX_ARRIVALS_AGE = 2.minutes

        /** Positions on the map go out of date faster. */
        private val MAX_POSITIONS_AGE = 45.seconds
    }
}
