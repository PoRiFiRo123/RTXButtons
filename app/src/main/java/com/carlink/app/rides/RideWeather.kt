package com.carlink.app.rides

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * Rain along a trip at the time the riders get there, from Open-Meteo (no key; free for
 * non-commercial use; the screens credit it). Arrival times assume 45 km/h over the road.
 */
object RideWeather {
    private const val KMH = 45.0
    data class Spot(val name: String?, val lat: Double, val lng: Double, val at: Long)
    data class Forecast(val spot: Spot, val rainChance: Int, val rainMm: Double, val tempC: Double) {
        val wet get() = rainChance >= 50 || rainMm >= 0.5
    }

    /** The trip's places in order, plus a point halfway along any leg over 40 km. */
    fun spots(places: List<Place>, startsAt: Long): List<Spot> {
        val out = ArrayList<Spot>()
        var km = 0.0
        var last: Place? = null
        for (p in places.filter { it.hasPoint }) {
            val from = last
            if (from != null) {
                val leg = Geo.km(from.lat!!, from.lng!!, p.lat!!, p.lng!!) * 1.3
                if (leg > 40) out.add(Spot(null, (from.lat + p.lat) / 2, (from.lng + p.lng) / 2, startsAt + ((km + leg / 2) / KMH * 3_600_000).toLong()))
                km += leg
            }
            out.add(Spot(p.name, p.lat!!, p.lng!!, startsAt + (km / KMH * 3_600_000).toLong()))
            last = p
        }
        return out
    }

    internal fun url(spots: List<Spot>): String = "https://api.open-meteo.com/v1/forecast?latitude=" +
        spots.joinToString(",") { "%.3f".format(Locale.US, it.lat) } + "&longitude=" + spots.joinToString(",") { "%.3f".format(Locale.US, it.lng) } +
        "&hourly=precipitation_probability,precipitation,temperature_2m&timeformat=unixtime&timezone=GMT&forecast_days=16"

    /** Null when it is too far ahead (16 days) or there is no connection. */
    suspend fun forecast(spots: List<Spot>): List<Forecast>? = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        if (spots.isEmpty() || spots.last().at > now + 15 * 86_400_000L || spots.first().at < now - 86_400_000L) return@withContext null
        runCatching {
            val connection = URL(url(spots)).openConnection() as HttpURLConnection
            connection.connectTimeout = 10_000; connection.readTimeout = 15_000
            try { read(connection.inputStream.bufferedReader().use { it.readText() }, spots) } finally { connection.disconnect() }
        }.getOrNull()
    }

    internal fun read(text: String, spots: List<Spot>): List<Forecast> {
        val places = if (text.trimStart().startsWith("[")) JSONArray(text).objects() else listOf(JSONObject(text))
        return spots.zip(places).mapNotNull { (spot, json) ->
            val hourly = json.getJSONObject("hourly")
            val times = hourly.getJSONArray("time")
            val i = (0 until times.length()).lastOrNull { times.getLong(it) * 1000 <= spot.at } ?: return@mapNotNull null
            Forecast(spot, hourly.getJSONArray("precipitation_probability").optInt(i, 0),
                hourly.getJSONArray("precipitation").optDouble(i, 0.0).takeIf { !it.isNaN() } ?: 0.0,
                hourly.getJSONArray("temperature_2m").optDouble(i, 0.0).takeIf { !it.isNaN() } ?: 0.0)
        }
    }
}
