package com.carlink.app.settings

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * MotoPlay: the ride map's settings (Settings → Car → Ride map) and its recent destinations.
 * Plain values, read when the map opens and when they change; nothing here touches Mapbox, so
 * builds without the map keep the same settings.
 */
object RideMapPrefs {
    private const val PREFS = "motoplay_ride_map"
    private const val KEY_THEME = "theme"
    private const val KEY_MOTION = "motion"
    private const val KEY_VOICE = "voice"
    private const val KEY_BIKE_START = "open_on_bike_start"
    private const val KEY_RECENTS = "recents"
    private const val MAX_RECENTS = 6

    /** Dark or light map: Auto follows MotoPlay's own theme. */
    enum class Theme { AUTO, DARK, LIGHT }

    /** How much the map moves: Calm is a slow flowing route; Lively adds the destination pulse. */
    enum class Motion { OFF, CALM, LIVELY }

    /** A place the rider went to; shown under the search box. */
    data class Place(val name: String, val address: String?, val latitude: Double, val longitude: Double)

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun theme(context: Context): Theme =
        prefs(context).getString(KEY_THEME, null)?.let { runCatching { Theme.valueOf(it) }.getOrNull() } ?: Theme.AUTO
    fun setTheme(context: Context, theme: Theme) = prefs(context).edit().putString(KEY_THEME, theme.name).apply()

    fun motion(context: Context): Motion =
        prefs(context).getString(KEY_MOTION, null)?.let { runCatching { Motion.valueOf(it) }.getOrNull() } ?: Motion.CALM
    fun setMotion(context: Context, motion: Motion) = prefs(context).edit().putString(KEY_MOTION, motion.name).apply()

    /** Spoken turn instructions; on by default (the bike's helmet headset or the phone's speaker). */
    fun voice(context: Context): Boolean = prefs(context).getBoolean(KEY_VOICE, true)
    fun setVoice(context: Context, on: Boolean) = prefs(context).edit().putBoolean(KEY_VOICE, on).apply()

    /** Open the map when the bike starts and no phone has connected ([BikeLink]); on by default. */
    fun openOnBikeStart(context: Context): Boolean = prefs(context).getBoolean(KEY_BIKE_START, true)
    fun setOpenOnBikeStart(context: Context, on: Boolean) = prefs(context).edit().putBoolean(KEY_BIKE_START, on).apply()

    fun recents(context: Context): List<Place> = runCatching {
        val array = JSONArray(prefs(context).getString(KEY_RECENTS, "[]"))
        (0 until array.length()).map { i ->
            val o = array.getJSONObject(i)
            Place(o.getString("name"), o.optString("address").takeIf { it.isNotEmpty() }, o.getDouble("lat"), o.getDouble("lng"))
        }
    }.getOrDefault(emptyList())

    /** Puts [place] first, without a duplicate of the same spot, keeping the last [MAX_RECENTS]. */
    fun remember(context: Context, place: Place) {
        val list = listOf(place) + recents(context).filterNot { samePlace(it, place) }
        val array = JSONArray()
        list.take(MAX_RECENTS).forEach { p ->
            array.put(JSONObject().put("name", p.name).put("address", p.address ?: "").put("lat", p.latitude).put("lng", p.longitude))
        }
        prefs(context).edit().putString(KEY_RECENTS, array.toString()).apply()
    }

    fun clearRecents(context: Context) = prefs(context).edit().remove(KEY_RECENTS).apply()

    /** Same spot: within about 30 m. */
    internal fun samePlace(a: Place, b: Place) =
        kotlin.math.abs(a.latitude - b.latitude) < 0.0003 && kotlin.math.abs(a.longitude - b.longitude) < 0.0003
}
