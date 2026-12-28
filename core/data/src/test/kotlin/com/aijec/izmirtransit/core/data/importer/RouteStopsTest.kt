package com.aijec.izmirtransit.core.data.importer

import com.aijec.izmirtransit.core.data.source.eshot.EshotStop
import com.aijec.izmirtransit.core.model.Direction
import com.aijec.izmirtransit.core.model.geo.LatLng
import com.aijec.izmirtransit.core.model.geo.MeasuredPolyline
import kotlin.math.PI
import kotlin.math.cos
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A north–south two-way street, 2 km long: outbound runs north, return runs south along the
 * same line, as the 4-decimal shapes do. Points are given in metres east and north of its foot.
 */
class RouteStopsTest {
    private fun at(east: Double, north: Double) =
        LatLng(38.4 + north / 111_320.0, 27.14 + east / (111_320.0 * cos(38.4 * PI / 180)))

    private fun route(vararg points: Pair<Double, Double>) = MeasuredPolyline(points.map { at(it.first, it.second) })

    private fun stop(code: String, east: Double, north: Double, name: String = code) = EshotStop(code, name, at(east, north), listOf("1"))

    private val street = mapOf(
        Direction.OUTBOUND to route(0.0 to 0.0, 0.0 to 2000.0),
        Direction.RETURN to route(0.0 to 2000.0, 0.0 to 0.0),
    )

    private fun build(
        routes: Map<Direction, MeasuredPolyline>,
        listed: List<EshotStop>,
        known: Map<Direction, List<EshotStop>> = emptyMap(),
        headings: Map<String, Double> = emptyMap(),
    ) = RouteStops(routes, listed, headings).build(known).mapValues { (_, stops) -> stops.map { it.code } }

    private val south = stop("south", 0.0, 0.0)
    private val north = stop("north", 0.0, 2000.0)

    @Test
    fun `without an order each side of the road goes to the direction driving on it, ends to both`() {
        val result = build(street, listOf(north, stop("west", -8.0, 900.0), stop("east", 8.0, 1000.0), south))
        assertEquals(listOf("south", "east", "north"), result[Direction.OUTBOUND])
        assertEquals(listOf("north", "west", "south"), result[Direction.RETURN])
    }

    @Test
    fun `two stops of one name are split even when both lie on one side of the centre line`() {
        // The published line is off by a few metres: both "Ahmetli" stand east of it.
        val stops = listOf(south, stop("13846", 12.0, 1000.0, "Ahmetli"), stop("13847", 4.0, 1010.0, "Ahmetli"), north)
        val result = build(street, stops)
        assertEquals(listOf("south", "13846", "north"), result[Direction.OUTBOUND])
        assertEquals(listOf("north", "13847", "south"), result[Direction.RETURN])
    }

    @Test
    fun `the way other routes pass a stop wins over the side it seems to be on`() {
        val stops = listOf(south, stop("a", 2.0, 1000.0), north)
        val result = build(street, stops, headings = mapOf("a" to 180.0))
        assertEquals(listOf("south", "north"), result[Direction.OUTBOUND])
        assertEquals(listOf("north", "a", "south"), result[Direction.RETURN])
    }

    @Test
    fun `an old order loses the stops the line left and gains the new ones in their place`() {
        val kept = stop("kept", 8.0, 500.0)
        val old = stop("old", 700.0, 900.0)
        val new = stop("new", 8.0, 1200.0)
        val result = build(
            street,
            listed = listOf(south, kept, new, north),
            known = mapOf(Direction.OUTBOUND to listOf(south, kept, old, north), Direction.RETURN to listOf(north, south)),
        )
        assertEquals(listOf("south", "kept", "new", "north"), result[Direction.OUTBOUND])
        assertEquals(listOf("north", "south"), result[Direction.RETURN])
    }

    @Test
    fun `stops the route now passes in another order are put back by their place on the road`() {
        val stops = (1..5).map { stop("s$it", 8.0, it * 300.0) }
        val result = build(
            street,
            listed = stops + south + north,
            known = mapOf(
                Direction.OUTBOUND to listOf(south, stops[0], stops[3], stops[1], stops[2], stops[4], north),
                Direction.RETURN to listOf(north, south),
            ),
        )
        assertEquals(listOf("south", "s1", "s2", "s3", "s4", "s5", "north"), result[Direction.OUTBOUND])
    }

    @Test
    fun `an order that fits is kept, also through a village the bus goes in and out of`() {
        val spur = mapOf(
            Direction.OUTBOUND to route(0.0 to 0.0, 0.0 to 1000.0, 600.0 to 1000.0, 0.0 to 1000.0, 0.0 to 2000.0),
            Direction.RETURN to route(0.0 to 2000.0, 0.0 to 0.0),
        )
        val into = stop("into", 300.0, 992.0, "Köy yolu")
        val square = stop("square", 600.0, 1000.0)
        val outOf = stop("outOf", 300.0, 1008.0, "Köy yolu")
        val order = listOf(south, into, square, outOf, north)
        val result = build(spur, order, mapOf(Direction.OUTBOUND to order, Direction.RETURN to listOf(north, south)))
        assertEquals(order.map { it.code }, result[Direction.OUTBOUND])
    }

    @Test
    fun `a loop published for both directions keeps the one with departures`() {
        val loop = listOf(at(0.0, 0.0), at(0.0, 800.0), at(600.0, 800.0), at(600.0, 0.0), at(10.0, 0.0))
        val shapes = mapOf(
            ("21" to Direction.OUTBOUND) to loop, ("21" to Direction.RETURN) to loop,
            // Out and back along one street is not a loop.
            ("5" to Direction.OUTBOUND) to listOf(at(0.0, 0.0), at(0.0, 2000.0)), ("5" to Direction.RETURN) to listOf(at(0.0, 2000.0), at(0.0, 0.0)),
            // The same square driven the other way round is a real return.
            ("6" to Direction.OUTBOUND) to loop, ("6" to Direction.RETURN) to loop.reversed(),
        )
        val timed = mapOf("21" to setOf(Direction.RETURN), "5" to setOf(Direction.OUTBOUND), "6" to setOf(Direction.OUTBOUND))
        assertEquals(listOf("21" to Direction.OUTBOUND), EshotImporter.repeatedLoops(shapes, timed))
    }
}
