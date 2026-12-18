package com.carlink.app.ui.ridemap

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.carlink.app.settings.RideMapPrefs
import com.mapbox.geojson.FeatureCollection
import com.mapbox.geojson.LineString
import com.mapbox.geojson.Point
import com.mapbox.maps.MapboxMap
import com.mapbox.maps.Style
import com.mapbox.maps.extension.style.expressions.generated.Expression
import com.mapbox.maps.extension.style.layers.addLayer
import com.mapbox.maps.extension.style.layers.addLayerBelow
import com.mapbox.maps.extension.style.layers.generated.CircleLayer
import com.mapbox.maps.extension.style.layers.generated.LineLayer
import com.mapbox.maps.extension.style.layers.generated.circleLayer
import com.mapbox.maps.extension.style.layers.generated.lineLayer
import com.mapbox.maps.extension.style.layers.getLayerAs
import com.mapbox.maps.extension.style.layers.properties.generated.CirclePitchAlignment
import com.mapbox.maps.extension.style.layers.properties.generated.LineCap
import com.mapbox.maps.extension.style.layers.properties.generated.LineJoin
import com.mapbox.maps.extension.style.sources.addSource
import com.mapbox.maps.extension.style.sources.generated.GeoJsonSource
import com.mapbox.maps.extension.style.sources.generated.geoJsonSource
import com.mapbox.maps.extension.style.sources.getSourceAs

/**
 * The neon route on the ride map: a gold (night) or violet (day) line with a casing, trimmed
 * behind the rider, a light dash that flows along it (Calm, Lively), and a ring that pulses on the
 * destination (Lively). It is the only route line on the map; the layers sit under the street
 * names and are added again by themselves after a style switch (dark/light).
 */
internal class NeonRouteLayers(private val mapboxMap: MapboxMap) {

    var motion: RideMapPrefs.Motion = RideMapPrefs.Motion.CALM

