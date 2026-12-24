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
import android.os.Looper
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.carlink.app.BuildConfig
import com.carlink.app.R
import com.carlink.app.ui.theme.CarLinkTokens
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.GoogleMapOptions
import com.google.android.gms.maps.MapView
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.LatLngBounds
import com.google.android.gms.maps.model.MapColorScheme
import com.google.android.gms.maps.model.Marker
import com.google.android.gms.maps.model.MarkerOptions
import com.google.android.gms.maps.model.Polyline
import com.google.android.gms.maps.model.PolylineOptions
import com.google.android.gms.maps.model.RoundCap

/** What the ride map draws for a rider or a place. */
enum class PinKind { RIDER, ME, MEET, DEST, STOP }

data class MapPin(
    val id: String, val lat: Double, val lng: Double, val label: String,
    val sub: String? = null, val color: Color, val dim: Boolean = false, val kind: PinKind = PinKind.RIDER,
)

data class MapLine(val points: List<Pair<Double, Double>>, val color: Color, val width: Float = 8f)

/** Moves the camera of a [RidersMap] from outside (Follow me, Fit all); early calls wait for the map. */
class RideMapCamera {
    internal var map: GoogleMap? = null
        set(value) { field = value; if (value != null) { waiting?.invoke(value); waiting = null } }
    internal var density = 1f
    private var waiting: ((GoogleMap) -> Unit)? = null

    private fun whenReady(move: (GoogleMap) -> Unit) {
        val ready = map
        if (ready != null) move(ready) else waiting = move
    }

    fun center(lat: Double, lng: Double, zoom: Double? = null) = whenReady { map ->
        val target = LatLng(lat, lng)
        map.animateCamera(if (zoom != null) CameraUpdateFactory.newLatLngZoom(target, zoom.toFloat()) else CameraUpdateFactory.newLatLng(target))
    }

    fun fit(points: List<Pair<Double, Double>>) {
        if (points.isEmpty()) return
        if (points.size == 1) { center(points[0].first, points[0].second, 15.0); return }
        val bounds = LatLngBounds.builder().apply {
            points.forEach { (lat, lng) ->
                // About 250 m around every point, so riders standing together don't zoom in to one house.
                include(LatLng(lat - 0.0025, lng - 0.0025)); include(LatLng(lat + 0.0025, lng + 0.0025))
            }
        }.build()
        // Throws before the map has its size, or when the padding leaves no room: then just centre.
        whenReady { map ->
            runCatching { map.animateCamera(CameraUpdateFactory.newLatLngBounds(bounds, (36 * density).toInt())) }
                .onFailure { map.moveCamera(CameraUpdateFactory.newLatLngZoom(bounds.center, 11f)) }
        }
    }

    /** The map's centre (the trip editor's place picker). */
    fun centre(): Pair<Double, Double>? = map?.cameraPosition?.target?.let { it.latitude to it.longitude }
}

/** The markers and lines on the map, kept between updates so riders move instead of flickering. */
private class Drawn {
    val markers = HashMap<String, Pair<MapPin, Marker>>()
    val lines = ArrayList<Polyline>()
    var lineData: List<MapLine>? = null
    var dark: Boolean? = null
}

