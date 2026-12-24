package com.carlink.app.rides

import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.File

/**
 * Records a ride of one's own: started from My bike, or by itself when the bike starts, and saved to
 * the bike log ([Garage]) when it stops. Points go to a file as they come, so a killed app or a flat
 * battery loses nothing. Not used during a group trip, which records its own track.
 */
class RideRecorder : Service(), LocationListener {
    private var last: Location? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!ShareService.canShare(this)) { stopSelf(); return START_NOT_STICKY }
        // Restarted by Android in the background it may not be allowed; the points so far are safe in the file.
        if (runCatching { startForegroundCompat(notification()) }.isFailure) { _km.value = null; stopSelf(); return START_NOT_STICKY }
        val manager = getSystemService(LOCATION_SERVICE) as? LocationManager
        manager?.removeUpdates(this)
        @SuppressLint("MissingPermission")
        val started = runCatching { manager?.requestLocationUpdates(LocationManager.GPS_PROVIDER, 3_000L, 8f, this, Looper.getMainLooper()) }
        if (started.isFailure) { stopSelf(); return START_NOT_STICKY }
        _km.value = km(read(this))
        return START_STICKY
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        else startForeground(NOTIFICATION_ID, notification)
    }

    override fun onLocationChanged(location: Location) {
        if (location.hasAccuracy() && location.accuracy > 40) return
        val previous = last
        if (previous != null) {
            val km = Geo.km(previous.latitude, previous.longitude, location.latitude, location.longitude)
            // A jump faster than any bike is a bad fix.
            val hours = (location.time - previous.time) / 3_600_000.0
            if (hours <= 0 || km / hours > 250) return
            _km.value = (_km.value ?: 0.0) + km
        }
        last = location
        runCatching { file(this).appendText("${location.latitude},${location.longitude},${location.time}\n") }
    }

    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    override fun onProviderEnabled(provider: String) = Unit
    override fun onProviderDisabled(provider: String) = Unit

    private fun notification(): Notification {
        ShareService.ensureChannels(this)
        val stop = PendingIntent.getBroadcast(this, 4, Intent(this, RideRecorderStop::class.java), PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(this, 5, HomeActivity.ridesIntent(this), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return NotificationCompat.Builder(this, ShareService.CHANNEL_SHARING).setSmallIcon(R.drawable.carlink_ic_two_wheeler)
            .setContentTitle(getString(R.string.carlink_record_running)).setContentText(getString(R.string.carlink_record_running_body))
            .setOngoing(true).setSilent(true).setContentIntent(open)
            .addAction(0, getString(R.string.carlink_record_stop), stop).build()
    }

    override fun onDestroy() {
        (getSystemService(LOCATION_SERVICE) as? LocationManager)?.removeUpdates(this)
        super.onDestroy()
    }

    companion object {
        private const val NOTIFICATION_ID = 7302
        private val _km = MutableStateFlow<Double?>(null)
        /** Kilometres so far, or null when nothing is being recorded. */
        val km: StateFlow<Double?> = _km.asStateFlow()

        /** The bike started; recording begins when MotoPlay is on screen (Android allows it only then). */
        @Volatile var bikeStarted = false

        private fun file(context: Context) = File(context.filesDir, "motoplay_ride_now.csv")

        private fun read(context: Context): List<Triple<Double, Double, Long>> = runCatching {
            file(context).readLines().mapNotNull { line ->
                val p = line.split(',')
                if (p.size == 3) Triple(p[0].toDouble(), p[1].toDouble(), p[2].toLong()) else null
            }
        }.getOrDefault(emptyList())

        private fun km(points: List<Triple<Double, Double, Long>>) = points.zipWithNext { a, b -> Geo.km(a.first, a.second, b.first, b.second) }.sum()

        fun start(context: Context): Boolean {
            if (!ShareService.canShare(context) || Rides.sharing.value?.tripId != null) return false
            // A ride left over from a killed app is saved first when it is old; otherwise it carries on.
            val left = read(context)
            if (left.isNotEmpty() && System.currentTimeMillis() - left.last().third > 45 * 60_000L) save(context)
            return runCatching {
                ContextCompat.startForegroundService(context, Intent(context, RideRecorder::class.java))
                _km.value = km(read(context))
            }.isSuccess
        }

        /** Ends the recording and saves it; a ride under half a kilometre is dropped. */
        fun stop(context: Context) {
            bikeStarted = false
            if (_km.value == null) return
            context.stopService(Intent(context, RideRecorder::class.java))
            _km.value = null
            save(context)
        }

        private fun save(context: Context) {
            val points = read(context)
            val km = km(points)
            if (km >= 0.5) {
                // Time on the move: gaps over two minutes are stops.
                val moving = points.zipWithNext { a, b -> (b.third - a.third).takeIf { it < 120_000 } ?: 0L }.sum()
                Garage.init(context)
                Garage.save("ride", JSONObject().put("km", Math.round(km * 100) / 100.0).put("min", Math.round(moving / 6_000.0) / 10.0)
                    .put("end", Time.format(points.last().third))
                    .put("path", Polyline.encode(Polyline.thin(points, 2000).map { it.first to it.second })), at = points.first().third)
            }
            file(context).delete()
        }

        fun onAppFront(context: Context) {
            if (!bikeStarted || _km.value != null || !RidePrefs.record(context)) return
            if (start(context)) bikeStarted = false
        }
    }
}

/** The recording notification's Stop. */
class RideRecorderStop : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Garage.init(context)
        RideRecorder.stop(context)
    }
}
