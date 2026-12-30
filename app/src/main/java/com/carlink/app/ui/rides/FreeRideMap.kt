package com.carlink.app.ui.rides

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.carlink.app.R
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.BackgroundLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

private const val LINES = "motoplay-lines"
private const val PLACES = "motoplay-places"
private const val PEOPLE = "motoplay-people"
/** MapLibre counts zoom one lower than Google for the same view (512-pixel tiles). */
private const val ZOOM_SHIFT = 1.0

private class FreeMover(private val map: MapLibreMap, private val density: Float) : MapMover {
    override fun center(lat: Double, lng: Double, zoom: Double?) {
        val target = LatLng(lat, lng)
        map.animateCamera(if (zoom != null) CameraUpdateFactory.newLatLngZoom(target, zoom - ZOOM_SHIFT) else CameraUpdateFactory.newLatLng(target))
    }

    override fun fit(south: Double, west: Double, north: Double, east: Double) {
        runCatching {
            val bounds = LatLngBounds.Builder().include(LatLng(south, west)).include(LatLng(north, east)).build()
            map.animateCamera(CameraUpdateFactory.newLatLngBounds(bounds, (36 * density).toInt()))
        }.onFailure { map.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng((south + north) / 2, (west + east) / 2), 10.0)) }
    }

    override fun centre() = map.cameraPosition.target?.let { it.latitude to it.longitude }
}

/**
 * [RidersMap] on the free map: OpenStreetMap data drawn by MapLibre from OpenFreeMap's servers. No key,
 * account or limit, and no uptime promise. Parts already seen stay in MapLibre's cache without signal.
 */
@Composable
internal fun FreeRidersMap(
    modifier: Modifier, pins: List<MapPin>, lines: List<MapLine>, dark: Boolean, camera: RideMapCamera, start: Pair<Double, Double>?,
    insets: PaddingValues, onUserPan: () -> Unit, onTap: ((Double, Double) -> Unit)?, onLongPress: ((Double, Double) -> Unit)?,
) {
    val density = LocalContext.current.resources.displayMetrics.density
    val pan by rememberUpdatedState(onUserPan)
    val tap by rememberUpdatedState(onTap)
    val hold by rememberUpdatedState(onLongPress)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    val images = remember { HashSet<String>() }
    val view = remember { mutableStateOf<MapView?>(null) }

    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }

    LaunchedEffect(map, dark, attempt) {
        val ready = map ?: return@LaunchedEffect
        style = null
        failed = false
        ready.setStyle(Style.Builder().fromUri("https://tiles.openfreemap.org/styles/" + if (dark) "dark" else "liberty")) { loaded ->
            failed = false
            images.clear()
            if (dark) brighten(loaded)
            addLayers(loaded)
            style = loaded
        }
    }

    Box(modifier) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                MapLibre.getInstance(ctx)
                val target = start?.let { LatLng(it.first, it.second) } ?: LatLng(20.5937, 78.9629)
                // A texture, so rounded corners clip it. Our own credit line replaces the logo and the (i).
                val options = MapLibreMapOptions.createFromAttributes(ctx).textureMode(true).compassEnabled(false)
                    .logoEnabled(false).attributionEnabled(false)
                    // Until the first frame: the map's own background, not MapLibre's cream.
                    .foregroundLoadColor(if (dark) 0xFF1C1C1E.toInt() else 0xFFF8F4F0.toInt())
                    .camera(CameraPosition.Builder().target(target).zoom(if (start != null) 13.0 else 3.5).build())
                MapView(ctx, options).apply {
                    onCreate(null)
                    // The style could not be fetched (no signal the first time); lost tiles don't come here.
                    addOnDidFailLoadingMapListener { failed = true }
                    getMapAsync { ready ->
                        ready.uiSettings.isRotateGesturesEnabled = false
                        ready.uiSettings.isTiltGesturesEnabled = false
                        ready.addOnCameraMoveStartedListener { reason ->
                            if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) pan()
                        }
                        ready.addOnMapClickListener { tap?.invoke(it.latitude, it.longitude); true }
                        ready.addOnMapLongClickListener { hold?.invoke(it.latitude, it.longitude); true }
                        camera.map = FreeMover(ready, density)
                        map = ready
                    }
                    view.value = this
                }
            },
            update = {
                val ready = map ?: return@AndroidView
                @Suppress("DEPRECATION")
                ready.setPadding((insets.calculateLeftPadding(LayoutDirection.Ltr).value * density).toInt(),
                    (insets.calculateTopPadding().value * density).toInt(),
                    (insets.calculateRightPadding(LayoutDirection.Ltr).value * density).toInt(),
                    (insets.calculateBottomPadding().value * density).toInt())
                style?.let { draw(it, images, pins, lines, dark, density) }
            },
        )
        if (failed && style == null) {
            Text(stringResource(R.string.carlink_map_failed), Modifier.align(Alignment.Center).padding(24.dp).clip(RoundedCornerShape(16.dp))
                .background(if (dark) Color(0xFF1C1C1E) else Color.White).clickable { attempt++ }.padding(horizontal = 18.dp, vertical = 14.dp),
                fontSize = 15.sp, lineHeight = 20.sp, textAlign = TextAlign.Center, color = if (dark) Color.White else Color.Black)
        }
        val links = LocalUriHandler.current
        Text(stringResource(R.string.carlink_map_credit), Modifier.align(Alignment.BottomStart)
            .padding(start = 8.dp, bottom = insets.calculateBottomPadding() + 6.dp).clip(RoundedCornerShape(6.dp))
            .background(if (dark) Color(0xB3000000) else Color(0xCCFFFFFF))
            .clickable { runCatching { links.openUri("https://www.openstreetmap.org/copyright") } }.padding(horizontal = 6.dp, vertical = 2.dp),
            fontSize = 11.sp, lineHeight = 14.sp, maxLines = 1, color = if (dark) Color(0xFFD1D1D6) else Color(0xFF3A3A3C))
    }

    // Read here, not in the effect: the first effect runs after the factory has filled it, and the
    // recomposition that follows would then dispose (destroy) a map that has only just been made.
    val made = view.value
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
            camera.map = null
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) mapView.onPause()
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) mapView.onStop()
            mapView.onDestroy()
        }
    }
}

