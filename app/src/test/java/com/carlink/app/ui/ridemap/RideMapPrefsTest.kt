package com.carlink.app.ui.ridemap

import android.app.Application
import com.carlink.app.settings.RideMapPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** MotoPlay's ride map: its settings, recent places and the place-search parser. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], application = Application::class)
class RideMapPrefsTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()

    @Test fun defaults() {
        assertEquals(RideMapPrefs.Theme.AUTO, RideMapPrefs.theme(app))
        assertEquals(RideMapPrefs.Motion.CALM, RideMapPrefs.motion(app))
        assertTrue(RideMapPrefs.voice(app))
        assertTrue(RideMapPrefs.openOnBikeStart(app))
        assertTrue(RideMapPrefs.recents(app).isEmpty())
    }

    @Test fun recentsPutTheLatestFirstWithoutDuplicates() {
        val home = RideMapPrefs.Place("Home", "Jayanagar", 12.9300, 77.5800)
        val office = RideMapPrefs.Place("Office", null, 12.9716, 77.5946)
        RideMapPrefs.remember(app, home)
        RideMapPrefs.remember(app, office)
        // The same spot again (a few metres off) moves to the top instead of being added twice.
        RideMapPrefs.remember(app, home.copy(latitude = 12.93001))
        val recents = RideMapPrefs.recents(app)
        assertEquals(listOf("Home", "Office"), recents.map { it.name })
        assertNull(recents[1].address)
        repeat(10) { RideMapPrefs.remember(app, RideMapPrefs.Place("P$it", null, 13.0 + it * 0.01, 77.0)) }
        assertEquals(6, RideMapPrefs.recents(app).size)
        RideMapPrefs.clearRecents(app)
        assertTrue(RideMapPrefs.recents(app).isEmpty())
    }

    @Test fun parsesSearchBoxResults() {
        val json = """
            {"type":"FeatureCollection","features":[
              {"type":"Feature","geometry":{"type":"Point","coordinates":[77.6101,12.9352]},
               "properties":{"name":"Forum Mall","full_address":"Hosur Road, Koramangala, Bengaluru",
                 "coordinates":{"latitude":12.9352,"longitude":77.6101}}},
              {"type":"Feature","geometry":{"type":"Point","coordinates":[77.5946,12.9716]},
               "properties":{"name":"MG Road","place_formatted":"Bengaluru, Karnataka"}},
              {"type":"Feature","geometry":{"type":"Point","coordinates":[77.0,12.0]},"properties":{"name":""}}
            ]}
        """.trimIndent()
        val places = PlaceSearch.parse(json)
        assertEquals(2, places.size)
        assertEquals("Forum Mall", places[0].name)
        assertEquals("Hosur Road, Koramangala, Bengaluru", places[0].address)
        assertEquals(12.9352, places[0].latitude, 1e-6)
        // Without "coordinates" the point comes from the geometry (longitude first).
        assertEquals(77.5946, places[1].longitude, 1e-6)
        assertEquals("Bengaluru, Karnataka", places[1].address)
    }

    @Test fun turnArrows() {
        assertEquals(TurnKind.Arrive, turnKind("arrive", "right"))
        assertEquals(TurnKind.Angle(90.0), turnKind("turn", "right"))
        assertEquals(TurnKind.Angle(-40.0), turnKind("fork", "slight left"))
        assertEquals(TurnKind.Angle(0.0), turnKind("depart", null))
        // India keeps left: a U-turn swings right; on right-hand roads it swings left.
        assertEquals(TurnKind.UTurn(left = false), turnKind("turn", "uturn", "left"))
        assertEquals(TurnKind.UTurn(left = true), turnKind("turn", "uturn", "right"))
    }
}
