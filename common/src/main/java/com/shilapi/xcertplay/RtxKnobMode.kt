package com.shilapi.xcertplay

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.shilapi.xcertplay.airplay.AirPlayKnobState
import com.shilapi.xcertplay.airplay.CarPlayMediaButton
import com.shilapi.xcertplay.orchestration.CarPlayController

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
 *
 * During a call the keys keep their normal meaning, so answering and hanging up still work.
 */
internal object RtxKnobMode {
    private const val TAG = "DiPlay-RtxKnob"
    private const val PREFS = "rtx_knob"
    private const val KEY_ENABLED = "enabled"

    /** Gap that still counts as the same multi-press. The bike's long press makes each press slow. */
    private const val MULTI_PRESS_MS = 700L

    private val handler = Handler(Looper.getMainLooper())
    private var presses = 0
    private var pressController: CarPlayController? = null
    private val finish = Runnable { finishPresses() }

    fun enabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, true)

    fun setEnabled(context: Context, value: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, value).apply()
    }

    /**
     * Uses a CarPlay media key for the knob. Returns true when the key was taken, so the caller
     * must not also send it to CarPlay as a music key.
     */
    fun handle(context: Context?, index: Int, controller: CarPlayController?): Boolean {
        if (context == null || controller == null || !enabled(context) || inCall(context)) return false
        when (index) {
            CarPlayMediaButton.NEXT -> handler.post { rotate(controller, 1) }
            CarPlayMediaButton.PREVIOUS -> handler.post { rotate(controller, -1) }
            CarPlayMediaButton.PLAY, CarPlayMediaButton.PAUSE, CarPlayMediaButton.PLAY_PAUSE ->
                handler.post { countPress(controller) }
            else -> return false
        }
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
