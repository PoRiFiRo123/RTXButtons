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
import android.graphics.drawable.BitmapDrawable
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import android.view.MotionEvent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.tileprovider.tilesource.XYTileSource
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Overlay
import org.osmdroid.views.overlay.Polyline

/** What the ride map draws for a rider or a place. */
enum class PinKind { RIDER, ME, MEET, DEST, STOP }

data class MapPin(
    val id: String, val lat: Double, val lng: Double, val label: String,
    val sub: String? = null, val color: Color, val dim: Boolean = false, val kind: PinKind = PinKind.RIDER,
)

data class MapLine(val points: List<Pair<Double, Double>>, val color: Color, val width: Float = 8f)

/** Moves the camera of an [OsmMap] from outside (Follow me, Fit all). */
class RideMapCamera {
    internal var view: MapView? = null

    fun center(lat: Double, lng: Double, zoom: Double? = null) {
        val map = view ?: return
        if (zoom != null) map.controller.setZoom(zoom)
        map.controller.animateTo(GeoPoint(lat, lng))
    }

    fun fit(points: List<Pair<Double, Double>>) {
        val map = view ?: return
        if (points.isEmpty()) return
        if (points.size == 1) { center(points[0].first, points[0].second, 15.0); return }
        val box = BoundingBox.fromGeoPoints(points.map { GeoPoint(it.first, it.second) })
        map.post {
            runCatching { map.zoomToBoundingBox(box.increaseByScale(1.25f), true, (map.width * 0.12f).toInt().coerceAtLeast(48)) }
            if (map.zoomLevelDouble > 16.5) map.controller.setZoom(16.0)
        }
    }

    /** The map's centre (the trip editor's place picker). */
    fun centre(): Pair<Double, Double>? = view?.mapCenter?.let { it.latitude to it.longitude }
}

/**
 * The ride map on free OpenStreetMap data with CARTO's light or dark basemap (no key), drawn by
 * osmdroid. Tiles are cached on the phone; the attribution OpenStreetMap and CARTO ask for is
 * shown in the corner.
 */
@Composable
fun OsmMap(
    modifier: Modifier,
    pins: List<MapPin>,
    lines: List<MapLine> = emptyList(),
    dark: Boolean,
    camera: RideMapCamera,
    start: Pair<Double, Double>? = null,
    onUserPan: () -> Unit = {},
    onTap: ((Double, Double) -> Unit)? = null,
) {
    val context = LocalContext.current
    val density = context.resources.displayMetrics.density
    val onPan by rememberUpdatedState(onUserPan)
    val tap by rememberUpdatedState(onTap)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    Box(modifier) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                configureOsmdroid(ctx)
                MapView(ctx).apply {
                    setMultiTouchControls(true)
                    zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
                    isTilesScaledToDpi = true
                    minZoomLevel = 3.0
                    maxZoomLevel = 19.0
                    controller.setZoom(if (start != null) 14.0 else 5.0)
                    controller.setCenter(start?.let { GeoPoint(it.first, it.second) } ?: GeoPoint(20.5937, 78.9629))
                    camera.view = this
                }
            },
            update = { map ->
                map.setTileSource(if (dark) CartoDark else CartoLight)
                map.overlays.clear()
                map.overlays.add(object : Overlay() {
                    override fun onTouchEvent(event: MotionEvent, mapView: MapView): Boolean {
                        if (event.actionMasked == MotionEvent.ACTION_MOVE) onPan()
                        return false
                    }
                })
                map.overlays.add(MapEventsOverlay(object : MapEventsReceiver {
                    override fun singleTapConfirmedHelper(p: GeoPoint): Boolean {
                        val handler = tap ?: return false
                        handler(p.latitude, p.longitude)
                        return true
                    }
                    override fun longPressHelper(p: GeoPoint): Boolean = false
                }))
                lines.filter { it.points.size >= 2 }.forEach { line ->
                    map.overlays.add(Polyline(map).apply {
                        setPoints(line.points.map { GeoPoint(it.first, it.second) })
                        outlinePaint.color = line.color.toArgb()
                        outlinePaint.strokeWidth = line.width * density / 2
                        outlinePaint.strokeCap = Paint.Cap.ROUND
                        outlinePaint.isAntiAlias = true
                        infoWindow = null
                    })
                }
                // Places under riders; me on top.
                pins.sortedBy { if (it.kind == PinKind.ME) 2 else if (it.kind == PinKind.RIDER) 1 else 0 }.forEach { pin ->
                    map.overlays.add(Marker(map).apply {
                        position = GeoPoint(pin.lat, pin.lng)
                        icon = BitmapDrawable(map.resources, pinBitmap(pin, density, dark))
                        setAnchor(Marker.ANCHOR_CENTER, if (pin.kind == PinKind.RIDER || pin.kind == PinKind.ME) 0.30f else 0.82f)
                        infoWindow = null
                        title = pin.label
                        setOnMarkerClickListener { _, _ -> true }
                    })
                }
                map.invalidate()
            },
            onRelease = { map -> map.onDetach(); if (camera.view === map) camera.view = null },
        )
        Text("© OpenStreetMap · © CARTO", Modifier.align(Alignment.BottomStart).padding(6.dp),
            fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> camera.view?.onResume()
                Lifecycle.Event.ON_PAUSE -> camera.view?.onPause()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
}

private val CartoLight = XYTileSource("CartoLight", 0, 19, 256, ".png",
    arrayOf("https://a.basemaps.cartocdn.com/light_all/", "https://b.basemaps.cartocdn.com/light_all/",
        "https://c.basemaps.cartocdn.com/light_all/"), "© OpenStreetMap contributors © CARTO")

private val CartoDark = XYTileSource("CartoDark", 0, 19, 256, ".png",
    arrayOf("https://a.basemaps.cartocdn.com/dark_all/", "https://b.basemaps.cartocdn.com/dark_all/",
        "https://c.basemaps.cartocdn.com/dark_all/"), "© OpenStreetMap contributors © CARTO")

private var osmConfigured = false

private fun configureOsmdroid(context: Context) {
    if (osmConfigured) return
    osmConfigured = true
    val config = Configuration.getInstance()
    config.userAgentValue = "MotoPlay/${context.packageName}"
    config.osmdroidBasePath = java.io.File(context.cacheDir, "osmdroid")
    config.osmdroidTileCache = java.io.File(context.cacheDir, "osmdroid/tiles")
    config.tileFileSystemCacheMaxBytes = 200L * 1024 * 1024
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
fun rememberMyLocation(): State<Location?> {
    val context = LocalContext.current
    val state = remember { mutableStateOf<Location?>(null) }
    DisposableEffect(Unit) {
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