/**
 * OpenFreeMap's dark style is near black on black: unreadable on a handlebar. Same map, lighter roads and
 * names. The iPhone's copy is FreeMapView.swift; ids it doesn't know keep the style's own colours.
 */
private fun brighten(style: Style) = style.layers.forEach { layer ->
    val id = layer.id
    when (layer) {
        is BackgroundLayer -> layer.setProperties(PropertyFactory.backgroundColor("#1C1C1E"))
        is FillLayer -> when {
            id == "water" -> "#17293B"
            id == "building" -> "#28282B"
            id == "landcover_wood" || id == "landuse_park" -> "#1E2A21"
            id == "road_area_pier" -> "#1C1C1E"
            id.startsWith("land") -> "#202022"
            else -> null
        }?.let { layer.setProperties(PropertyFactory.fillColor(it)) }
        is LineLayer -> when {
            id == "waterway" -> "#17293B"
            id.endsWith("_casing") -> "#2A2A2D"
            id.startsWith("highway_motorway") -> "#8A6D3B"
            id.startsWith("highway_major") -> "#606066"
            id == "highway_minor" -> "#434347"
            id == "highway_path" -> "#38383B"
            else -> null
        }?.let { layer.setProperties(PropertyFactory.lineColor(it)) }
        is SymbolLayer -> when {
            id == "water_name" -> "#7FA6C9"
            id.startsWith("highway_name") -> "#C7C7CC"
            id.startsWith("place_") -> "#E5E5EA"
            else -> null
        }?.let { layer.setProperties(PropertyFactory.textColor(it), PropertyFactory.textHaloColor("#1C1C1E"), PropertyFactory.textHaloWidth(1.2f)) }
        else -> Unit
    }
}

/** Tracks under places under riders. A new style starts empty, so this runs for each. */
private fun addLayers(style: Style) {
    listOf(LINES, PLACES, PEOPLE).forEach { style.addSource(GeoJsonSource(it)) }
    style.addLayer(LineLayer(LINES, LINES).withProperties(
        PropertyFactory.lineColor(Expression.toColor(Expression.get("color"))), PropertyFactory.lineWidth(Expression.get("width")),
        PropertyFactory.lineCap(Property.LINE_CAP_ROUND), PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)))
    fun symbols(id: String, anchor: String, down: Float) = SymbolLayer(id, id).withProperties(
        PropertyFactory.iconImage(Expression.get("image")), PropertyFactory.iconAnchor(anchor), PropertyFactory.iconOffset(arrayOf(0f, down)),
        PropertyFactory.iconAllowOverlap(true), PropertyFactory.iconIgnorePlacement(true),
        PropertyFactory.symbolSortKey(Expression.get("order")))
    style.addLayer(symbols(PLACES, Property.ICON_ANCHOR_BOTTOM, 0f))
    // The disc's middle, 19 dp from the picture's top, is where the rider is.
    style.addLayer(symbols(PEOPLE, Property.ICON_ANCHOR_TOP, -19f))
}

private fun draw(style: Style, images: MutableSet<String>, pins: List<MapPin>, lines: List<MapLine>, dark: Boolean, density: Float) {
    (style.getSource(LINES) as? GeoJsonSource)?.setGeoJson(FeatureCollection.fromFeatures(lines.filter { it.points.size >= 2 }.map { line ->
        Feature.fromGeometry(LineString.fromLngLats(line.points.map { Point.fromLngLat(it.second, it.first) })).apply {
            addStringProperty("color", "#%06X".format(line.color.toArgb() and 0xFFFFFF))
            addNumberProperty("width", line.width / 2)
        }
    }))
    // A picture per look, not per position: a moving rider keeps theirs until the speed shown changes.
    val used = HashSet<String>()
    fun features(list: List<MapPin>) = FeatureCollection.fromFeatures(list.map { pin ->
        val look = pin.copy(lat = 0.0, lng = 0.0)
        val name = "$look$dark"
        used += name
        if (images.add(name)) style.addImage(name, pinBitmap(pin, density, dark).also { it.density = (160 * density).toInt() })
        Feature.fromGeometry(Point.fromLngLat(pin.lng, pin.lat)).apply {
            addStringProperty("image", name)
            addNumberProperty("order", if (pin.kind == PinKind.ME) 1 else 0)
        }
    })
    val (people, places) = pins.partition { it.kind == PinKind.RIDER || it.kind == PinKind.ME }
    (style.getSource(PLACES) as? GeoJsonSource)?.setGeoJson(features(places))
    (style.getSource(PEOPLE) as? GeoJsonSource)?.setGeoJson(features(people))
    images.filter { it !in used }.forEach { style.removeImage(it); images.remove(it) }
}
