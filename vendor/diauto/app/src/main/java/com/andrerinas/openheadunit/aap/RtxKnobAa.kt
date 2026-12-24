package com.andrerinas.openheadunit.aap

// CarLink: MotoPlay RTX knob mode for Android Auto (docs/VENDOR_CHANGES.md).

import android.content.Context
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import com.andrerinas.openheadunit.connection.CommManager
import com.andrerinas.openheadunit.utils.AppLog
import java.io.File

/**
 * TVS Apache RTX handlebar control in Android Auto.
 *
 * The bike sends only Next, Previous and Play/Pause (on a long press of its switches). In knob mode
 * they drive Android Auto's rotary focus instead of the music:
 *
 * - Next: rotate forward (focus moves to the next item)
 * - Previous: rotate back
 * - Play/Pause once: select
 * - Play/Pause twice quickly: back
 * - Play/Pause three times quickly: Android Auto home
 * - Play/Pause four or more times quickly: stop Android Auto (MotoPlay's [STOP_ACTION] receiver)
 *
 * While MotoPlay shares a live trip, Play/Pause followed at once by Next sends "Regroup" to the group
 * and by Previous "Fuel stop" ([RIDE_ACTION]), as in the CarPlay engine.
 *
 * The rotary keycode (65536) is always announced in service discovery ([KeyCode.supported]), and
 * [AapTransport.send] turns SOFT_LEFT/SOFT_RIGHT into a scroll-wheel step.
 * MotoPlay's settings turn the mode off with the shared marker file (same as the CarPlay engine).
 * During a call the keys keep their normal meaning.
 */
internal object RtxKnobAa {
    private const val OFF_MARKER = "rtx_knob_off"
    private const val MULTI_PRESS_MS = 700L
    private const val SOURCE = "rtx-knob"

    private val handler = Handler(Looper.getMainLooper())
    private var presses = 0
    private var pressManager: CommManager? = null
    private var pressContext: Context? = null

    /** Same action as the CarPlay engine's RtxKnobMode.STOP_ACTION; MotoPlay's main process ends the session. */
    private const val STOP_ACTION = "com.carlink.motoplay.RTX_STOP"
    /** Same marker and action as the CarPlay engine's ride messages. */
    private const val RIDE_MARKER = "rtx_ride_chords"
    private const val RIDE_ACTION = "com.carlink.motoplay.RTX_RIDE"
    private val finish = Runnable { finishPresses() }

    private fun enabled(context: Context): Boolean = !File(context.filesDir, OFF_MARKER).exists()

    private fun inCall(context: Context): Boolean =
        (context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager)?.mode
            .let { it != null && it != AudioManager.MODE_NORMAL }

    /** Returns true when [keyCode] was used for the knob and must not reach Android Auto as a media key. */
    fun handle(context: Context, keyCode: Int, commManager: CommManager): Boolean {
        if (!enabled(context) || inCall(context)) return false
        when (keyCode) {
            KeyEvent.KEYCODE_MEDIA_NEXT -> {
                val app = context.applicationContext
                handler.post { if (!rideMessage(app, "regroup")) click(commManager, KeyEvent.KEYCODE_SOFT_RIGHT, "forward") }
            }
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                val app = context.applicationContext
                handler.post { if (!rideMessage(app, "fuel")) click(commManager, KeyEvent.KEYCODE_SOFT_LEFT, "back") }
            }
            KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK -> {
                val appContext = context.applicationContext
                handler.post { pressContext = appContext; countPress(commManager) }
            }
            else -> return false
        }
        return true
    }

    private fun rideMessage(context: Context, kind: String): Boolean {
        if (presses != 1 || !File(context.filesDir, RIDE_MARKER).exists()) return false
        presses = 0
        pressManager = null
        handler.removeCallbacks(finish)
        context.sendBroadcast(android.content.Intent(RIDE_ACTION).setPackage(context.packageName).putExtra("kind", kind))
        AppLog.i("RtxKnob: ride message $kind")
        return true
    }

    private fun click(commManager: CommManager, keyCode: Int, name: String) {
        // A fresh down time per press, so the key de-duplication never merges two real presses.
        val downTime = SystemClock.uptimeMillis()
        commManager.sendKey(keyCode, true, downTime, SOURCE)
        commManager.sendKey(keyCode, false, downTime, SOURCE)
        AppLog.i("RtxKnob: $name")
    }

    private fun countPress(commManager: CommManager) {
        if (pressManager !== commManager) presses = 0
        pressManager = commManager
        presses++
        handler.removeCallbacks(finish)
        handler.postDelayed(finish, MULTI_PRESS_MS)
    }

    private fun finishPresses() {
        val commManager = pressManager ?: return
        val count = presses
        presses = 0
        pressManager = null
        when (count) {
            1 -> click(commManager, KeyEvent.KEYCODE_DPAD_CENTER, "select")
            2 -> click(commManager, KeyEvent.KEYCODE_BACK, "back (2 presses)")
            3 -> click(commManager, KeyEvent.KEYCODE_HOME, "home (3 presses)")
            else -> pressContext?.let { context ->
                context.sendBroadcast(android.content.Intent(STOP_ACTION).setPackage(context.packageName))
                AppLog.i("RtxKnob: stop requested ($count presses)")
            }
        }
    }
}
