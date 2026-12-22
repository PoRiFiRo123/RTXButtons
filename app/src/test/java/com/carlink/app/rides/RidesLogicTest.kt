package com.carlink.app.rides

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RidesLogicTest {
    @Test fun parsesPostgrestTimestamps() {
        val utc = 1_766_400_000_000L // 2025-12-22T10:40:00Z
        assertEquals(utc, Time.parse("2025-12-22T10:40:00+00:00"))
        assertEquals(utc, Time.parse("2025-12-22T10:40:00Z"))
        assertEquals(utc + 123, Time.parse("2025-12-22T10:40:00.123456+00:00"))
        assertEquals(utc, Time.parse("2025-12-22T16:10:00+05:30"))
        assertEquals(utc, Time.parse("2025-12-22 10:40:00+00"))
        assertNull(Time.parse(null))
        assertNull(Time.parse("not a time"))
    }

    @Test fun formatsAndReadsBack() {
        val now = 1_766_400_123_456L
        assertEquals(now, Time.parse(Time.format(now)))
    }

    @Test fun distanceBetweenBengaluruAndNandiHills() {
        val km = Geo.km(12.9716, 77.5946, 13.3702, 77.6835)
        assertTrue("was $km", km in 44.0..46.0)
    }

    private fun rider(id: String, lat: Double, lng: Double, age: Long = 0) = RiderPosition(
        id, "g", id, lat, lng, 10f, null, "t", null, System.currentTimeMillis() - age * 1000)

    @Test fun findsTheRiderWhoFellBehind() {
        val group = listOf(rider("a", 13.0, 77.6), rider("b", 13.001, 77.601), rider("c", 13.05, 77.6))
        assertEquals(listOf("c"), Geo.fellBehind(group).map { it.userId })
    }

    @Test fun nobodyIsBehindWhenTogetherOrAlone() {
        assertTrue(Geo.fellBehind(listOf(rider("a", 13.0, 77.6), rider("b", 13.001, 77.601))).isEmpty())
        assertTrue(Geo.fellBehind(listOf(rider("a", 13.0, 77.6))).isEmpty())
        // Two riders far apart: no group to fall behind from.
        assertTrue(Geo.fellBehind(listOf(rider("a", 13.0, 77.6), rider("b", 13.1, 77.6))).isEmpty())
    }

    @Test fun staleRidersAreIgnored() {
        val group = listOf(rider("a", 13.0, 77.6), rider("b", 13.001, 77.601), rider("c", 13.05, 77.6, age = 600))
        assertTrue(Geo.fellBehind(group).isEmpty())
        assertTrue(group[2].stale())
    }
}
