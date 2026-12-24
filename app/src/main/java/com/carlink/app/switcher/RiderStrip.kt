package com.carlink.app.switcher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView
import com.carlink.app.rides.RidePrefs

/**
 * MotoPlay: one line over CarPlay / Android Auto during a shared ride: the nearest rider and how far,
 * and for a few seconds each new alert. Touches pass through it. [SwitcherController] says when a
 * projection is in front; ShareService feeds the text.
 */
object RiderStrip {
    private const val FLASH_MS = 8_000L
    private val main = Handler(Looper.getMainLooper())
    @SuppressLint("StaticFieldLeak") // An overlay window's view, on the application context.
    private var view: TextView? = null
    private var context: Context? = null
    private var allowed = false
    private var line: String? = null
    private var alert: String? = null
    private val endFlash = Runnable { alert = null; update() }

    /** The projection came to the front or left it. */
    fun setVisible(app: Context, visible: Boolean) { context = app.applicationContext; allowed = visible; update() }

    fun show(text: String?) { main.post { line = text; update() } }

    fun flash(text: String) {
        main.post {
            alert = text
            main.removeCallbacks(endFlash)
            main.postDelayed(endFlash, FLASH_MS)
            update()
        }
    }

    fun clear() { main.post { line = null; alert = null; main.removeCallbacks(endFlash); update() } }

    private fun update() {
        val app = context ?: return
        val text = (alert ?: line)?.takeIf { allowed && RidePrefs.strip(app) }
        if (text == null) return remove()
        val current = view ?: add(app) ?: return
        current.text = text
        (current.background as? GradientDrawable)?.setColor(if (alert != null) Color.rgb(214, 96, 0) else Color.argb(204, 20, 20, 22))
    }

    private fun add(app: Context): TextView? {
        val windows = app.getSystemService(WindowManager::class.java) ?: return null
        val unit = app.resources.displayMetrics.density
        val text = TextView(app).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding((18 * unit).toInt(), (8 * unit).toInt(), (18 * unit).toInt(), (8 * unit).toInt())
            background = GradientDrawable().apply { cornerRadius = 100 * unit }
        }
        val params = WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, overlayWindowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = (10 * unit).toInt()
            // Android 12+ lets touches through an overlay only up to this opacity.
            alpha = 0.8f
            title = "MotoPlay riders"
        }
        return runCatching { windows.addView(text, params); text }
            .onFailure { Log.w("CarLink-Switcher", "cannot show the riders strip", it) }.getOrNull().also { view = it }
    }

    private fun remove() {
        val current = view ?: return
        view = null
        runCatching { context?.getSystemService(WindowManager::class.java)?.removeViewImmediate(current) }
    }
}

@Suppress("DEPRECATION")
internal val overlayWindowType: Int get() = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    else WindowManager.LayoutParams.TYPE_PHONE
