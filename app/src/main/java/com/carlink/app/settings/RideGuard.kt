package com.carlink.app.settings

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import com.carlink.app.R
import com.carlink.core.connection.Connection
import com.carlink.core.connection.SessionState
import com.carlink.core.diagnostics.EventLog
import com.carlink.core.settings.Picture
import com.carlink.core.settings.UnifiedSettingsStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * MotoPlay: heat and battery guard for a phone mounted on a bike in the sun.
 *
 * Watches Android's thermal status and the battery (temperature, level, charging). When the phone
 * gets hot it posts a notification offering a lighter picture (applies at the next connection)
 * or stopping; when it is critical it says so plainly; when the battery runs low off the charger
 * it asks for power. Each warning fires once per episode, with hysteresis so it does not flicker.
 * [status] feeds the riding dashboard.
 */
object RideGuard {
    private const val TAG = "MotoPlay-RideGuard"
    private const val PREFS = "motoplay_ride_guard"
    private const val KEY_ENABLED = "enabled"
    private const val CHANNEL = "motoplay_ride_guard"
    private const val NOTIFICATION_HEAT = 0x4d50
    private const val NOTIFICATION_BATTERY = 0x4d51

    const val ACTION_LIGHT_PICTURE = "com.carlink.motoplay.LIGHT_PICTURE"
    const val ACTION_STOP = "com.carlink.motoplay.GUARD_STOP"

    private const val HOT_C = 45f
    private const val COOL_C = 42f
    private const val CRITICAL_C = 50f
    private const val LOW_BATTERY = 15
    private const val BATTERY_OK = 20

    enum class Heat { NORMAL, HOT, CRITICAL }

    data class Status(
        val temperatureC: Float? = null,
        val batteryPercent: Int? = null,
        val charging: Boolean = false,
        val heat: Heat = Heat.NORMAL,
    )

    private val _status = MutableStateFlow(Status())
    val status: StateFlow<Status> = _status.asStateFlow()

    private lateinit var app: Application
    private var thermal = 0
    private var lowBatteryWarned = false
    private var installed = false

    fun enabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, true)

    fun setEnabled(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, on).apply()
        if (!on) {
            context.getSystemService(NotificationManager::class.java)?.run {
                cancel(NOTIFICATION_HEAT); cancel(NOTIFICATION_BATTERY)
            }
        }
    }

    /** Main process only, from `CarLinkApplication`. */
    fun install(application: Application) {
        if (installed) return
        installed = true
        app = application
        val battery = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = onBattery(intent)
        }
        // ACTION_BATTERY_CHANGED is sticky: registering returns the current state at once.
        runCatching { app.registerReceiver(battery, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) }
            .onFailure { Log.w(TAG, "battery updates unavailable", it) }
            .getOrNull()?.let(::onBattery)
        if (Build.VERSION.SDK_INT >= 29) {
            val power = app.getSystemService(PowerManager::class.java)
            runCatching {
                thermal = power.currentThermalStatus
                power.addThermalStatusListener { status ->
                    thermal = status
                    evaluate()
                }
            }.onFailure { Log.w(TAG, "thermal status unavailable", it) }
        }
    }

    private fun onBattery(intent: Intent) {
        val tenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        _status.value = _status.value.copy(
            temperatureC = if (tenths == Int.MIN_VALUE) null else tenths / 10f,
            batteryPercent = if (level < 0 || scale <= 0) null else level * 100 / scale,
            charging = plugged,
        )
        evaluate()
    }

    private fun evaluate() {
        val current = _status.value
        val temp = current.temperatureC
        val severe = Build.VERSION.SDK_INT >= 29 && thermal >= PowerManager.THERMAL_STATUS_SEVERE
        val critical = Build.VERSION.SDK_INT >= 29 && thermal >= PowerManager.THERMAL_STATUS_CRITICAL
        val heat = when {
            critical || (temp != null && temp >= CRITICAL_C) -> Heat.CRITICAL
            severe || (temp != null && temp >= HOT_C) -> Heat.HOT
            // Stay hot until it has really cooled, so the warning does not flicker at the edge.
            current.heat != Heat.NORMAL && temp != null && temp > COOL_C -> Heat.HOT
            else -> Heat.NORMAL
        }
        if (heat != current.heat) {
            _status.value = current.copy(heat = heat)
            EventLog.add("CarLink", "ride guard: heat $heat (battery ${temp ?: "?"} °C, thermal $thermal)")
            onHeatChanged(heat, temp)
            com.carlink.app.switcher.SwitcherController.onRideSettingChanged()
        }
        val percent = current.batteryPercent
        if (percent != null) {
            if (!lowBatteryWarned && percent <= LOW_BATTERY && !current.charging) {
                lowBatteryWarned = true
                notifyBattery(percent)
            } else if (lowBatteryWarned && (percent >= BATTERY_OK || current.charging)) {
                lowBatteryWarned = false
                app.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_BATTERY)
            }
        }
    }

    private fun onHeatChanged(heat: Heat, temp: Float?) {
        val manager = app.getSystemService(NotificationManager::class.java) ?: return
        if (heat == Heat.NORMAL || !enabled(app)) {
            manager.cancel(NOTIFICATION_HEAT)
            return
        }
        val degrees = temp?.let { app.getString(R.string.carlink_guard_degrees, it) } ?: ""
        val title = app.getString(if (heat == Heat.CRITICAL) R.string.carlink_guard_critical_title else R.string.carlink_guard_hot_title)
        val body = app.getString(if (heat == Heat.CRITICAL) R.string.carlink_guard_critical_body else R.string.carlink_guard_hot_body, degrees)
        val builder = base(title, body)
        val picture = UnifiedSettingsStore(app).load().picture
        if (picture != Picture.LIGHT) {
            builder.addAction(0, app.getString(R.string.carlink_guard_action_light), action(ACTION_LIGHT_PICTURE, 1))
        }
        if (Connection.get(app).state.value is SessionState.Active) {
            builder.addAction(0, app.getString(R.string.carlink_guard_action_stop), action(ACTION_STOP, 2))
        }
        manager.notify(NOTIFICATION_HEAT, builder.build())
    }

    private fun notifyBattery(percent: Int) {
        if (!enabled(app)) return
        val manager = app.getSystemService(NotificationManager::class.java) ?: return
        manager.notify(NOTIFICATION_BATTERY, base(app.getString(R.string.carlink_guard_battery_title, percent),
            app.getString(R.string.carlink_guard_battery_body)).build())
    }

    private fun base(title: String, body: String): NotificationCompat.Builder {
        val manager = app.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            manager?.createNotificationChannel(NotificationChannel(CHANNEL, app.getString(R.string.carlink_guard_channel),
                NotificationManager.IMPORTANCE_HIGH))
        }
        return NotificationCompat.Builder(app, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_carlink)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
    }

    private fun action(name: String, requestCode: Int): PendingIntent = PendingIntent.getBroadcast(app, requestCode,
        Intent(name).setPackage(app.packageName), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    internal fun onAction(context: Context, action: String?) {
        context.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_HEAT)
        when (action) {
            ACTION_LIGHT_PICTURE -> {
                val store = UnifiedSettingsStore(context)
                store.save(store.load().copy(picture = Picture.LIGHT))
                EventLog.add("CarLink", "ride guard: picture set to Light")
            }
            ACTION_STOP -> {
                EventLog.add("CarLink", "ride guard: stop")
                Connection.get(context).disconnect()
            }
        }
    }
}

/** MotoPlay: the heat notification's buttons (not exported). */
class RideGuardReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = RideGuard.onAction(context, intent.action)
}
