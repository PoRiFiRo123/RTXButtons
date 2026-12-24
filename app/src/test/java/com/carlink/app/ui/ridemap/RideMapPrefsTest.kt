package com.carlink.app.ui.ridemap

import android.app.Application
import com.carlink.app.rides.GoogleMapsApp
import com.carlink.app.rides.Place
import com.carlink.app.settings.RideMapPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** MotoPlay's Map: its settings and the links that open the Google Maps app. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], application = Application::class)
class RideMapPrefsTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()

    @Test fun settings() {
        assertEquals(RideMapPrefs.Theme.AUTO, RideMapPrefs.theme(app))
        assertTrue(RideMapPrefs.traffic(app))
        assertTrue(RideMapPrefs.openOnBikeStart(app))
        RideMapPrefs.setTraffic(app, false)
        assertFalse(RideMapPrefs.traffic(app))
    }

    @Test fun navigatesToAPointAsATwoWheeler() {
        assertEquals("https://www.google.com/maps/dir/?api=1&destination=13.3702%2C77.6835&travelmode=two-wheeler&dir_action=navigate",
            GoogleMapsApp.routeUrl(Place("Nandi Hills", 13.3702, 77.6835)))
    }

    @Test fun keepsTheStopsInOrderAndFallsBackToNames() {
        val url = GoogleMapsApp.routeUrl(Place("Nandi Hills", null, null),
            listOf(Place("Hebbal", 13.0358, 77.597), Place("", null, null), Place("Tea stop", null, null)))
        assertEquals("https://www.google.com/maps/dir/?api=1&destination=Nandi%20Hills&travelmode=two-wheeler&dir_action=navigate" +
            "&waypoints=13.0358%2C77.597%7CTea%20stop", url)
    }

    @Test fun aPlaceWithNeitherPointNorNameHasNoLink() {
        assertNull(GoogleMapsApp.routeUrl(Place(" ", null, null)))
    }
}
