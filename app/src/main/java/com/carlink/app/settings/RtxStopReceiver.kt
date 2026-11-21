package com.carlink.app.settings

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.carlink.core.connection.Connection
import com.carlink.core.diagnostics.EventLog

/**
 * MotoPlay: ends the running session when the driver presses Play/Pause four times quickly on the
 * TVS RTX. Sent by the CarPlay engine (`RtxKnobMode`, main process) and the Android Auto engine
 * (`RtxKnobAa`, ":aa"); not exported, so only MotoPlay itself can send it. Same as Disconnect:
 * the automatic reconnect pauses.
 */
class RtxStopReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        EventLog.add("CarLink", "RTX bike buttons: stop")
        Connection.get(context).disconnect()
    }

    companion object {
        const val ACTION = "com.carlink.motoplay.RTX_STOP"
    }
}
