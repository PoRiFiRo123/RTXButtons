package com.carlink.app.rides

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.carlink.app.R
import com.carlink.app.ui.HomeActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Sends this phone's position to a group while a trip is live, or for a manual share until its
 * timer ends. A location foreground service, so it keeps working with the screen off and the app
 * in the background. It also watches the group's alerts and riders who fall behind, and tells the
 * rider with a notification.
 */
class ShareService : Service(), LocationListener {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var share: Sharing? = null
    private var last: Location? = null
    private var lastSent = 0L
    private var sendJob: Job? = null
    private val behindNotified = mutableMapOf<String, Long>()
    private val hazardsTold = mutableSetOf<Long>()
    private var lastRecorded = 0L
    private var recorded: Location? = null
    private var rainChecked = 0L
    private var rainTold = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            Rides.init(this)
            Rides.stopSharing()
            return START_NOT_STICKY
        }
        val next = restore(this)
        if (next == null || !canShare(this)) { finish(); return START_NOT_STICKY }
        Rides.init(this)
        share = next
        startForegroundCompat(notification(next))
        startLocation()
        if (sendJob?.isActive != true) sendJob = scope.launch { loop() }
        return START_STICKY
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        else startForeground(NOTIFICATION_ID, notification)
    }

    @SuppressLint("MissingPermission")
    private fun startLocation() {
        val manager = getSystemService(LOCATION_SERVICE) as? LocationManager ?: return
        manager.removeUpdates(this)
        // No minimum distance: with one a parked rider is never sent, and nobody sees them until they move.
        runCatching { manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 2_000L, 0f, this, Looper.getMainLooper()) }
        runCatching { manager.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 10_000L, 0f, this, Looper.getMainLooper()) }
        // Where the phone is now, not where it last had GPS: that can be days old.
        last = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .mapNotNull { p -> runCatching { manager.getLastKnownLocation(p) }.getOrNull() }
            .filter { System.currentTimeMillis() - it.time < 60_000 }.minByOrNull { if (it.hasAccuracy()) it.accuracy else 1_000f }
    }

    override fun onLocationChanged(location: Location) {
        val previous = last
        // A network fix never replaces a fresher, more accurate GPS one.
        if (previous != null && location.provider != LocationManager.GPS_PROVIDER && previous.provider == LocationManager.GPS_PROVIDER &&
            location.time - previous.time < 30_000) return
        last = location
        val trip = share?.tripId
        // Every GPS point of a trip goes to the phone's own file first (Rides.flushTrack sends them).
        if (trip != null && location.provider == LocationManager.GPS_PROVIDER && location.time - lastRecorded >= 4_000 &&
            (!location.hasAccuracy() || location.accuracy <= 50) && (recorded?.distanceTo(location) ?: 5f) >= 5f) {
            // Standing still adds nothing: GPS wobble would count as distance.
            lastRecorded = location.time
            recorded = location
            runCatching { Rides.recordPoint(trip, location.latitude, location.longitude, if (location.hasSpeed()) location.speed else null, location.time) }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    override fun onProviderEnabled(provider: String) = Unit
    override fun onProviderDisabled(provider: String) = Unit

    /** Every 5 s: send the newest fix; every 15 s: alerts and stragglers; every minute: is the trip still live? */
    private suspend fun loop() {
        var tick = 0
        while (scope.isActive) {
            val current = share ?: break
            if (current.until != null && current.until <= System.currentTimeMillis()) { Rides.stopSharing(); break }
            val fix = last
            if (fix != null && fix.time > lastSent) {
                val ok = Rides.sendPosition(current, fix.latitude, fix.longitude,
                    if (fix.hasSpeed()) fix.speed else null, if (fix.hasBearing()) fix.bearing else null,
                    if (fix.hasAccuracy()) fix.accuracy else null, track = false)
                if (ok == null) { Rides.stopSharing(); break }
                if (ok) lastSent = fix.time
            }
            if (tick % 3 == 0) { watchGroup(current); scope.launch { Rides.flushTrack() } }
            if (tick % 12 == 11 && current.tripId != null && !Rides.tripStillLive(current.tripId)) {
                Rides.refresh()
                Rides.stopSharing()
                break
            }
            tick++
            delay(5_000)
        }
    }

    private suspend fun watchGroup(current: Sharing) {
        Rides.pollGroup(current.groupId, announce = false).forEach { alert ->
            notifyAlert(alertTitle(this, alert), alert.text ?: alertBody(this, alert), alert.id.toInt())
        }
        if (current.tripId == null) return
        val riders = Rides.positions.value[current.groupId].orEmpty().filter { it.tripId == current.tripId }
        val now = System.currentTimeMillis()
        Geo.fellBehind(riders, now = now).forEach { rider ->
            if (now - (behindNotified[rider.userId] ?: 0L) < 10 * 60_000L) return@forEach
            behindNotified[rider.userId] = now
            val mine = rider.userId == Rides.myId
            notifyAlert(getString(if (mine) R.string.carlink_rides_you_behind else R.string.carlink_rides_behind_title, rider.name),
                getString(R.string.carlink_rides_behind_body), rider.userId.hashCode())
            Speaker.say(this, getString(if (mine) R.string.carlink_rides_you_behind else R.string.carlink_rides_behind_title, rider.name))
        }
        val here = last ?: return
        updateStrip(current, here, now)
        tellHazards(current, here)
        if (now - rainChecked > 15 * 60_000L) { rainChecked = now; scope.launch { tellRain(here) } }
    }

    /** The nearest rider, on the strip over CarPlay / Android Auto. */
    private fun updateStrip(current: Sharing, here: Location, now: Long) {
        val nearest = Rides.positions.value[current.groupId].orEmpty()
            .filter { it.userId != Rides.myId && !it.stale(now) }
            .map { it to Geo.km(here.latitude, here.longitude, it.lat, it.lng) }.minByOrNull { it.second }
        if (nearest == null) return com.carlink.app.switcher.RiderStrip.show(null)
        val (rider, km) = nearest
        val heading = if (here.hasBearing() && here.speed > 2) here.bearing else null
        val place = when {
            heading == null -> ""
            Geo.ahead(heading, Geo.bearing(here.latitude, here.longitude, rider.lat, rider.lng)) -> " " + getString(R.string.carlink_strip_ahead)
            else -> " " + getString(R.string.carlink_strip_behind)
        }
        com.carlink.app.switcher.RiderStrip.show(getString(R.string.carlink_strip_nearest, rider.name, shortDistance(km)) + place)
    }

    /** A hazard within 800 m ahead, once each. */
    private fun tellHazards(current: Sharing, here: Location) {
        val heading = if (here.hasBearing() && here.speed > 2) here.bearing else null
        Rides.hazards.value[current.groupId].orEmpty().filter { it.id !in hazardsTold && it.userId != Rides.myId }.forEach { h ->
            val km = Geo.km(here.latitude, here.longitude, h.lat, h.lng)
            if (km > 0.8 || !Geo.ahead(heading, Geo.bearing(here.latitude, here.longitude, h.lat, h.lng))) return@forEach
            hazardsTold += h.id
            val text = getString(R.string.carlink_hazard_ahead, hazardName(this, h.kind), spokenDistance(km))
            Speaker.say(this, text)
            com.carlink.app.switcher.RiderStrip.flash(text)
        }
    }

    /** Rain where I am within the hour, at most every two hours. */
    private suspend fun tellRain(here: Location) {
        val now = System.currentTimeMillis()
        if (now - rainTold < 2 * 3_600_000L) return
        val spots = listOf(0L, 1L).map { RideWeather.Spot(null, here.latitude, here.longitude, now + it * 3_600_000L) }
        if (RideWeather.forecast(spots)?.any { it.wet } != true) return
        rainTold = now
        Speaker.say(this, getString(R.string.carlink_rain_soon))
        com.carlink.app.switcher.RiderStrip.flash(getString(R.string.carlink_rain_soon))
    }

    private fun notifyAlert(title: String, text: String, id: Int) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        ensureChannels(this)
        manager.notify(ALERT_ID_BASE + (id and 0xFFFF), NotificationCompat.Builder(this, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.carlink_ic_two_wheeler)
            .setContentTitle(title).setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_HIGH).setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setAutoCancel(true).setContentIntent(openApp(this))
            .build())
    }

    private fun notification(share: Sharing): Notification {
        ensureChannels(this)
        val stop = PendingIntent.getService(this, 1, Intent(this, ShareService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val group = Rides.state.value.group(share.groupId)?.name ?: getString(R.string.carlink_rides_title)
        val text = if (share.tripId != null) getString(R.string.carlink_rides_sharing_trip, group)
            else getString(R.string.carlink_rides_sharing_until, group,
                android.text.format.DateFormat.getTimeFormat(this).format(share.until ?: System.currentTimeMillis()))
        return NotificationCompat.Builder(this, CHANNEL_SHARING)
            .setSmallIcon(R.drawable.carlink_ic_near_me_filled)
            .setContentTitle(getString(R.string.carlink_rides_sharing_title))
            .setContentText(text)
            .setOngoing(true).setOnlyAlertOnce(true).setSilent(true)
            .setContentIntent(openApp(this))
            .addAction(0, getString(R.string.carlink_rides_stop_sharing), stop)
            .build()
    }

    private fun finish() {
        stopForegroundCompat()
        stopSelf()
    }

    private fun stopForegroundCompat() {
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    override fun onDestroy() {
        (getSystemService(LOCATION_SERVICE) as? LocationManager)?.removeUpdates(this)
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val ACTION_STOP = "com.carlink.motoplay.STOP_SHARING"
        internal const val CHANNEL_SHARING = "motoplay_rides_sharing"
        internal const val CHANNEL_ALERTS = "motoplay_rides_alerts"
        private const val NOTIFICATION_ID = 7301
        private const val ALERT_ID_BASE = 7400
        private const val PREFS = "motoplay_share"

        fun canShare(context: Context) =
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

        fun start(context: Context, share: Sharing) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString("group", share.groupId).putString("trip", share.tripId).putLong("until", share.until ?: 0L).apply()
            runCatching { ContextCompat.startForegroundService(context, Intent(context, ShareService::class.java)) }
        }

        fun stop(context: Context) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
            context.stopService(Intent(context, ShareService::class.java))
            Rides.sharingEnded()
        }

        /** The share to resume after the service was restarted, or null when it ended. */
        fun restore(context: Context): Sharing? {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val group = prefs.getString("group", null) ?: return null
            val until = prefs.getLong("until", 0L).takeIf { it > 0 }
            val trip = prefs.getString("trip", null)
            if (trip == null && (until == null || until <= System.currentTimeMillis())) return null
            return Sharing(group, trip, until)
        }

        fun ensureChannels(context: Context) {
            if (Build.VERSION.SDK_INT < 26) return
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            manager.createNotificationChannel(NotificationChannel(CHANNEL_SHARING,
                context.getString(R.string.carlink_rides_channel_sharing), NotificationManager.IMPORTANCE_LOW))
            manager.createNotificationChannel(NotificationChannel(CHANNEL_ALERTS,
                context.getString(R.string.carlink_rides_channel_alerts), NotificationManager.IMPORTANCE_HIGH))
        }

        private fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(context, 2,
            HomeActivity.ridesIntent(context), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        fun hazardName(context: Context, kind: HazardKind): String = context.getString(when (kind) {
            HazardKind.POTHOLE -> R.string.carlink_hazard_pothole
            HazardKind.GRAVEL -> R.string.carlink_hazard_gravel
            HazardKind.WATER -> R.string.carlink_hazard_water
            HazardKind.ACCIDENT -> R.string.carlink_hazard_accident
            HazardKind.ROADWORK -> R.string.carlink_hazard_roadwork
            HazardKind.ANIMALS -> R.string.carlink_hazard_animals
            HazardKind.CHECKPOINT -> R.string.carlink_hazard_checkpoint
        })

        fun alertTitle(context: Context, alert: RideAlert): String = when (alert.kind) {
            AlertKind.REGROUP -> context.getString(R.string.carlink_rides_alert_regroup_title, alert.name)
            AlertKind.FUEL -> context.getString(R.string.carlink_rides_alert_fuel_title, alert.name)
            AlertKind.STOP -> context.getString(R.string.carlink_rides_alert_stop_title, alert.name)
            AlertKind.BEHIND -> context.getString(R.string.carlink_rides_behind_title, alert.name)
            AlertKind.CUSTOM -> alert.name
        }

        fun alertBody(context: Context, alert: RideAlert): String = when (alert.kind) {
            AlertKind.REGROUP -> context.getString(R.string.carlink_rides_alert_regroup_body)
            AlertKind.FUEL -> context.getString(R.string.carlink_rides_alert_fuel_body)
            AlertKind.STOP -> context.getString(R.string.carlink_rides_alert_stop_body)
            AlertKind.BEHIND -> context.getString(R.string.carlink_rides_behind_body)
            AlertKind.CUSTOM -> ""
        }
    }
}
