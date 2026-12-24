package com.carlink.app.settings

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.carlink.app.R
import com.carlink.app.rides.AlertKind
import com.carlink.app.rides.Rides
import com.carlink.app.rides.Speaker
import com.carlink.app.switcher.RiderStrip
import com.carlink.core.diagnostics.EventLog

/**
 * MotoPlay: ride messages from the RTX's handlebar, during a trip this phone shares: Play/Pause then
 * Next sends Regroup, Play/Pause then Previous sends Fuel stop. Sent by the CarPlay engine
 * (`RtxKnobMode`) and the Android Auto engine (`RtxKnobAa`); not exported. It says what was sent.
 */
class RideButtonReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        Rides.init(context)
        val share = Rides.sharing.value ?: return
        val fuel = intent.getStringExtra("kind") == "fuel"
        EventLog.add("CarLink", "RTX bike buttons: ${if (fuel) "fuel stop" else "regroup"}")
        Rides.sendAlert(share.groupId, share.tripId, if (fuel) AlertKind.FUEL else AlertKind.REGROUP) { ok ->
            val text = context.getString(if (!ok) R.string.carlink_buttons_failed else if (fuel) R.string.carlink_buttons_fuel else R.string.carlink_buttons_regroup)
            Speaker.say(context, text)
            RiderStrip.flash(text)
        }
    }

    companion object {
        const val ACTION = "com.carlink.motoplay.RTX_RIDE"
    }
}
