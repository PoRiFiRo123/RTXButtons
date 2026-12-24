package com.carlink.app.gallery

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.carlink.app.R
import com.carlink.app.rides.Group
import com.carlink.app.rides.Member
import com.carlink.app.rides.Place
import com.carlink.app.rides.Profile
import com.carlink.app.rides.Rides
import com.carlink.app.rides.RidesState
import com.carlink.app.rides.Role
import com.carlink.app.rides.Rsvp
import com.carlink.app.rides.Trip
import com.carlink.app.rides.TripStatus
import com.carlink.app.ui.home.HomeContent
import com.carlink.app.ui.premium.FloatingTabBar
import com.carlink.app.ui.premium.TabItem
import com.carlink.app.ui.rides.GroupPage
import com.carlink.app.ui.rides.RidesHome
import com.carlink.app.ui.rides.RidesNav
import com.carlink.app.ui.rides.TripPage
import com.carlink.app.rides.Expense
import com.carlink.app.rides.LogItem
import com.carlink.app.rides.RideWeather
import com.carlink.app.ui.rides.BikePage
import com.carlink.app.ui.rides.RainCard
import com.carlink.app.ui.rides.RidesPage
import org.json.JSONObject

/** MotoPlay Rides at car and phone size, with fake groups and trips (no map tiles: no network). */
private val ridesConfigs = setOf("car-landscape", "phone-portrait")

private const val DAY = 86_400_000L
private val now = 1_766_400_000_000L

private val previewRides = RidesState(
    configured = true, signedIn = true, loadedOnce = true,
    me = Profile("me", "Nishit Kirani", "TVS Apache RTX"),
    groups = listOf(
        Group("g1", "Sunday Riders", "Early rides out of Bengaluru", "moto", "K7PX2MQA", Role.OWNER, 6),
        Group("g2", "Office Commute", null, "route", "B3NW8RTE", Role.RIDER, 3),
    ),
    members = mapOf("g1" to listOf(
        Member("me", "Nishit Kirani", "TVS Apache RTX", Role.OWNER),
        Member("u2", "Asha Rao", "Royal Enfield Himalayan", Role.ADMIN),
        Member("u3", "Bala Krishnan", "KTM Duke 390", Role.RIDER),
        Member("u4", "Chetan S", null, Role.RIDER),
    )),
    trips = mapOf("g1" to listOf(
        Trip("t1", "g1", "Nandi Hills sunrise", "Fuel up the night before. Helmets with visors.", now + DAY,
            Place("Hebbal flyover", null, null), Place("Nandi Hills", null, null), listOf(Place("Devanahalli tea stop", null, null)),
            TripStatus.PLANNED, null, null, "me",
            mapOf("me" to Rsvp.GOING, "u2" to Rsvp.GOING, "u3" to Rsvp.MAYBE), leadId = "u2", sweepId = "u3"),
        Trip("t0", "g1", "Skandagiri night trail", null, now - 9 * DAY, null, null, emptyList(), TripStatus.DONE,
            now - 9 * DAY, now - 9 * DAY + 4 * 3_600_000L, "u2"),
    )),
)

private val previewCosts = listOf(
    Expense("e1", "t1", "u2", "Fuel for the car", 180_000, listOf("me", "u2", "u3")),
    Expense("e2", "t1", "me", "Breakfast", 64_050, listOf("me", "u2", "u3")),
)

/** Relative to the real clock: "due in 6 days" must read the same whenever the gallery runs. */
private fun previewLog(): List<LogItem> {
    val t = System.currentTimeMillis()
    fun item(id: String, kind: String, daysAgo: Int, data: String) = LogItem(id, kind, t - daysAgo * DAY, JSONObject(data))
    return listOf(
        item("b", "bike", 90, """{"name":"TVS Apache RTX","tank":12.5,"odo":4210}"""),
        item("p", "park", 0, """{"lat":12.97,"lng":77.59}"""),
        item("f1", "fuel", 2, """{"litres":9.6,"rupees":998.4,"odo":4820,"full":true}"""),
        item("f2", "fuel", 16, """{"litres":10.1,"rupees":1050,"odo":4470,"full":true}"""),
        item("s1", "service", 60, """{"title":"Chain lube","odo":4400,"everyKm":500}"""),
        item("q1", "paper", 170, """{"title":"PUC","expires":"${com.carlink.app.rides.Time.format(t + 6 * DAY - 3_600_000)}"}"""),
        item("r1", "ride", 1, """{"km":42.3,"min":68}"""),
    )
}

private val previewLive = previewRides.copy(trips = previewRides.trips.mapValues { (_, l) ->
    l.map { if (it.id == "t1") it.copy(status = TripStatus.LIVE, startedAt = now) else it } })

private val nav = RidesNav({}, {})

private fun rides(name: String, state: RidesState, content: @Composable () -> Unit) =
    GalleryEntry("rides", name, configs = ridesConfigs) { Rides.preview(state); content() }

internal fun ridesEntries(): List<GalleryEntry> = listOf(
    rides("signed-out", RidesState(configured = true)) { RidesHome(RidesState(configured = true), nav, 0.dp, null) {} },
    rides("home", previewRides) { RidesHome(previewRides, nav, 0.dp, null) {} },
    rides("group", previewRides) { GroupPage(previewRides, "g1", nav) },
    rides("trip", previewRides) { TripPage(previewRides, "t1", nav, previewCosts) },
    rides("costs", previewRides) {
        RidesPage("Nandi Hills sunrise", {}) {
            com.carlink.app.ui.rides.CostsSection(previewRides, previewRides.trip("t1")!!, previewRides.members["g1"]!!, previewCosts)
        }
    },
    rides("live", previewLive) { com.carlink.app.ui.rides.LiveMapPage(previewLive, "g1", "t1") {} },
    rides("bike", previewRides) { BikePage(previewRides, previewLog(), nav) },
    rides("rain", previewRides) {
        RidesPage("Nandi Hills sunrise", {}) {
            RainCard(listOf(RideWeather.Forecast(RideWeather.Spot("Devanahalli tea stop", 13.2, 77.7, now + DAY), 70, 1.2, 21.0),
                RideWeather.Forecast(RideWeather.Spot("Nandi Hills", 13.37, 77.68, now + DAY + 3_600_000), 55, 0.4, 18.0)))
        }
    },
    GalleryEntry("rides", "tab-bar-home", configs = ridesConfigs) {
        Rides.preview(RidesState())
        with(HomeFakes) {
            Box(Modifier.fillMaxSize().background(androidx.compose.material3.MaterialTheme.colorScheme.background)) {
                // As in CarLinkApp: tab roots leave room for the bar.
                Box(Modifier.fillMaxSize().padding(bottom = com.carlink.app.ui.premium.tabBarSpace())) {
                    HomeContent(ui(phones = listOf(iphone, pixel)), actions)
                }
                FloatingTabBar(listOf(TabItem("home", "Home", R.drawable.carlink_ic_home, R.drawable.carlink_ic_home_filled),
                    TabItem("rides", "Rides", R.drawable.carlink_ic_groups, R.drawable.carlink_ic_groups_filled),
                    TabItem("settings", "Settings", R.drawable.carlink_ic_settings, R.drawable.carlink_ic_settings_filled)),
                    "home", {}, Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp))
            }
        }
    },
)
