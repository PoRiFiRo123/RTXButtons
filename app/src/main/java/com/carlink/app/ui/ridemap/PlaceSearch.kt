package com.carlink.app.ui.ridemap

import com.carlink.app.settings.RideMapPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Place search for the ride map: Mapbox's Search Box API (one forward request, places and
 * addresses near the rider). Same public token as the map; no extra SDK.
 */
internal object PlaceSearch {
    private const val ENDPOINT = "https://api.mapbox.com/search/searchbox/v1/forward"

    suspend fun search(query: String, nearLongitude: Double?, nearLatitude: Double?, token: String): Result<List<RideMapPrefs.Place>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val params = buildString {
                    append("q=").append(URLEncoder.encode(query, "UTF-8"))
                    append("&limit=8&language=en")
                    if (nearLongitude != null && nearLatitude != null) append("&proximity=$nearLongitude,$nearLatitude")
                    append("&access_token=").append(URLEncoder.encode(token, "UTF-8"))
                }
                val connection = URL("$ENDPOINT?$params").openConnection() as HttpURLConnection
                connection.connectTimeout = 8_000
                connection.readTimeout = 8_000
                try {
                    val code = connection.responseCode
                    check(code == 200) { "search returned HTTP $code" }
                    parse(connection.inputStream.bufferedReader().use { it.readText() })
                } finally {
                    connection.disconnect()
                }
            }
        }

    internal fun parse(json: String): List<RideMapPrefs.Place> {
        val features = JSONObject(json).optJSONArray("features") ?: return emptyList()
        return (0 until features.length()).mapNotNull { i ->
            val feature = features.getJSONObject(i)
            val properties = feature.optJSONObject("properties") ?: return@mapNotNull null
            val coordinates = properties.optJSONObject("coordinates")
            val geometry = feature.optJSONObject("geometry")?.optJSONArray("coordinates")
            val latitude = coordinates?.optDouble("latitude")?.takeUnless { it.isNaN() }
                ?: geometry?.optDouble(1)?.takeUnless { it.isNaN() } ?: return@mapNotNull null
            val longitude = coordinates?.optDouble("longitude")?.takeUnless { it.isNaN() }
                ?: geometry?.optDouble(0)?.takeUnless { it.isNaN() } ?: return@mapNotNull null
            val name = properties.optString("name").ifBlank { return@mapNotNull null }
            val address = properties.optString("full_address").ifBlank { properties.optString("place_formatted") }
                .takeIf { it.isNotBlank() && it != name }
            RideMapPrefs.Place(name, address, latitude, longitude)
        }
    }
}
