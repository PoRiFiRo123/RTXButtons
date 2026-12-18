package com.carlink.app.ui.ridemap

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.view.View
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import com.carlink.app.R
import com.carlink.app.settings.RideMapPrefs
import com.mapbox.api.directions.v5.models.RouteOptions
import com.mapbox.common.location.Location
import com.mapbox.core.constants.Constants
import com.mapbox.geojson.LineString
import com.mapbox.geojson.Point
import com.mapbox.maps.EdgeInsets
import com.mapbox.maps.MapView
import com.mapbox.maps.plugin.PuckBearing
import com.mapbox.maps.plugin.animation.camera
import com.mapbox.maps.plugin.gestures.OnMapLongClickListener
import com.mapbox.maps.plugin.gestures.gestures
import com.mapbox.maps.plugin.locationcomponent.createDefault2DPuck
import com.mapbox.maps.plugin.locationcomponent.location
import com.mapbox.navigation.base.extensions.applyDefaultNavigationOptions
import com.mapbox.navigation.base.extensions.applyLanguageAndVoiceUnitOptions
import com.mapbox.navigation.base.options.NavigationOptions
import com.mapbox.navigation.base.route.NavigationRoute
import com.mapbox.navigation.base.route.NavigationRouterCallback
import com.mapbox.navigation.base.route.RouterFailure
import com.mapbox.navigation.base.speed.model.SpeedUnit
import com.mapbox.navigation.base.trip.model.RouteLegProgress
import com.mapbox.navigation.base.trip.model.RouteProgress
import com.mapbox.navigation.core.MapboxNavigation
import com.mapbox.navigation.core.arrival.ArrivalObserver
import com.mapbox.navigation.core.directions.session.RoutesObserver
import com.mapbox.navigation.core.lifecycle.MapboxNavigationApp
import com.mapbox.navigation.core.lifecycle.MapboxNavigationObserver
import com.mapbox.navigation.core.trip.session.LocationMatcherResult
import com.mapbox.navigation.core.trip.session.LocationObserver
import com.mapbox.navigation.core.trip.session.RouteProgressObserver
import com.mapbox.navigation.core.trip.session.TripSessionState
import com.mapbox.navigation.core.trip.session.VoiceInstructionsObserver
import com.mapbox.navigation.ui.maps.camera.NavigationCamera
import com.mapbox.navigation.ui.maps.camera.data.MapboxNavigationViewportDataSource
import com.mapbox.navigation.ui.maps.camera.lifecycle.NavigationBasicGesturesHandler
import com.mapbox.navigation.ui.maps.camera.state.NavigationCameraState
import com.mapbox.navigation.ui.maps.location.NavigationLocationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** The next maneuver: its words, arrow (type, modifier, driving side) and metres to it. */
internal data class TurnInfo(val text: String, val type: String?, val modifier: String?, val drivingSide: String?, val meters: Double)

/** What is left (or how long a route is). */
internal data class Trip(val meters: Double, val seconds: Double)

/** A route found to a place, waiting for Ride. */
internal class RoutePreview(val place: RideMapPrefs.Place, val routes: List<NavigationRoute>, val trip: Trip)

/**
 * The ride map's navigation, for [RideMapScreen]: Mapbox Navigation (trip session, routes,
 * guidance, voice) while the screen is open, the camera (3D following, overview) and the puck on
 * the [MapView], and the neon route ([NeonRouteLayers]). Compose reads its state directly.
 *
 * MapboxNavigation lives only while the map is open: [start] attaches it to the screen's own
 * lifecycle and [stop] ends the ride and lets it go, so the rest of MotoPlay never pays for it.
 */
internal class RideMapController(private val context: Context, private val scope: CoroutineScope) : MapboxNavigationObserver {

