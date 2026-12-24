package com.carlink.app.rides

import android.content.Context
import java.io.File
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

/** MotoPlay's riding settings (Settings → Car → Ride). All apply at once. */
object RidePrefs {
    private const val PREFS = "motoplay_ride"
    /** Present while a trip is shared and the shortcuts are on; the engines' RTX knob code checks it in any process. */
    private const val CHORD_MARKER = "rtx_ride_chords"

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun get(context: Context, key: String, default: Boolean) = prefs(context).getBoolean(key, default)
    private fun set(context: Context, key: String, on: Boolean) = prefs(context).edit().putBoolean(key, on).apply()

    fun spoken(context: Context) = get(context, "spoken", true)
    fun setSpoken(context: Context, on: Boolean) = set(context, "spoken", on)

    fun record(context: Context) = get(context, "record", true)
    fun setRecord(context: Context, on: Boolean) = set(context, "record", on)

    fun strip(context: Context) = get(context, "strip", true)
    fun setStrip(context: Context, on: Boolean) = set(context, "strip", on)

    fun sunlight(context: Context) = get(context, "sunlight", false)
    fun setSunlight(context: Context, on: Boolean) = set(context, "sunlight", on)

    /** Compose state, so MotoPlay's screens grow the moment it is switched on. */
    private var gloveOn by androidx.compose.runtime.mutableStateOf<Boolean?>(null)
    fun glove(context: Context) = gloveOn ?: get(context, "glove", false)
    fun setGlove(context: Context, on: Boolean) { set(context, "glove", on); gloveOn = on }

    fun buttons(context: Context) = get(context, "buttons", true)
    fun setButtons(context: Context, on: Boolean) {
        set(context, "buttons", on)
        updateChords(context)
    }

    /** The handlebar shortcuts work only while this phone rides in a live trip, so they never surprise anyone else. */
    fun updateChords(context: Context) {
        val marker = File(context.filesDir, CHORD_MARKER)
        val on = buttons(context) && Rides.sharing.value?.tripId != null
        runCatching { if (on) marker.createNewFile() else marker.delete() }
    }
}
