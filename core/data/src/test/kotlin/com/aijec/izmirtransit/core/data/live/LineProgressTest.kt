package com.aijec.izmirtransit.core.data.live

import com.aijec.izmirtransit.core.model.Direction
import com.aijec.izmirtransit.core.model.LineRoute
import com.aijec.izmirtransit.core.model.LiveBus
import com.aijec.izmirtransit.core.model.Stop
import com.aijec.izmirtransit.core.model.TransitMode
import com.aijec.izmirtransit.core.model.geo.LatLng
import java.time.Duration
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LineProgressTest {
    // Five stops 600 m apart on a straight street: two minutes each at 300 m/min.
    private val metersPerDegree = 111_195.0
    private fun at(meters: Double) = LatLng(38.40 + meters / metersPerDegree, 27.10)
    private val stops = LineStops(
        LineRoute(
            "233", Direction.RETURN,
            shape = (0..24).map { at(it * 100.0) },
            stops = listOf("Konak", "Marangoz", "Selvi", "İnkılap", "Esbaş").mapIndexed { i, name -> Stop(TransitMode.BUS, "$i", name, at(i * 600.0)) },
        ),
    )
    private val now = Instant.parse("2026-12-28T15:09:00Z")
    private fun bus(id: Int, meters: Double) = LiveBus(id, "233", Direction.RETURN, at(meters))
    private fun assertClose(expected: Instant, actual: Instant?) =
        assertTrue(Duration.between(expected, assertNotNull(actual)).abs() <= Duration.ofSeconds(3), "expected about $expected, got $actual")

    @Test
    fun `between two stops gives the time it passed one and reaches the next`() {
        val progress = assertNotNull(LineProgressTracker(stops).progress(listOf(bus(1, 1500.0)), target = null, now))
        assertEquals(2, progress.lastStop)
        assertClose(now.minusSeconds(60), progress.passedAt)
        assertClose(now.plusSeconds(60), progress.arrivals.first())
        assertClose(now.plusSeconds(180), progress.arrivalAt(4))
        assertEquals(2, progress.arrivals.size)
    }

    @Test
    fun `shows the next bus to the chosen stop, not one already past it`() {
        val buses = listOf(bus(1, 2000.0), bus(2, 700.0), bus(3, 100.0))
        assertEquals(2, LineProgressTracker(stops).progress(buses, target = 3, now)?.busId)
        assertEquals(1, LineProgressTracker(stops).progress(buses, target = null, now)?.busId)
        assertNull(LineProgressTracker(stops).progress(listOf(bus(1, 2000.0)), target = 3, now))
    }

    @Test
    fun `a bus standing in traffic keeps the time it passed the stop`() {
        val tracker = LineProgressTracker(stops)
        val first = assertNotNull(tracker.progress(listOf(bus(1, 1500.0)), null, now))
        val later = assertNotNull(tracker.progress(listOf(bus(1, 1500.0)), null, now.plusSeconds(240)))
        assertEquals(first.passedAt, later.passedAt)
        assertClose(now.plusSeconds(300), later.arrivals.first())
    }

    @Test
    fun `seen on both sides of a stop, it passed in between`() {
        val tracker = LineProgressTracker(stops)
        tracker.progress(listOf(bus(1, 1700.0)), null, now)
        val progress = assertNotNull(tracker.progress(listOf(bus(1, 1900.0)), null, now.plusSeconds(60)))
        assertEquals(3, progress.lastStop)
        assertClose(now.plusSeconds(30), progress.passedAt)
    }

    @Test
    fun `pulling in at the chosen stop is arriving there`() {
        val progress = assertNotNull(LineProgressTracker(stops).progress(listOf(bus(1, 1810.0)), target = 3, now))
        assertEquals(2, progress.lastStop)
        assertClose(now, progress.arrivalAt(3))
    }

    @Test
    fun `waiting at the first stop and no buses at all`() {
        assertEquals(0, LineProgressTracker(stops).progress(listOf(bus(1, 0.0)), null, now)?.lastStop)
        assertNull(LineProgressTracker(stops).progress(emptyList(), null, now))
    }
}
