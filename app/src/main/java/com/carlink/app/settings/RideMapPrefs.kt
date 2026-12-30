package com.carlink.app.settings

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.carlink.app.BuildConfig

/** MotoPlay: the Map's settings (Settings → Car → Map), read each time the map opens. */
object RideMapPrefs {
    private const val PREFS = "motoplay_ride_map"
    private const val KEY_GOOGLE = "google"
    private const val KEY_THEME = "theme"
    private const val KEY_TRAFFIC = "traffic"
    private const val KEY_BIKE_START = "open_on_bike_start"

    /** Dark or light map: Auto follows MotoPlay's own theme. */
    enum class Theme { AUTO, DARK, LIGHT }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun theme(context: Context): Theme =
        prefs(context).getString(KEY_THEME, null)?.let { runCatching { Theme.valueOf(it) }.getOrNull() } ?: Theme.AUTO
    fun setTheme(context: Context, theme: Theme) = prefs(context).edit().putString(KEY_THEME, theme.name).apply()

    /** Google Maps instead of the free map; only when the build has its key. Compose state: open maps follow it. */
    private var googleOn by mutableStateOf<Boolean?>(null)
    val googleAvailable: Boolean get() = BuildConfig.GOOGLE_MAPS
    fun google(context: Context): Boolean = googleAvailable && (googleOn ?: prefs(context).getBoolean(KEY_GOOGLE, false))
    fun setGoogle(context: Context, on: Boolean) { prefs(context).edit().putBoolean(KEY_GOOGLE, on).apply(); googleOn = on }

    /** Live traffic colours on the roads (Google Maps only); on by default. */
    fun traffic(context: Context): Boolean = prefs(context).getBoolean(KEY_TRAFFIC, true)
    fun setTraffic(context: Context, on: Boolean) = prefs(context).edit().putBoolean(KEY_TRAFFIC, on).apply()

    /** Open the map when the bike starts and no phone has connected ([BikeLink]); on by default. */
    fun openOnBikeStart(context: Context): Boolean = prefs(context).getBoolean(KEY_BIKE_START, true)
    fun setOpenOnBikeStart(context: Context, on: Boolean) = prefs(context).edit().putBoolean(KEY_BIKE_START, on).apply()
}
