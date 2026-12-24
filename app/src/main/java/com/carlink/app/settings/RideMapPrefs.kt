package com.carlink.app.settings

import android.content.Context

/** MotoPlay: the Map's settings (Settings → Car → Map), read each time the map opens. */
object RideMapPrefs {
    private const val PREFS = "motoplay_ride_map"
    private const val KEY_THEME = "theme"
    private const val KEY_TRAFFIC = "traffic"
    private const val KEY_BIKE_START = "open_on_bike_start"

    /** Dark or light map: Auto follows MotoPlay's own theme. */
    enum class Theme { AUTO, DARK, LIGHT }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun theme(context: Context): Theme =
        prefs(context).getString(KEY_THEME, null)?.let { runCatching { Theme.valueOf(it) }.getOrNull() } ?: Theme.AUTO
    fun setTheme(context: Context, theme: Theme) = prefs(context).edit().putString(KEY_THEME, theme.name).apply()

    /** Live traffic colours on the roads; on by default. */
    fun traffic(context: Context): Boolean = prefs(context).getBoolean(KEY_TRAFFIC, true)
    fun setTraffic(context: Context, on: Boolean) = prefs(context).edit().putBoolean(KEY_TRAFFIC, on).apply()

    /** Open the map when the bike starts and no phone has connected ([BikeLink]); on by default. */
    fun openOnBikeStart(context: Context): Boolean = prefs(context).getBoolean(KEY_BIKE_START, true)
    fun setOpenOnBikeStart(context: Context, on: Boolean) = prefs(context).edit().putBoolean(KEY_BIKE_START, on).apply()
}