    var speedKmh by mutableStateOf<Int?>(null); private set
    var speedLimitKmh by mutableStateOf<Int?>(null); private set
    var preview by mutableStateOf<RoutePreview?>(null); private set
    var guiding by mutableStateOf(false); private set
    var arrived by mutableStateOf(false); private set
    var turn by mutableStateOf<TurnInfo?>(null); private set
    var remaining by mutableStateOf<Trip?>(null); private set
    var routing by mutableStateOf(false); private set
    var cameraFollowing by mutableStateOf(true); private set
    var results by mutableStateOf<List<RideMapPrefs.Place>?>(null); private set
    var searching by mutableStateOf(false); private set
    var hasLocation by mutableStateOf(false); private set
    var message by mutableStateOf<String?>(null)
    var voiceOn by mutableStateOf(RideMapPrefs.voice(context))

    private var mapView: MapView? = null
    private var viewport: MapboxNavigationViewportDataSource? = null
    private var camera: NavigationCamera? = null
    private var layers: NeonRouteLayers? = null
    private val locationProvider = NavigationLocationProvider()
    private val voice = RideVoice(context)
    private var lastPoint: Point? = null
    private var searchJob: Job? = null
    private val owner = ScreenLifecycle()

    // ---- Lifecycle ----

    fun start() {
        if (!MapboxNavigationApp.isSetup()) MapboxNavigationApp.setup(NavigationOptions.Builder(context).build())
        MapboxNavigationApp.registerObserver(this)
        MapboxNavigationApp.attach(owner)
        owner.resume()
    }

    fun stop() {
        layers?.stop()
        MapboxNavigationApp.current()?.setNavigationRoutes(emptyList())
        MapboxNavigationApp.unregisterObserver(this)
        owner.destroy()
        voice.shutdown()
    }

    fun hasLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** Location access arrived after the screen opened. */
    fun onPermissionResult() {
        MapboxNavigationApp.current()?.let { startTrip(it) }
    }

    @SuppressLint("MissingPermission") // Checked in startTrip.
    override fun onAttached(mapboxNavigation: MapboxNavigation) {
        mapboxNavigation.registerLocationObserver(locationObserver)
        mapboxNavigation.registerRoutesObserver(routesObserver)
        mapboxNavigation.registerRouteProgressObserver(progressObserver)
        mapboxNavigation.registerVoiceInstructionsObserver(voiceObserver)
        mapboxNavigation.registerArrivalObserver(arrivalObserver)
        startTrip(mapboxNavigation)
    }

    override fun onDetached(mapboxNavigation: MapboxNavigation) {
        mapboxNavigation.unregisterLocationObserver(locationObserver)
        mapboxNavigation.unregisterRoutesObserver(routesObserver)
        mapboxNavigation.unregisterRouteProgressObserver(progressObserver)
        mapboxNavigation.unregisterVoiceInstructionsObserver(voiceObserver)
        mapboxNavigation.unregisterArrivalObserver(arrivalObserver)
        mapboxNavigation.stopTripSession()
    }

    @SuppressLint("MissingPermission")
    private fun startTrip(mapboxNavigation: MapboxNavigation) {
        if (!hasLocationPermission()) return
        // No foreground service: the trip runs while the map screen is open (MotoPlay stays in front on the bike).
        if (mapboxNavigation.getTripSessionState() != TripSessionState.STARTED) {
            mapboxNavigation.startTripSession(withForegroundService = false)
        }
    }

    // ---- The map ----

    fun bindMap(view: MapView) {
        mapView = view
        val map = view.mapboxMap
        view.location.apply {
            setLocationProvider(locationProvider)
            locationPuck = createDefault2DPuck(withBearing = true)
            puckBearingEnabled = true
            puckBearing = PuckBearing.COURSE
            enabled = true
        }
        val source = MapboxNavigationViewportDataSource(map).apply {
            options.followingFrameOptions.defaultPitch = FOLLOWING_PITCH
        }
        viewport = source
        val navigationCamera = NavigationCamera(map, view.camera, source)
        camera = navigationCamera
        view.camera.addCameraAnimationsLifecycleListener(NavigationBasicGesturesHandler(navigationCamera))
        navigationCamera.registerNavigationCameraStateChangeObserver { state ->
            cameraFollowing = state != NavigationCameraState.IDLE
        }
        layers = NeonRouteLayers(map).also {
            it.motion = RideMapPrefs.motion(context)
            it.start()
        }
        view.gestures.addOnMapLongClickListener(longPress)
        // The puck sits low on the screen with the road ahead above it; the overview keeps clear of the cards.
        view.addOnLayoutChangeListener(paddingListener)
        navigationCamera.requestNavigationCameraToFollowing()
    }