    private val handler = Handler(Looper.getMainLooper())
    private var running = false
    private var route: LineString? = null
    private var destination: Point? = null
    private var traveled = 0.0
    private var dataDirty = true
    private var dashStep = 0
    private val startedAt = SystemClock.uptimeMillis()

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            draw()
            handler.postDelayed(this, when (motion) {
                RideMapPrefs.Motion.OFF -> 500L
                RideMapPrefs.Motion.CALM -> 220L
                RideMapPrefs.Motion.LIVELY -> 90L
            })
        }
    }

    fun start() {
        if (running) return
        running = true
        handler.post(tick)
    }

    fun stop() {
        running = false
        handler.removeCallbacks(tick)
    }

    /** The route to draw (preview or guidance), or null for none. */
    fun setRoute(line: LineString?) {
        route = line
        destination = line?.coordinates()?.lastOrNull()
        traveled = 0.0
        dataDirty = true
    }

    /** How much of the route is behind the rider (0…1); that part is trimmed away. */
    fun setTraveled(fraction: Double) {
        traveled = fraction.coerceIn(0.0, 1.0)
    }

    private fun draw() {
        val style = mapboxMap.getStyle() ?: return
        if (!style.isStyleLoaded()) return
        if (!style.styleSourceExists(ROUTE_SOURCE)) {
            addLayers(style)
            dataDirty = true
        }
        if (dataDirty) {
            pushData(style)
            dataDirty = false
        }
        val colors = if (style.styleURI == RideMapStyles.NIGHT) NIGHT else DAY
        val trim = listOf(0.0, traveled)
        style.getLayerAs<LineLayer>(ROUTE_CASING)?.apply { lineColor(colors.casing); lineTrimOffset(trim) }
        style.getLayerAs<LineLayer>(ROUTE_LINE)?.apply { lineColor(colors.route); lineTrimOffset(trim) }
        style.getLayerAs<LineLayer>(ROUTE_FLOW)?.apply {
            lineColor(colors.flow)
            lineTrimOffset(trim)
            if (motion == RideMapPrefs.Motion.OFF) {
                lineDasharray(STATIC_DASH)
            } else {
                dashStep = (dashStep + 1) % DASH_STEPS.size
                lineDasharray(DASH_STEPS[dashStep])
            }
        }
        style.getLayerAs<CircleLayer>(DEST_PULSE)?.apply {
            circleStrokeColor(colors.route)
            if (motion == RideMapPrefs.Motion.LIVELY) {
                val phase = ((SystemClock.uptimeMillis() - startedAt) % PULSE_MS) / PULSE_MS.toDouble()
                circleRadius(10.0 + 24.0 * phase)
                circleStrokeOpacity(0.85 * (1.0 - phase))
            } else {
                circleStrokeOpacity(0.0)
            }
        }
        style.getLayerAs<CircleLayer>(DEST_DOT)?.apply { circleColor(colors.route); circleStrokeColor(colors.casing) }
    }

    private fun pushData(style: Style) {
        val empty = FeatureCollection.fromFeatures(emptyList())
        style.getSourceAs<GeoJsonSource>(ROUTE_SOURCE)?.let { source ->
            val line = route
            if (line != null) source.geometry(line) else source.featureCollection(empty)
        }
        style.getSourceAs<GeoJsonSource>(DEST_SOURCE)?.let { source ->
            val point = destination
            if (point != null) source.geometry(point) else source.featureCollection(empty)
        }
    }

    private fun addLayers(style: Style) {
        style.addSource(geoJsonSource(ROUTE_SOURCE) { lineMetrics(true) })
        style.addSource(geoJsonSource(DEST_SOURCE) { })
        val layers = listOf(
            lineLayer(ROUTE_CASING, ROUTE_SOURCE) {
                lineCap(LineCap.ROUND); lineJoin(LineJoin.ROUND); lineWidth(Expression.fromRaw(WIDTH_CASING))
            },
            lineLayer(ROUTE_LINE, ROUTE_SOURCE) {
                lineCap(LineCap.ROUND); lineJoin(LineJoin.ROUND); lineWidth(Expression.fromRaw(WIDTH_ROUTE))
            },
            lineLayer(ROUTE_FLOW, ROUTE_SOURCE) {
                lineCap(LineCap.BUTT); lineJoin(LineJoin.ROUND); lineWidth(Expression.fromRaw(WIDTH_FLOW))
                lineDasharray(STATIC_DASH)
            },
            circleLayer(DEST_PULSE, DEST_SOURCE) {
                circleRadius(12.0); circleOpacity(0.0); circleStrokeWidth(3.0); circleStrokeOpacity(0.0)
                circlePitchAlignment(CirclePitchAlignment.MAP)
            },
            circleLayer(DEST_DOT, DEST_SOURCE) {
                circleRadius(9.0); circleStrokeWidth(4.0); circlePitchAlignment(CirclePitchAlignment.MAP)
            },
        )
        val below = if (style.styleLayerExists(LABELS)) LABELS else null
        for (layer in layers) if (below != null) style.addLayerBelow(layer, below) else style.addLayer(layer)
    }

    private class Colors(val route: String, val casing: String, val flow: String)

    private companion object {
        const val ROUTE_SOURCE = "motoplay-route-source"
        const val DEST_SOURCE = "motoplay-dest-source"
        const val ROUTE_CASING = "motoplay-route-casing"
        const val ROUTE_LINE = "motoplay-route"
        const val ROUTE_FLOW = "motoplay-route-flow"
        const val DEST_PULSE = "motoplay-dest-pulse"
        const val DEST_DOT = "motoplay-dest"
        const val LABELS = "road-label"
        const val PULSE_MS = 1600L

        val NIGHT = Colors(route = "#F0C060", casing = "#1B1236", flow = "#FFF3C4")
        val DAY = Colors(route = "#6A4FD0", casing = "#FFFFFF", flow = "#FFFFFF")

        const val WIDTH_CASING = """["interpolate",["exponential",1.5],["zoom"],10,7,14,12,18,34]"""
        const val WIDTH_ROUTE = """["interpolate",["exponential",1.5],["zoom"],10,4,14,8,18,24]"""
        const val WIDTH_FLOW = """["interpolate",["exponential",1.5],["zoom"],10,1.5,14,2.5,18,7]"""

        val STATIC_DASH = listOf(2.0, 3.0)

        /** "Marching ants": stepping through these makes the dash crawl forward. */
        val DASH_STEPS = listOf(
            listOf(0.0, 4.0, 3.0), listOf(0.5, 4.0, 2.5), listOf(1.0, 4.0, 2.0), listOf(1.5, 4.0, 1.5),
            listOf(2.0, 4.0, 1.0), listOf(2.5, 4.0, 0.5), listOf(3.0, 4.0, 0.0),
            listOf(0.0, 0.5, 3.0, 3.5), listOf(0.0, 1.0, 3.0, 3.0), listOf(0.0, 1.5, 3.0, 2.5),
            listOf(0.0, 2.0, 3.0, 2.0), listOf(0.0, 2.5, 3.0, 1.5), listOf(0.0, 3.0, 3.0, 1.0),
            listOf(0.0, 3.5, 3.0, 0.5),
        )
    }
}

/** The two neon styles shipped in src/ridemapOn/assets (scripts/ridemap_styles.py). */
internal object RideMapStyles {
    const val NIGHT = "asset://neon-night.json"
    const val DAY = "asset://neon-day.json"

    fun uri(theme: RideMapPrefs.Theme, appIsDark: Boolean): String = when (theme) {
        RideMapPrefs.Theme.DARK -> NIGHT
        RideMapPrefs.Theme.LIGHT -> DAY
        RideMapPrefs.Theme.AUTO -> if (appIsDark) NIGHT else DAY
    }
}
