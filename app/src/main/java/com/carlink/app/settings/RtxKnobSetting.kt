package com.carlink.app.settings

import android.content.Context
import java.io.File

/**
 * MotoPlay: the TVS RTX knob-mode switch. Both engines read it on every key (the CarPlay engine's
 * `RtxKnobMode` in the main process, the Android Auto engine's `RtxKnobAa` in ":aa"), so it is a
 * marker file in the app's files directory rather than a SharedPreferences value, which each
 * process would cache. Present = knob mode off. On by default.
 */
object RtxKnobSetting {
    private const val OFF_MARKER = "rtx_knob_off"

    fun enabled(context: Context): Boolean = !File(context.filesDir, OFF_MARKER).exists()

    fun setEnabled(context: Context, enabled: Boolean) {
        val marker = File(context.filesDir, OFF_MARKER)
        if (enabled) marker.delete() else marker.createNewFile()
    }
}
