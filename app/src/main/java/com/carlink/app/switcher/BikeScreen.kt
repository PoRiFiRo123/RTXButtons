package com.carlink.app.switcher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.os.Build
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import com.carlink.app.R
import com.carlink.app.rides.RidePrefs
import com.carlink.app.settings.RideGuard
import java.util.Calendar

/**
 * MotoPlay: the touch lock, for rain and gloves. A clear window over the projection swallows every
 * touch until the chip at the bottom is held for a second; the RTX's buttons keep working. It ends
 * with the projection.
 */
object TouchLock {
    @SuppressLint("StaticFieldLeak")
    private var view: LockView? = null

    val on: Boolean get() = view != null

    fun lock(app: Context) {
        if (view != null) return
        val windows = app.getSystemService(WindowManager::class.java) ?: return
        val lock = LockView(app) { unlock(app) }
        val params = WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, overlayWindowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT).apply {
            title = "MotoPlay touch lock"
            if (Build.VERSION.SDK_INT >= 28) layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        runCatching { windows.addView(lock, params); view = lock }.onFailure { Log.w("CarLink-Switcher", "cannot lock touches", it) }
    }

    fun unlock(app: Context) {
        val current = view ?: return
        view = null
        runCatching { app.getSystemService(WindowManager::class.java).removeViewImmediate(current) }
    }

    @SuppressLint("ViewConstructor")
    private class LockView(context: Context, private val onUnlock: () -> Unit) : View(context) {
        private val unit = resources.displayMetrics.density
        private val label = context.getString(R.string.carlink_lock_hold)
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(200, 20, 20, 22) }
        private val done = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(255, 159, 10) }
        private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; textAlign = Paint.Align.CENTER; textSize = 18 * unit; typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        private val chip = RectF()
        private val part = RectF()
        private var heldSince = 0L

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            val half = ink.measureText(label) / 2 + 28 * unit
            val bottom = h - 48 * unit
            chip.set(w / 2f - half, bottom - 56 * unit, w / 2f + half, bottom)
        }

        override fun onDraw(canvas: Canvas) {
            val r = chip.height() / 2
            canvas.drawRoundRect(chip, r, r, fill)
            if (heldSince > 0) {
                val share = ((System.currentTimeMillis() - heldSince) / HOLD_MS.toFloat()).coerceIn(0f, 1f)
                part.set(chip.left, chip.top, chip.left + chip.width() * share, chip.bottom)
                canvas.drawRoundRect(part, r, r, done)
                if (share >= 1f) { heldSince = 0; post(onUnlock) } else postInvalidateOnAnimation()
            }
            canvas.drawText(label, chip.centerX(), chip.centerY() - (ink.ascent() + ink.descent()) / 2, ink)
        }

        @SuppressLint("ClickableViewAccessibility") // Holding is the point; a click must not unlock.
        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> heldSince = if (chip.contains(event.x, event.y)) System.currentTimeMillis() else 0
                MotionEvent.ACTION_MOVE -> if (!chip.contains(event.x, event.y)) heldSince = 0
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> heldSince = 0
            }
            invalidate()
            return true
        }
    }

    private const val HOLD_MS = 1_000L
}

/**
 * MotoPlay: full brightness for the sun. While a projection is in front between 7 and 18 h, an empty
 * window asks for the brightest screen; it steps back when the phone gets hot (RideGuard) and ends
 * with the projection. The phone's own brightness setting is never touched.
 */
object SunlightScreen {
    @SuppressLint("StaticFieldLeak")
    private var view: View? = null

    fun update(app: Context, projectionInFront: Boolean) {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val on = projectionInFront && RidePrefs.sunlight(app) && hour in 7..17 && RideGuard.status.value.heat == RideGuard.Heat.NORMAL
        val windows = app.getSystemService(WindowManager::class.java) ?: return
        val current = view
        if (on && current == null) {
            val params = WindowManager.LayoutParams(1, 1, overlayWindowType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE, PixelFormat.TRANSLUCENT).apply {
                screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_FULL
                title = "MotoPlay sunlight"
            }
            val dot = View(app)
            runCatching { windows.addView(dot, params); view = dot }
        } else if (!on && current != null) {
            view = null
            runCatching { windows.removeViewImmediate(current) }
        }
    }
}
