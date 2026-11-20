package com.nishit.rtxbuttons

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Starts listening automatically after the phone restarts. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED && Prefs.autoStart(context)) {
            try {
                ButtonService.start(context)
            } catch (_: Exception) {
                // Some phones block this; open the app once after a reboot instead.
            }
        }
    }
}
