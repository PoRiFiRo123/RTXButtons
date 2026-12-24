package com.shilapi.xcertplay

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.shilapi.xcertplay.airplay.AirPlayKnobState
import com.shilapi.xcertplay.airplay.CarPlayMediaButton
import com.shilapi.xcertplay.orchestration.CarPlayController

// CarLink: MotoPlay RTX knob mode (docs/VENDOR_CHANGES.md).
/**
 * TVS Apache RTX handlebar control.
 *
 * The bike sends the phone only three media keys, on a long press of its switches: Next, Previous
 * and Play/Pause. In knob mode they drive CarPlay's rotary-knob focus instead of music:
 *
 * - Next: move the focus forward
 * - Previous: move the focus back
 * - Play/Pause once: select
 * - Play/Pause twice quickly: back
 * - Play/Pause three times quickly: CarPlay home
 * - Play/Pause four or more times quickly: stop CarPlay (MotoPlay's [STOP_ACTION] receiver)
 *
 * While MotoPlay shares a live trip ([RIDE_MARKER] exists), Play/Pause followed at once by Next sends
 * "Regroup" to the group and by Previous "Fuel stop" ([RIDE_ACTION] receiver) instead.
 *
 * During a call the keys keep their normal meaning, so answering and hanging up still work.
 * MotoPlay's settings turn it off by creating [OFF_MARKER] in the app's files directory, a check
 * that works across processes (the Android Auto engine runs in ":aa").
 */
internal object RtxKnobMode {
    private const val TAG = "DiPlay-RtxKnob"
    /** Shared with MotoPlay's settings and the Android Auto engine; present = knob mode off. */
    const val OFF_MARKER = "rtx_knob_off"

    /** Gap that still counts as the same multi-press. The bike's long press makes each press slow. */
    private const val MULTI_PRESS_MS = 700L

    private val handler = Handler(Looper.getMainLooper())
    private var presses = 0
    private var pressController: CarPlayController? = null
    private var pressContext: Context? = null

    /** Broadcast to MotoPlay's main process, which ends the session; shared with the Android Auto engine. */
    const val STOP_ACTION = "com.carlink.motoplay.RTX_STOP"
    /** Ride messages: the marker file MotoPlay keeps while a trip is shared, and the broadcast; shared with Android Auto. */
    private const val RIDE_MARKER = "rtx_ride_chords"
    private const val RIDE_ACTION = "com.carlink.motoplay.RTX_RIDE"
    private val finish = Runnable { finishPresses() }

    fun enabled(context: Context): Boolean = !java.io.File(context.filesDir, OFF_MARKER).exists()

    /**
     * Uses a CarPlay media key for the knob. Returns true when the key was taken, so the caller
     * must not also send it to CarPlay as a music key.
     */
    fun handle(context: Context?, index: Int, controller: CarPlayController?): Boolean {
        if (context == null || controller == null || !enabled(context) || inCall(context)) return false
        when (index) {
            CarPlayMediaButton.NEXT -> { val app = context.applicationContext; handler.post { if (!rideMessage(app, "regroup")) rotate(controller, 1) } }
            CarPlayMediaButton.PREVIOUS -> { val app = context.applicationContext; handler.post { if (!rideMessage(app, "fuel")) rotate(controller, -1) } }
            CarPlayMediaButton.PLAY, CarPlayMediaButton.PAUSE, CarPlayMediaButton.PLAY_PAUSE -> {
                val appContext = context.applicationContext
                handler.post { pressContext = appContext; countPress(controller) }
            }
            else -> return false
        }
        return true
    }

    /** Play/Pause just before this key, during a shared trip: a message to the group, not a knob step. */
    private fun rideMessage(context: Context, kind: String): Boolean {
        if (presses != 1 || !java.io.File(context.filesDir, RIDE_MARKER).exists()) return false
        presses = 0
        pressController = null
        handler.removeCallbacks(finish)
        context.sendBroadcast(android.content.Intent(RIDE_ACTION).setPackage(context.packageName).putExtra("kind", kind))
        note("ride message $kind")
        return true
    }

    private fun rotate(controller: CarPlayController, delta: Int) {
        val sent = controller.sendKnob(AirPlayKnobState(wheel = delta), true)
        note("knob ${if (delta > 0) "forward" else "back"} sent=$sent")
    }

    private fun countPress(controller: CarPlayController) {
        if (pressController !== controller) presses = 0
        pressController = controller
        presses++
        handler.removeCallbacks(finish)
        handler.postDelayed(finish, MULTI_PRESS_MS)
    }

    private fun finishPresses() {
        val controller = pressController ?: return
        val count = presses
        presses = 0
        pressController = null
        if (count >= 4) {
            val context = pressContext ?: return
            context.sendBroadcast(android.content.Intent(STOP_ACTION).setPackage(context.packageName))
            note("stop requested ($count presses)")
            return
        }
        val (name, state) = when (count) {
            1 -> "select" to AirPlayKnobState(select = true)
            2 -> "back" to AirPlayKnobState(back = true)
            else -> "home" to AirPlayKnobState(home = true)
        }
        val sent = controller.sendKnob(state, true)
        note("knob $name ($count press) sent=$sent")
    }

    private fun note(message: String) {
        Log.i(TAG, message)
        WheelKeyLog.note("RTX $message")
    }
}
