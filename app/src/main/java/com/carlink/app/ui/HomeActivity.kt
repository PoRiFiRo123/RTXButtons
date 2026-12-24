package com.carlink.app.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.carlink.core.core.PhoneKind
import com.carlink.core.connection.Connection
import com.carlink.core.entry.UsbWatcher
import com.carlink.app.ui.theme.CarLinkTheme
import com.carlink.app.ui.theme.UiProfileDetector
import com.carlink.app.ui.update.UpdateDialog
import com.carlink.app.ui.update.UpdateDialogActions
import com.carlink.app.update.UpdatePolicy
import com.carlink.app.update.UpdateState
import com.carlink.app.update.Updates
import com.carlink.app.update.showsDialog

/** CarLink's launcher and hub. Hosts every CarLink screen (see ui/CarLinkApp.kt). */
class HomeActivity : ComponentActivity() {
    private val vm: CarLinkViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        com.carlink.app.rides.Rides.init(this)
        if (savedInstanceState == null) { consumeAutoPhone(intent); consumeRecovery(intent); consumeCarSettings(intent); consumeMap(intent); consumeRides(intent) }
        setContent {
            val display by vm.display.collectAsStateWithLifecycle()
            val profile = remember(display.uiProfileMode) { UiProfileDetector.detect(this, display.uiProfileMode) }
            CarLinkTheme(profile, display.themeMode, display.interfaceScale * (if (com.carlink.app.rides.RidePrefs.glove(this)) 1.15f else 1f), display.liteRendering,
                display.accent, display.customAccent?.let { androidx.compose.ui.graphics.Color(it) }) {
                androidx.compose.foundation.layout.Box {
                    CarLinkApp(vm, onExitToCarHome = ::exitToCarHome)
                    UpdatePrompt()
                }
            }
        }
    }

    /**
     * The update dialog over every CarLink screen. An offer waits while a projection session is
     * starting or running (or a phone switch is asked); a download the driver started stays.
     */
    @androidx.compose.runtime.Composable
    private fun UpdatePrompt() {
        val updater = remember { Updates.get(this) }
        val state by updater.state.collectAsStateWithLifecycle()
        val connection = remember { Connection.get(this) }
        val session by connection.state.collectAsStateWithLifecycle()
        val pendingSwitch by connection.pendingSwitch.collectAsStateWithLifecycle()
        val quiet = UpdatePolicy.sessionQuiet(session, pendingSwitch)
        if (!state.showsDialog || (state is UpdateState.Available && !quiet)) return
        val actions = remember(updater) {
            object : UpdateDialogActions {
                override fun ignore() = updater.ignore()
                override fun later() = updater.later()
                override fun download() = updater.download()
                override fun cancel() = updater.cancel()
                override fun openSettings() = updater.openInstallPermission()
                override fun dismiss() = updater.dismiss()
            }
        }
        UpdateDialog(state, updater.current.toString(), actions)
    }

    override fun onPause() {
        window.decorView.removeCallbacks(autoUpdateCheck)
        com.carlink.app.rides.Rides.setForeground(false)
        super.onPause()
    }

    /** At most every 6 hours, with Home in front, set up done and no session (UpdatePolicy). */
    private val autoUpdateCheck = Runnable {
        if (!UiPreferences(this).setupDone) return@Runnable
        val connection = Connection.get(this)
        Updates.get(this).maybeAutoCheck(UpdatePolicy.sessionQuiet(connection.state.value, connection.pendingSwitch.value))
    }

    override fun onResume() {
        super.onResume()
        com.carlink.app.rides.Rides.setForeground(true)
        com.carlink.app.rides.RideRecorder.onAppFront(this)
        // After Connection.onHomeShown below had its chance to start a session, and after startup.
        window.decorView.postDelayed(autoUpdateCheck, UPDATE_CHECK_DELAY_MILLIS)
        // After the first frames: the ":aa" process start competes with Home's first draw (CarLinkApplication.deferStartupWork).
        window.decorView.postDelayed({ Connection.prewarm(this) }, PREWARM_DELAY_MILLIS)
        Connection.onHomeShown(this)
        vm.refreshPhones()
        UsbWatcher.get(this).start()
    }

    /** Back on Home goes to the car's own launcher, as DiAuto's "Car home" did. */
    private fun exitToCarHome() {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { startActivity(home) }.onFailure { moveTaskToBack(true) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        consumeAutoPhone(intent)
        consumeRecovery(intent)
        consumeCarSettings(intent)
        consumeMap(intent)
        consumeRides(intent)
    }

    /**
     * MotoPlay Rides: Google sign-in's redirect, an invite link (motoplay://join/CODE), a Rides
     * notification (page=rides). During a live trip the bike screen's Map tile opens the riders map.
     */
    private fun consumeRides(intent: Intent) {
        val data = intent.data
        if (data != null && data.scheme == "motoplay") {
            intent.data = null
            if (com.carlink.app.rides.Rides.onAuthRedirect(data)) { vm.ridesRequest.value = "rides"; return }
            if (data.host == "join") {
                val code = data.lastPathSegment ?: data.getQueryParameter("code")
                if (!code.isNullOrBlank()) vm.ridesRequest.value = "join:$code"
            }
            return
        }
        if (intent.getStringExtra("page") == PAGE_RIDES) {
            intent.removeExtra("page")
            vm.ridesRequest.value = if (com.carlink.app.rides.Rides.state.value.liveTrip != null) "live" else "rides"
        }
    }
    /** MotoPlay: the switcher's Map tile (over a running projection) and the bike starting open the ride map. */
    private fun consumeMap(intent: Intent) {
        if (intent.getStringExtra("page") != PAGE_MAP) return
        intent.removeExtra("page")
        vm.mapFromCar.value = Connection.get(this).state.value is com.carlink.core.connection.SessionState.Active
        // During a live trip the Map tile shows the riders; otherwise the ride map.
        if (com.carlink.app.rides.Rides.state.value.liveTrip != null) vm.ridesRequest.value = "live"
        else vm.mapRequested.value = true
    }

    /** The car tile in CarPlay / Android Auto opens Settings; the phone session keeps running. */
    private fun consumeCarSettings(intent: Intent) {
        if (intent.getStringExtra("page") != PAGE_SETTINGS) return
        intent.removeExtra("page")
        vm.settingsFromCar.value = true
    }

    /** A phone SystemEventReceiver identified; start its engine now that CarLink is in front. */
    /**
     * The CarPlay waiting screen's "Reset CarPlay Wi-Fi" opens Home with DiPlay's
     * page=wireless-recovery: stop the attempt and remove any Wi-Fi Direct group it left, so the
     * next Connect starts clean.
     */
    private fun consumeRecovery(intent: Intent) {
        if (intent.getStringExtra("page") != "wireless-recovery") return
        intent.removeExtra("page")
        Connection.get(this).stop()
        val app = applicationContext
        Thread({ com.carlink.core.engine.WifiDirectReset.removeGroup(app) }, "carlink-wifi-recovery").start()
    }

    private fun consumeAutoPhone(intent: Intent) {
        val kind = intent.getStringExtra(EXTRA_AUTO_PHONE_KIND)
            ?.let { runCatching { PhoneKind.valueOf(it) }.getOrNull() } ?: return
        val address = intent.getStringExtra(EXTRA_AUTO_PHONE_ADDRESS) ?: return
        val name = intent.getStringExtra(EXTRA_AUTO_PHONE_NAME)
        intent.removeExtra(EXTRA_AUTO_PHONE_KIND)
        Connection.onBluetoothPhone(this, address, kind, name)
    }

    companion object {
        const val EXTRA_AUTO_PHONE_ADDRESS = "com.carlink.app.extra.AUTO_PHONE_ADDRESS"
        const val EXTRA_AUTO_PHONE_KIND = "com.carlink.app.extra.AUTO_PHONE_KIND"
        const val EXTRA_AUTO_PHONE_NAME = "com.carlink.app.extra.AUTO_PHONE_NAME"
        private const val PREWARM_DELAY_MILLIS = 2_500L
        private const val UPDATE_CHECK_DELAY_MILLIS = 8_000L
        fun intent(context: Context): Intent = Intent(context, HomeActivity::class.java)

        /** DiPlay's page name for its settings, also used by CarPlay's "CarLink settings" menu button. */
        private const val PAGE_SETTINGS = "settings"

        /** MotoPlay: the ride map's page name. */
        private const val PAGE_MAP = "map"

        /** MotoPlay Rides (its notifications). */
        private const val PAGE_RIDES = "rides"

        fun ridesIntent(context: Context): Intent = intent(context).putExtra("page", PAGE_RIDES)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)

        /** MotoPlay: the ride map, over a running projection or from the background (switcher, BikeLink). */
        fun mapIntent(context: Context): Intent = intent(context).putExtra("page", PAGE_MAP)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)

        /** Settings over a running projection, for the engines' car tile (CarLinkApplication). */
        fun carSettingsIntent(context: Context): Intent = intent(context).putExtra("page", PAGE_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
    }
}
