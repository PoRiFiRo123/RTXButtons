package com.carlink.app.ui.rides

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Looper
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.carlink.app.settings.RideMapPrefs
import com.carlink.app.ui.theme.CarLinkTokens

/** What the ride map draws for a rider or a place. */
enum class PinKind { RIDER, ME, MEET, DEST, STOP }

data class MapPin(
    val id: String, val lat: Double, val lng: Double, val label: String,
    val sub: String? = null, val color: Color, val dim: Boolean = false, val kind: PinKind = PinKind.RIDER,
)

data class MapLine(val points: List<Pair<Double, Double>>, val color: Color, val width: Float = 8f)

/** What a map can do for [RideMapCamera]; each map brings its own. */
internal interface MapMover {
    /** [zoom] is Google's scale: 16 is a few streets. */
    fun center(lat: Double, lng: Double, zoom: Double?)
    /** South-west and north-east corners. */
    fun fit(south: Double, west: Double, north: Double, east: Double)
    fun centre(): Pair<Double, Double>?
}

/** Moves the camera of a [RidersMap] from outside (Follow me, Fit all); early calls wait for the map. */
class RideMapCamera {
    internal var map: MapMover? = null
        set(value) { field = value; if (value != null) { waiting?.invoke(value); waiting = null } }
    private var waiting: ((MapMover) -> Unit)? = null

    private fun whenReady(move: (MapMover) -> Unit) {
        val ready = map
        if (ready != null) move(ready) else waiting = move
    }

    fun center(lat: Double, lng: Double, zoom: Double? = null) = whenReady { it.center(lat, lng, zoom) }

    fun fit(points: List<Pair<Double, Double>>) {
        if (points.isEmpty()) return
        if (points.size == 1) { center(points[0].first, points[0].second, 15.0); return }
        // About 250 m around every point, so riders standing together don't zoom in to one house.
        whenReady { map ->
            map.fit(points.minOf { it.first } - 0.0025, points.minOf { it.second } - 0.0025,
                points.maxOf { it.first } + 0.0025, points.maxOf { it.second } + 0.0025)
        }
    }

    /** The map's centre (the trip editor's place picker). */
    fun centre(): Pair<Double, Double>? = map?.centre()
}

/**
 * The map with MotoPlay's riders, places and tracks on it: the free map (OpenFreeMap) or Google Maps,
 * whichever Settings > Map says. One of them for the whole app, never both: Google's terms don't let
 * its map sit beside another. [insets] keeps the credits and the camera clear of panels over the map.
 */
@Composable
fun RidersMap(
    modifier: Modifier,
    pins: List<MapPin>,
    lines: List<MapLine> = emptyList(),
    dark: Boolean,
    camera: RideMapCamera,
    start: Pair<Double, Double>? = null,
    insets: PaddingValues = PaddingValues(0.dp),
    traffic: Boolean = false,
    onUserPan: () -> Unit = {},
    onTap: ((Double, Double) -> Unit)? = null,
    onLongPress: ((Double, Double) -> Unit)? = null,
) {
    // The gallery's test runtime has no graphics driver for a real map.
    if (Build.FINGERPRINT == "robolectric") { Box(modifier.background(CarLinkTokens.colors.fill)); return }
    val google = RideMapPrefs.google(LocalContext.current)
    if (google) GoogleRidersMap(modifier, pins, lines, dark, camera, start, insets, traffic, onUserPan, onTap, onLongPress)
    else FreeRidersMap(modifier, pins, lines, dark, camera, start, insets, onUserPan, onTap, onLongPress)
}

