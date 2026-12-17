package com.aijec.izmirtransit.core.data.importer

import com.aijec.izmirtransit.core.model.geo.LatLng
import com.aijec.izmirtransit.core.model.geo.MeasuredPolyline
import com.aijec.izmirtransit.core.data.source.eshot.EshotStop
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A north–south two-way street, about 1.1 km long: outbound runs north, return runs south
 * along the same line, as the 4-decimal shapes do. Stops sit 8 m either side of it.
 */
class StopSideTest {
    private val south = LatLng(38.4000, 27.1400)
    private val north = LatLng(38.4100, 27.1400)
    private val outbound = MeasuredPolyline(listOf(south, north))
    private val inbound = MeasuredPolyline(listOf(north, south))

    /** 8 m east is the right-hand side for northbound traffic. */
    private val eastStop = LatLng(38.4050, 27.1400 + 8 / (111_320.0 * kotlin.math.cos(38.405 * kotlin.math.PI / 180)))
    private val westStop = LatLng(38.4050, 27.1400 - 8 / (111_320.0 * kotlin.math.cos(38.405 * kotlin.math.PI / 180)))

    private fun belongs(stop: LatLng, here: MeasuredPolyline, other: MeasuredPolyline) =
        EshotImporter.belongsTo(stop, here, here.project(stop)!!, other, other.project(stop)!!)

    @Test
    fun `a stop on the right of travel belongs to that direction only`() {
        assertTrue(belongs(eastStop, outbound, inbound))
        assertFalse(belongs(eastStop, inbound, outbound))
        assertTrue(belongs(westStop, inbound, outbound))
        assertFalse(belongs(westStop, outbound, inbound))
    }

    /** Same name, neighbouring codes, 10 m apart along the street, both within a metre of its centre line. */
    private val twinNorthbound = EshotStop("13846", "Ahmetli", LatLng(38.40500, 27.14000), listOf("179"))
    private val twinSouthbound = EshotStop("13847", "Ahmetli", LatLng(38.40509, 27.14000), listOf("179"))

    private fun along(stops: List<EshotStop>, line: MeasuredPolyline) =
        stops.map { it to line.project(it.location)!! }.sortedBy { it.second.distanceAlongMeters }

    @Test
    fun `of two same-name stops across the road, each direction keeps the one its buses pass`() {
        // GTFS routes elsewhere show buses passing 13846 northbound and 13847 southbound.
        val stops = listOf(twinNorthbound, twinSouthbound).associateBy { it.code }
        val headings = EshotImporter.travelHeadings(
            listOf(
                listOf("s1", "13846", "n1"),
                listOf("n2", "13847", "s2"),
            ),
            stops + mapOf(
                "s1" to EshotStop("s1", "South", LatLng(38.4040, 27.1400), emptyList()),
                "n1" to EshotStop("n1", "North", LatLng(38.4060, 27.1400), emptyList()),
                "n2" to EshotStop("n2", "North", LatLng(38.4061, 27.1400), emptyList()),
                "s2" to EshotStop("s2", "South", LatLng(38.4041, 27.1400), emptyList()),
            ),
        )
        val both = listOf(twinNorthbound, twinSouthbound)
        assertEquals(listOf("13846"), EshotImporter.dropOppositeTwins(along(both, outbound), outbound, headings).map { it.first.code })
        assertEquals(listOf("13847"), EshotImporter.dropOppositeTwins(along(both, inbound), inbound, headings).map { it.first.code })
    }

    @Test
    fun `stops with different names are never merged`() {
        val other = twinSouthbound.copy(code = "41425", name = "Hoca")
        val kept = EshotImporter.dropOppositeTwins(along(listOf(twinNorthbound, other), outbound), outbound, emptyMap())
        assertEquals(2, kept.size)
    }

    @Test
    fun `a stop at a terminus is kept for both directions`() {
        val atEnd = LatLng(38.40995, 27.1400 + 0.00008)
        assertTrue(belongs(atEnd, outbound, inbound))
        assertTrue(belongs(atEnd, inbound, outbound))
    }
}