    fun unbindMap(view: MapView) {
        view.removeOnLayoutChangeListener(paddingListener)
        view.gestures.removeOnMapLongClickListener(longPress)
        layers?.stop()
        layers = null
        camera = null
        viewport = null
        mapView = null
    }

    fun setStyle(uri: String) {
        val map = mapView?.mapboxMap ?: return
        if (map.style?.styleURI != uri) map.loadStyle(uri)
    }

    fun setMotion(motion: RideMapPrefs.Motion) {
        layers?.motion = motion
    }

    private val paddingListener = View.OnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
        val h = v.height.toDouble()
        val w = v.width.toDouble()
        if (h <= 0 || w <= 0) return@OnLayoutChangeListener
        viewport?.followingPadding = EdgeInsets(h * 0.42, w * 0.08, h * 0.12, w * 0.08)
        viewport?.overviewPadding = EdgeInsets(h * 0.22, w * 0.1, h * 0.3, w * 0.1)
        viewport?.evaluate()
    }

    private val longPress = OnMapLongClickListener { point ->
        if (guiding) return@OnMapLongClickListener false
        pick(RideMapPrefs.Place(context.getString(R.string.carlink_map_dropped_pin), null, point.latitude(), point.longitude()))
        true
    }

    fun recenter() {
        camera?.requestNavigationCameraToFollowing()
    }

    fun overview() {
        camera?.requestNavigationCameraToOverview()
    }

    // ---- Search and routes ----

    fun search(query: String) {
        searchJob?.cancel()
        if (query.isBlank()) {
            results = null
            searching = false
            return
        }
        searchJob = scope.launch {
            delay(SEARCH_DEBOUNCE_MS)
            searching = true
            val token = context.getString(R.string.mapbox_access_token)
            PlaceSearch.search(query, lastPoint?.longitude(), lastPoint?.latitude(), token)
                .onSuccess { results = it; message = null }
                .onFailure { message = context.getString(R.string.carlink_map_search_failed) }
            searching = false
        }
    }

    fun clearSearch() {
        searchJob?.cancel()
        results = null
        searching = false
    }

    /** Finds a route from here to [place] and shows it for Ride. */
    fun pick(place: RideMapPrefs.Place) {
        val navigation = MapboxNavigationApp.current() ?: return
        val origin = lastPoint ?: run {
            message = context.getString(R.string.carlink_map_location_needed)
            return
        }
        clearSearch()
        routing = true
        message = null
        val options = RouteOptions.builder()
            .applyDefaultNavigationOptions()
            .applyLanguageAndVoiceUnitOptions(context)
            .coordinatesList(listOf(origin, Point.fromLngLat(place.longitude, place.latitude)))
            .alternatives(false)
            .build()
        navigation.requestRoutes(options, object : NavigationRouterCallback {
            override fun onRoutesReady(routes: List<NavigationRoute>, routerOrigin: String) {
                routing = false
                val route = routes.firstOrNull() ?: return run { message = context.getString(R.string.carlink_map_route_failed) }
                preview = RoutePreview(place, routes, Trip(route.directionsRoute.distance(), route.directionsRoute.duration()))
                layers?.setRoute(line(route))
                viewport?.onRouteChanged(route)
                viewport?.evaluate()
                camera?.requestNavigationCameraToOverview()
            }

            override fun onFailure(reasons: List<RouterFailure>, routeOptions: RouteOptions) {
                routing = false
                message = context.getString(R.string.carlink_map_route_failed)
            }

            override fun onCanceled(routeOptions: RouteOptions, routerOrigin: String) {
                routing = false
            }
        })
    }

    fun cancelPreview() {
        preview = null
        layers?.setRoute(null)
        viewport?.clearRouteData()
        viewport?.evaluate()
        camera?.requestNavigationCameraToFollowing()
    }

    fun ride() {
        val chosen = preview ?: return
        val navigation = MapboxNavigationApp.current() ?: return
        RideMapPrefs.remember(context, chosen.place)
        preview = null
        arrived = false
        guiding = true
        remaining = chosen.trip
        navigation.setNavigationRoutes(chosen.routes)
        camera?.requestNavigationCameraToFollowing()
    }

    fun end() {
        MapboxNavigationApp.current()?.setNavigationRoutes(emptyList())
        guiding = false
        arrived = false
        turn = null
        remaining = null
        layers?.setRoute(null)
        viewport?.clearRouteData()
        viewport?.evaluate()
        camera?.requestNavigationCameraToFollowing()
    }

    fun toggleVoice() {
        voiceOn = !voiceOn
        RideMapPrefs.setVoice(context, voiceOn)
    }

    // ---- Navigation events ----

    private val locationObserver = object : LocationObserver {
        override fun onNewRawLocation(rawLocation: Location) = Unit

        override fun onNewLocationMatcherResult(locationMatcherResult: LocationMatcherResult) {
            val location = locationMatcherResult.enhancedLocation
            locationProvider.changePosition(location, locationMatcherResult.keyPoints)
            viewport?.onLocationChanged(location)
            viewport?.evaluate()
            lastPoint = Point.fromLngLat(location.longitude, location.latitude)
            hasLocation = true
            speedKmh = location.speed?.let { (it * 3.6).roundToInt() }
            val limit = locationMatcherResult.speedLimitInfo
            speedLimitKmh = limit.speed?.let { if (limit.unit == SpeedUnit.MILES_PER_HOUR) (it * 1.609).roundToInt() else it }
        }
    }

    private val routesObserver = RoutesObserver { result ->
        // Reroutes replace the route under way; an empty list ends the drawn route unless a preview shows.
        val route = result.navigationRoutes.firstOrNull()
        if (route != null) {
            layers?.setRoute(line(route))
            viewport?.onRouteChanged(route)
        } else if (preview == null) {
            layers?.setRoute(null)
            viewport?.clearRouteData()
        }
        viewport?.evaluate()
    }

    private val progressObserver = RouteProgressObserver { progress: RouteProgress ->
        viewport?.onRouteProgressChanged(progress)
        viewport?.evaluate()
        layers?.setTraveled(progress.fractionTraveled.toDouble())
        val primary = progress.bannerInstructions?.primary()
        val step = progress.currentLegProgress?.currentStepProgress
        turn = TurnInfo(primary?.text().orEmpty(), primary?.type(), primary?.modifier(), step?.step?.drivingSide(),
            (step?.distanceRemaining ?: 0f).toDouble())
        remaining = Trip(progress.distanceRemaining.toDouble(), progress.durationRemaining)
    }

    private val voiceObserver = VoiceInstructionsObserver { instructions ->
        if (voiceOn && guiding) voice.speak(instructions.announcement().orEmpty())
    }

    private val arrivalObserver = object : ArrivalObserver {
        override fun onWaypointArrival(routeProgress: RouteProgress) = Unit
        override fun onNextRouteLegStart(routeLegProgress: RouteLegProgress) = Unit
        override fun onFinalDestinationArrival(routeProgress: RouteProgress) {
            arrived = true
        }
    }

    private fun line(route: NavigationRoute): LineString? =
        route.directionsRoute.geometry()?.let { LineString.fromPolyline(it, Constants.PRECISION_6) }

    /** The map screen's own lifecycle, so MapboxNavigation lives exactly as long as the screen. */
    private class ScreenLifecycle : LifecycleOwner {
        private val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry
        fun resume() { registry.currentState = Lifecycle.State.RESUMED }
        fun destroy() {
            if (registry.currentState != Lifecycle.State.INITIALIZED) registry.currentState = Lifecycle.State.DESTROYED
        }
    }

    private companion object {
        const val FOLLOWING_PITCH = 55.0
        const val SEARCH_DEBOUNCE_MS = 350L
    }
}
