package com.carlink.app.settings

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.carlink.app.entry.HomeLauncher
import com.carlink.core.connection.CarLinkHost.OpenReason
import com.carlink.core.connection.Connection
import com.carlink.core.connection.SessionState
import com.carlink.core.diagnostics.EventLog
import com.carlink.core.settings.CarLinkPreferences

/**
 * MotoPlay: start and stop with the bike. The driver picks the bike's Bluetooth device (the TVS
 * RTX's cluster) in Settings → Car. When it connects (ignition on), MotoPlay clears the "paused by
 * the driver" flag and opens Home, which connects the last phone as it does at boot. When it stays
 * disconnected for [STOP_DELAY_MS] (ignition off; a short drop while riding does not count), the
 * running session stops.
 */
object BikeLink {
    private const val PREFS = "motoplay_bike"
    private const val KEY_ADDRESS = "address"
    private const val KEY_NAME = "name"
    private const val KEY_AUTO = "auto"
    private const val STOP_DELAY_MS = 20_000L
    /** How long a phone gets to connect after the bike starts before the ride map opens. */
    private const val MAP_DELAY_MS = 30_000L

    private val main = Handler(Looper.getMainLooper())
    private var appContext: Context? = null
    private val stopRide = Runnable {
        val context = appContext ?: return@Runnable
        com.carlink.app.rides.RideRecorder.stop(context)
        savePark(context)
        if (!autoStartStop(context)) return@Runnable
        if (Connection.get(context).state.value is SessionState.Active) {
            EventLog.add("CarLink", "bike off for ${STOP_DELAY_MS / 1000} s: stopping")
            Connection.get(context).disconnect()
        }
    }

    /** The ride map, when the bike has been on for [MAP_DELAY_MS] and no phone is projecting or connecting. */
    private val openMap = Runnable {
        val context = appContext ?: return@Runnable
        val state = Connection.get(context).state.value
        if (com.carlink.app.BuildConfig.GOOGLE_MAPS && RideMapPrefs.openOnBikeStart(context) &&
            (state is SessionState.Idle || state is SessionState.Failed || state is SessionState.Blocked)) {
            EventLog.add("CarLink", "bike on ${MAP_DELAY_MS / 1000} s without a phone: opening the map")
            runCatching { context.startActivity(com.carlink.app.ui.HomeActivity.mapIntent(context)) }
        }
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun address(context: Context): String? = prefs(context).getString(KEY_ADDRESS, null)
    fun name(context: Context): String? = prefs(context).getString(KEY_NAME, null)

    fun setBike(context: Context, address: String?, name: String?) {
        prefs(context).edit().putString(KEY_ADDRESS, address).putString(KEY_NAME, name).apply()
    }

    /** On by default once a bike is chosen. */
    fun autoStartStop(context: Context): Boolean = prefs(context).getBoolean(KEY_AUTO, true)
    fun setAutoStartStop(context: Context, on: Boolean) = prefs(context).edit().putBoolean(KEY_AUTO, on).apply()

    /** The bonded Bluetooth devices to choose the bike from (name, address), without the known phones' kind check. */
    @SuppressLint("MissingPermission") // Settings asks for Bluetooth access first; without it the list is empty.
    fun bondedDevices(context: Context): List<Pair<String, String>> = runCatching {
        val adapter = context.getSystemService(android.bluetooth.BluetoothManager::class.java)?.adapter
        adapter?.bondedDevices.orEmpty().map { (it.name ?: it.address) to it.address }.sortedBy { it.first.lowercase() }
    }.getOrDefault(emptyList())

    /** Where the bike was switched off, for My bike. Needs a fix from the last minutes; without one the old spot stays. */
    @SuppressLint("MissingPermission")
    private fun savePark(context: Context) {
        if (!com.carlink.app.rides.ShareService.canShare(context)) return
        val manager = context.getSystemService(Context.LOCATION_SERVICE) as? android.location.LocationManager ?: return
        val fix = runCatching { manager.getProviders(true).mapNotNull { manager.getLastKnownLocation(it) }.maxByOrNull { it.time } }.getOrNull() ?: return
        if (System.currentTimeMillis() - fix.time > 5 * 60_000L) return
        com.carlink.app.rides.Garage.park(fix.latitude, fix.longitude)
    }

    internal fun onBluetooth(context: Context, address: String, connected: Boolean) {
        val bike = address(context) ?: return
        if (!address.equals(bike, ignoreCase = true)) return
        appContext = context.applicationContext
        com.carlink.app.rides.Garage.init(context)
        if (connected) com.carlink.app.rides.RideRecorder.bikeStarted = true
        if (!autoStartStop(context)) {
            main.removeCallbacks(stopRide)
            if (!connected) main.postDelayed(stopRide, STOP_DELAY_MS)
            return
        }
        main.removeCallbacks(stopRide)
        main.removeCallbacks(openMap)
        if (connected) {
            main.postDelayed(openMap, MAP_DELAY_MS)
            EventLog.add("CarLink", "bike on: opening Home to connect the last phone")
            CarLinkPreferences(context).autoConnectPaused = false
            val state = Connection.get(context).state.value
            if (state is SessionState.Idle || state is SessionState.Failed) {
                HomeLauncher.openHome(context.applicationContext, OpenReason.BOOT, null, null, null)
            }
        } else {
            main.postDelayed(stopRide, STOP_DELAY_MS)
        }
    }
}

/** MotoPlay: the bike's Bluetooth link coming and going (manifest receiver; ACL broadcasts are allowed in the background). */
class BikeLinkReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val connected = when (intent.action) {
            BluetoothDevice.ACTION_ACL_CONNECTED -> true
            BluetoothDevice.ACTION_ACL_DISCONNECTED -> false
            else -> return
        }
        val device: BluetoothDevice = (if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            @Suppress("DEPRECATION") intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }) ?: return
        BikeLink.onBluetooth(context, device.address, connected)
    }
}
