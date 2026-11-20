package com.nishit.rtxbuttons

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.util.DisplayMetrics
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent

/** Performs the actions (back, swipes, taps, opening apps) on the phone. */
class ActionService : AccessibilityService() {

    private var currentApp: String? = null
    private var previousApp: String? = null
    private val launchable = HashMap<String, Boolean>()

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    override fun onInterrupt() {}

    /** Tracks the app in front so "Switch to last app" knows where to go. */
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg == packageName || pkg == currentApp || !isLaunchable(pkg)) return
        previousApp = currentApp
        currentApp = pkg
    }

    private fun isLaunchable(pkg: String): Boolean =
        launchable.getOrPut(pkg) { packageManager.getLaunchIntentForPackage(pkg) != null }

    fun doAction(act: Act): Boolean = when (act) {
        Act.NONE -> true
        Act.BACK -> performGlobalAction(GLOBAL_ACTION_BACK)
        Act.HOME -> performGlobalAction(GLOBAL_ACTION_HOME)
        Act.RECENTS -> performGlobalAction(GLOBAL_ACTION_RECENTS)
        Act.LAST_APP -> open(previousApp)
        Act.NOTIFICATIONS -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
        Act.SWIPE_LEFT -> swipe(0.8f, 0.5f, 0.2f, 0.5f)
        Act.SWIPE_RIGHT -> swipe(0.2f, 0.5f, 0.8f, 0.5f)
        Act.SWIPE_UP -> swipe(0.5f, 0.75f, 0.5f, 0.25f)
        Act.SWIPE_DOWN -> swipe(0.5f, 0.25f, 0.5f, 0.75f)
        Act.TAP_CENTER -> tap(0.5f, 0.5f)
        Act.OPEN_APP_A -> open(Prefs.appA(this))
        Act.OPEN_APP_B -> open(Prefs.appB(this))
    }

    @Suppress("DEPRECATION")
    private fun screen(): Pair<Int, Int> {
        val dm = DisplayMetrics()
        (getSystemService(WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(dm)
        return dm.widthPixels to dm.heightPixels
    }

    private fun swipe(x1: Float, y1: Float, x2: Float, y2: Float): Boolean {
        val (w, h) = screen()
        val p = Path().apply {
            moveTo(x1 * w, y1 * h)
            lineTo(x2 * w, y2 * h)
        }
        return dispatchGesture(
            GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(p, 0, 250))
                .build(),
            null, null
        )
    }

    private fun tap(x: Float, y: Float): Boolean {
        val (w, h) = screen()
        val p = Path().apply { moveTo(x * w, y * h) }
        return dispatchGesture(
            GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(p, 0, 60))
                .build(),
            null, null
        )
    }

    private fun open(pkg: String?): Boolean {
        if (pkg == null) return false
        val i = packageManager.getLaunchIntentForPackage(pkg) ?: return false
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        return try {
            startActivity(i)
            true
        } catch (e: Exception) {
            false
        }
    }

    companion object {
        @Volatile
        var instance: ActionService? = null

        fun perform(act: Act): Boolean {
            if (act == Act.NONE) return true
            return instance?.doAction(act) ?: false
        }
    }
}
