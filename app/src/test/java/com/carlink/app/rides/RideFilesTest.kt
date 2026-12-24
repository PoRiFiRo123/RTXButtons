package com.carlink.app.rides

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** What the phone keeps and reads as JSON (org.json is Android's, so on Robolectric). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], application = Application::class)
class RideFilesTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun waitingPointsSurviveAndLeaveOnlyWhenSent() {
        val file = File(temp.root, "queue.jsonl")
        val queue = OfflineTrack(file)
        val a = (1..3).map { OfflineTrack.Point("t1", 12.9 + it, 77.5, if (it == 2) null else 8.5f, 1000L * it) }
        val b = OfflineTrack.Point("t2", 1.0, 2.0, 3f, 9000)
        (a + b).forEach(queue::add)
        file.appendText("{half a line")
        val again = OfflineTrack(file)
        assertEquals(a, again.batch())
        assertEquals(a.take(2), again.batch(2))
        again.remove(a)
        assertEquals(listOf(b), OfflineTrack(file).batch())
        again.remove(listOf(b))
        assertTrue(!file.exists())
        assertTrue(OfflineTrack.body(a).toString().contains("1970-01-01T00:00:01.000Z"))
    }

    @Test fun readsOpenMeteoForManyPlacesOrOne() {
        val spot = RideWeather.Spot("A", 13.0, 77.6, 7_300_000L)
        val one = """{"hourly":{"time":[0,3600,7200,10800],"precipitation_probability":[0,10,80,null],"precipitation":[0,0,1.4,0],"temperature_2m":[20,21,19.6,18]}}"""
        val alone = RideWeather.read(one, listOf(spot)).single()
        assertEquals(80, alone.rainChance)
        assertTrue(alone.wet)
        assertEquals(2, RideWeather.read("[$one,$one]", listOf(spot, spot.copy(at = 0))).size)
        assertTrue(!RideWeather.read("[$one,$one]", listOf(spot, spot.copy(at = 0)))[1].wet)
    }

    @Test fun dueListCountsDaysAndKilometres() {
        val now = 1_766_400_000_000L
        fun item(id: String, kind: String, at: Long, json: String) = LogItem(id, kind, at, org.json.JSONObject(json))
        val list = listOf(
            item("b", "bike", now, """{"odo":5000}"""),
            item("s", "service", now, """{"title":"Oil","odo":2100,"everyKm":3000}"""),
            item("old", "service", now - 1000, """{"title":"oil","odo":1000,"everyKm":3000}"""),
            item("p", "paper", now, """{"title":"PUC","expires":"${Time.format(now + 5 * 86_400_000L)}"}"""),
            item("q", "paper", now, """{"title":"RC","expires":"${Time.format(now + 400 * 86_400_000L)}"}"""))
        assertEquals(listOf(Garage.Due("Oil", null, 100), Garage.Due("PUC", 5, null)), Garage.due(list, now).sortedBy { it.title })
    }
}
