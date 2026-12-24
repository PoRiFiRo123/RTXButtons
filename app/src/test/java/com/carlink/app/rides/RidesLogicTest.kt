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

    @Test fun polylineMatchesGooglesExampleAndReadsBack() {
        val points = listOf(38.5 to -120.2, 40.7 to -120.95, 43.252 to -126.453)
        assertEquals("_p~iF~ps|U_ulLnnqC_mqNvxq`@", Polyline.encode(points))
        assertEquals(points, Polyline.decode(Polyline.encode(points)))
        assertEquals(listOf(1, 4, 7, 10), Polyline.thin((1..10).toList(), 4))
    }

    @Test fun costsSettleToThePaisa() {
        val list = listOf(Expense("1", "t", "a", "Fuel", 100_00, listOf("a", "b", "c")), Expense("2", "t", "b", "Tea", 30_00, listOf("b", "c")))
        val balances = Costs.balances(list)
        assertEquals(0L, balances.values.sum())
        // a paid 100 and owes 33.34; b paid 30 and owes 33.33 + 15; c owes 33.33 + 15.
        assertEquals(mapOf("a" to 6666L, "b" to -1833L, "c" to -4833L), balances)
        assertEquals(listOf(Costs.Payment("c", "a", 4833), Costs.Payment("b", "a", 1833)), Costs.settle(list))
        assertTrue(Costs.settle(listOf(Expense("1", "t", "a", "x", 500, listOf("a")))).isEmpty())
        assertEquals("upi://pay?pa=a@b&pn=Asha&am=48.05&cu=INR&tn=Trip", Costs.upiLink("a@b", "Asha", 4805, "Trip") { it })
    }

    @Test fun mileageGoesFromFullTankToFullTank() {
        val fills = listOf(BikeMath.Fill(1, 1000.0, 10.0, true), BikeMath.Fill(2, 1200.0, 4.0, false), BikeMath.Fill(3, 1400.0, 6.0, true))
        assertEquals(40.0, BikeMath.mileage(fills)!!, 0.001)
        assertNull(BikeMath.mileage(fills.take(2)))
        assertEquals(0, BikeMath.fuelStops(300.0, 10.0, 40.0))
        assertEquals(1, BikeMath.fuelStops(400.0, 10.0, 40.0))
    }

    @Test fun aheadLooksAtTheHeading() {
        val north = Geo.bearing(13.0, 77.6, 13.1, 77.6)
        assertEquals(0.0, north, 0.01)
        assertTrue(Geo.ahead(350f, north))
        assertTrue(!Geo.ahead(180f, north))
        assertTrue(Geo.ahead(null, north))
    }

    @Test fun tripChecksRunFromHalfAnHourBeforeToTwoHoursAfter() {
        val at = 10_000_000_000L
        val minute = 60_000L
        assertEquals(at - 30 * minute, Reminders.nextCheck(listOf(at), at - 60 * minute))
        assertEquals(at, Reminders.nextCheck(listOf(at), at - 5 * minute))
        assertEquals(at + 15 * minute, Reminders.nextCheck(listOf(at), at + 5 * minute))
        assertNull(Reminders.nextCheck(listOf(at), at + 121 * minute))
    }

    @Test fun rainStopsFollowTheRideTime() {
        val spots = RideWeather.spots(listOf(Place("A", 13.0, 77.6), Place("no point", null, null), Place("B", 14.0, 77.6)), 0L)
        assertEquals(listOf("A", null, "B"), spots.map { it.name })
        assertTrue("arrives after ${spots.last().at}", spots.last().at in 11_000_000L..12_000_000L)
        assertTrue(RideWeather.url(spots).contains("latitude=13.000,13.500,14.000&longitude=77.600,77.600,77.600"))
    }
}
