package com.carlink.app.rides

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * Hands navigation to the Google Maps app, in two-wheeler mode: its traffic, its voice, no key and
 * no cost. (Google's terms rule out building turn-by-turn on its map inside a personal app.)
 * Without the app the browser opens the same thing.
 */
object GoogleMapsApp {
    private const val PACKAGE = "com.google.android.apps.maps"
    /** Google Maps takes at most nine stops in a link. */
    private const val MAX_WAYPOINTS = 9

    /** A place in a link: its point when it has one, else its name; null when it has neither. */
    internal fun spot(place: Place): String? = if (place.hasPoint) "${place.lat},${place.lng}" else place.name.trim().ifEmpty { null }

    /** Turn-by-turn from here to [place], through [via] in order; null when the place has nothing to go by. */
    internal fun routeUrl(place: Place, via: List<Place> = emptyList(), encode: (String) -> String = Uri::encode): String? {
        val destination = spot(place) ?: return null
        val waypoints = via.mapNotNull(::spot).take(MAX_WAYPOINTS)
        return "https://www.google.com/maps/dir/?api=1&destination=${encode(destination)}&travelmode=two-wheeler&dir_action=navigate" +
            if (waypoints.isEmpty()) "" else "&waypoints=" + encode(waypoints.joinToString("|"))
    }

    fun navigate(context: Context, place: Place, via: List<Place> = emptyList()): Boolean =
        routeUrl(place, via)?.let { open(context, it) } ?: false

    /** On foot, back to the parked bike. */
    fun walk(context: Context, place: Place): Boolean =
        spot(place)?.let { open(context, "https://www.google.com/maps/dir/?api=1&destination=${Uri.encode(it)}&travelmode=walking") } ?: false

    /** Google Maps' own search results for [text]; the rider picks one and rides. */
    fun search(context: Context, text: String): Boolean =
        open(context, "https://www.google.com/maps/search/?api=1&query=" + Uri.encode(text.trim()))

    private fun open(context: Context, url: String): Boolean {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(Intent(intent).setPackage(PACKAGE)); true
        } catch (_: ActivityNotFoundException) {
            runCatching { context.startActivity(intent) }.isSuccess
        }
    }
}