/**
 * Google Maps with MotoPlay's riders, places and tracks on it. The key comes from the build
 * (GOOGLE_MAPS_ANDROID_KEY); without one the space says so. [insets] keeps Google's logo and the
 * camera clear of panels lying over the map: Google's terms want the logo visible.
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
    if (!BuildConfig.GOOGLE_MAPS) { MapNotInBuild(modifier); return }
    val density = LocalContext.current.resources.displayMetrics.density
    val pan by rememberUpdatedState(onUserPan)
    val tap by rememberUpdatedState(onTap)
    val hold by rememberUpdatedState(onLongPress)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var map by remember { mutableStateOf<GoogleMap?>(null) }
    val drawn = remember { Drawn() }
    val view = remember { mutableStateOf<MapView?>(null) }
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            val target = start?.let { LatLng(it.first, it.second) } ?: LatLng(20.5937, 78.9629)
            val options = GoogleMapOptions().camera(CameraPosition.fromLatLngZoom(target, if (start != null) 14f else 4.5f))
                .mapToolbarEnabled(false).compassEnabled(false).zoomControlsEnabled(false)
                .rotateGesturesEnabled(false).tiltGesturesEnabled(false)
            MapView(ctx, options).apply {
                onCreate(null)
                getMapAsync { ready ->
                    ready.setOnMarkerClickListener { true }
                    ready.setOnCameraMoveStartedListener { reason ->
                        if (reason == GoogleMap.OnCameraMoveStartedListener.REASON_GESTURE) pan()
                    }
                    ready.setOnMapClickListener { tap?.invoke(it.latitude, it.longitude) }
                    ready.setOnMapLongClickListener { hold?.invoke(it.latitude, it.longitude) }
                    camera.density = density
                    camera.map = ready
                    map = ready
                }
                view.value = this
            }
        },
        update = {
            val ready = map ?: return@AndroidView
            ready.setPadding((insets.calculateLeftPadding(LayoutDirection.Ltr).value * density).toInt(),
                (insets.calculateTopPadding().value * density).toInt(),
                (insets.calculateRightPadding(LayoutDirection.Ltr).value * density).toInt(),
                (insets.calculateBottomPadding().value * density).toInt())
            if (ready.isTrafficEnabled != traffic) ready.isTrafficEnabled = traffic
            draw(ready, drawn, pins, lines, dark, density)
        },
    )
    DisposableEffect(lifecycle, view.value) {
        val mapView = view.value ?: return@DisposableEffect onDispose { }
        // Adding the observer replays the events up to the current state.
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) mapView.onPause()
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) mapView.onStop()
            mapView.onDestroy()
            camera.map = null
        }
    }
}

private fun draw(map: GoogleMap, drawn: Drawn, pins: List<MapPin>, lines: List<MapLine>, dark: Boolean, density: Float) {
    val restyle = drawn.dark != dark
    if (restyle) {
        drawn.dark = dark
        map.setMapColorScheme(if (dark) MapColorScheme.DARK else MapColorScheme.LIGHT)
    }
    if (drawn.lineData != lines) {
        drawn.lineData = lines
        drawn.lines.forEach { it.remove() }
        drawn.lines.clear()
        lines.filter { it.points.size >= 2 }.forEach { line ->
            drawn.lines += map.addPolyline(PolylineOptions().addAll(line.points.map { LatLng(it.first, it.second) })
                .color(line.color.toArgb()).width(line.width * density / 2).startCap(RoundCap()).endCap(RoundCap()))
        }
    }
    val ids = pins.mapTo(HashSet()) { it.id }
    drawn.markers.keys.filter { it !in ids }.forEach { drawn.markers.remove(it)?.second?.remove() }
    pins.forEach { pin ->
        val old = drawn.markers[pin.id]
        if (old != null) {
            old.second.position = LatLng(pin.lat, pin.lng)
            // Redraw the picture only when it would look different, not for every new position.
            if (restyle || old.first.copy(lat = pin.lat, lng = pin.lng) != pin) {
                old.second.setIcon(BitmapDescriptorFactory.fromBitmap(pinBitmap(pin, density, dark)))
            }
            drawn.markers[pin.id] = pin to old.second
        } else {
            val person = pin.kind == PinKind.RIDER || pin.kind == PinKind.ME
            map.addMarker(MarkerOptions().position(LatLng(pin.lat, pin.lng))
                .icon(BitmapDescriptorFactory.fromBitmap(pinBitmap(pin, density, dark)))
                .anchor(0.5f, if (person) 0.30f else 0.98f)
                .zIndex(when (pin.kind) { PinKind.ME -> 2f; PinKind.RIDER -> 1f; else -> 0f }))
                ?.let { drawn.markers[pin.id] = pin to it }
        }
    }
}

/** Where a map would be, in a build without a Google Maps key. */
@Composable
fun MapNotInBuild(modifier: Modifier) {
    Box(modifier.background(CarLinkTokens.colors.fill), contentAlignment = Alignment.Center) {
        Text(stringResource(R.string.carlink_map_no_key), Modifier.padding(24.dp).widthIn(max = 420.dp), textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** A rider: a disc with initials (and a ring), with name and speed under it; a place: a pin. */
private fun pinBitmap(pin: MapPin, density: Float, dark: Boolean): Bitmap {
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