/** A rider: a disc with initials (and a ring), with name and speed under it; a place: a pin. */
internal fun pinBitmap(pin: MapPin, density: Float, dark: Boolean): Bitmap {
    val color = (if (pin.dim) Color(0xFF8E8E93) else pin.color).toArgb()
    val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 12f * density; typeface = Typeface.DEFAULT_BOLD }
    val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 11f * density }
    if (pin.kind == PinKind.RIDER || pin.kind == PinKind.ME) {
        val disc = 34f * density
        val label = pin.label.take(18)
        val sub = pin.sub
        val labelW = maxOf(text.measureText(label), sub?.let { small.measureText(it) } ?: 0f) + 16f * density
        val width = maxOf(disc + 8 * density, labelW).toInt()
        val labelH = (if (sub != null) 34f else 20f) * density
        val height = (disc + 8 * density + labelH).toInt()
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val cx = width / 2f
        val cy = disc / 2f + 2 * density
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = android.graphics.Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 3 * density }
        canvas.drawCircle(cx, cy, disc / 2, fill)
        canvas.drawCircle(cx, cy, disc / 2 - 1.5f * density, ring)
        val initials = pin.label.split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.first().uppercase() }.ifEmpty { "?" }
        val initialsPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 13f * density; typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER
            this.color = if (androidx.core.graphics.ColorUtils.calculateLuminance(color) > 0.45) android.graphics.Color.BLACK else android.graphics.Color.WHITE
        }
        canvas.drawText(initials, cx, cy - (initialsPaint.descent() + initialsPaint.ascent()) / 2, initialsPaint)
        // The name tag.
        val top = disc + 6 * density
        val tagW = labelW
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = if (dark) 0xE61C1C1E.toInt() else 0xF2FFFFFF.toInt() }
        canvas.drawRoundRect(RectF(cx - tagW / 2, top, cx + tagW / 2, top + labelH), 8 * density, 8 * density, bg)
        text.color = if (dark) android.graphics.Color.WHITE else android.graphics.Color.BLACK
        text.textAlign = Paint.Align.CENTER
        canvas.drawText(label, cx, top + 14f * density, text)
        if (sub != null) {
            small.color = if (pin.dim) 0xFF8E8E93.toInt() else color
            small.textAlign = Paint.Align.CENTER
            canvas.drawText(sub, cx, top + 28f * density, small)
        }
        return bitmap
    }
    // A place pin with a letter: M (meet), F (finish), a number for stops.
    val size = (30 * density).toInt()
    val bitmap = Bitmap.createBitmap(size, (size * 1.3f).toInt(), Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val r = size / 2f
    val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
    val path = android.graphics.Path().apply {
        addCircle(r, r, r - 2 * density, android.graphics.Path.Direction.CW)
        moveTo(r - r * 0.45f, r + r * 0.7f); lineTo(r, size * 1.28f); lineTo(r + r * 0.45f, r + r * 0.7f); close()
    }
    canvas.drawPath(path, fill)
    canvas.drawCircle(r, r, r - 2 * density, Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = android.graphics.Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 2 * density })
    val glyph = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 13f * density; typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER; this.color = android.graphics.Color.WHITE
    }
    canvas.drawText(pin.label.take(2), r, r - (glyph.descent() + glyph.ascent()) / 2, glyph)
    return bitmap
}

/** This phone's position while the map is open (GPS, with permission); null until a fix. */
@SuppressLint("MissingPermission")
@Composable
fun rememberMyLocation(retry: Any? = Unit): State<Location?> {
    val context = LocalContext.current
    val state = remember { mutableStateOf<Location?>(null) }
    DisposableEffect(retry) {
        val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) { state.value = location }
            @Deprecated("Deprecated in Java")
            override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) = Unit
            override fun onProviderEnabled(provider: String) = Unit
            override fun onProviderDisabled(provider: String) = Unit
        }
        if (manager != null && granted) {
            state.value = runCatching { manager.getLastKnownLocation(LocationManager.GPS_PROVIDER) }.getOrNull()
                ?: runCatching { manager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER) }.getOrNull()
            runCatching { manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 2_000L, 3f, listener, Looper.getMainLooper()) }
            runCatching { manager.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 10_000L, 20f, listener, Looper.getMainLooper()) }
        }
        onDispose { manager?.removeUpdates(listener) }
    }
    return state
}

