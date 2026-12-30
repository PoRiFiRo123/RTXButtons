package com.carlink.app.ui.rides

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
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

private class GoogleMover(private val map: GoogleMap, private val density: Float) : MapMover {
    override fun center(lat: Double, lng: Double, zoom: Double?) {
        val target = LatLng(lat, lng)
        map.animateCamera(if (zoom != null) CameraUpdateFactory.newLatLngZoom(target, zoom.toFloat()) else CameraUpdateFactory.newLatLng(target))
    }

    override fun fit(south: Double, west: Double, north: Double, east: Double) {
        val bounds = LatLngBounds(LatLng(south, west), LatLng(north, east))
        // Throws before the map has its size, or when the padding leaves no room: then just centre.
        runCatching { map.animateCamera(CameraUpdateFactory.newLatLngBounds(bounds, (36 * density).toInt())) }
            .onFailure { map.moveCamera(CameraUpdateFactory.newLatLngZoom(bounds.center, 11f)) }
    }

    override fun centre() = map.cameraPosition.target.let { it.latitude to it.longitude }
}

/** The markers and lines on the map, kept between updates so riders move instead of flickering. */
private class Drawn {
    val markers = HashMap<String, Pair<MapPin, Marker>>()
    val lines = ArrayList<Polyline>()
    var lineData: List<MapLine>? = null
    var dark: Boolean? = null
}

/**
 * [RidersMap] on Google Maps. The key comes from the build (GOOGLE_MAPS_ANDROID_KEY). [insets] keeps
 * Google's logo clear of panels lying over the map: Google's terms want it visible.
 */
@Composable
internal fun GoogleRidersMap(
    modifier: Modifier, pins: List<MapPin>, lines: List<MapLine>, dark: Boolean, camera: RideMapCamera, start: Pair<Double, Double>?,
    insets: PaddingValues, traffic: Boolean, onUserPan: () -> Unit, onTap: ((Double, Double) -> Unit)?, onLongPress: ((Double, Double) -> Unit)?,
) {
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
                    camera.map = GoogleMover(ready, density)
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
    val made = view.value // read here, not in the effect: see FreeRidersMap
    DisposableEffect(lifecycle, made) {
        val mapView = made ?: return@DisposableEffect onDispose { }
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
