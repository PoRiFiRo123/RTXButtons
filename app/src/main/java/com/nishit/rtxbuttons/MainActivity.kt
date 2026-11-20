package com.nishit.rtxbuttons

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView

/** Settings screen: start/stop, live button log, and button → action mapping. */
class MainActivity : Activity() {

    private lateinit var status: TextView
    private lateinit var logView: TextView
    private lateinit var mapBox: LinearLayout
    private lateinit var appAButton: Button
    private lateinit var appBButton: Button
    private var shownKeys = emptyList<String>()

    private val pad by lazy { (16 * resources.displayMetrics.density).toInt() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        setContentView(ScrollView(this).apply { addView(root) })

        status = TextView(this).apply { textSize = 16f }
        root.addView(status)

        root.addView(button("Start listening") {
            askNotificationPermission()
            ButtonService.start(this)
            status.postDelayed({ refresh() }, 300)
        })
        root.addView(button("Stop") {
            stopService(Intent(this, ButtonService::class.java))
            status.postDelayed({ refresh() }, 300)
        })
        root.addView(button("Turn on accessibility (needed for actions)") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        root.addView(button("Reclaim buttons from music app") { ButtonService.reclaim(this) })

        root.addView(check("Test mode: show presses, don't run actions", Prefs.testMode(this)) {
            Prefs.setTestMode(this, it)
        })
        root.addView(check("Play silent audio so this app gets the buttons", Prefs.silent(this)) {
            Prefs.setSilent(this, it)
            ButtonService.reclaim(this)
        })
        root.addView(check("Start automatically when the phone boots", Prefs.autoStart(this)) {
            Prefs.setAutoStart(this, it)
        })

        root.addView(header("Last button presses"))
        logView = TextView(this).apply { typeface = Typeface.MONOSPACE; textSize = 13f }
        root.addView(logView)

        root.addView(header("Apps for \"Open app A / B\""))
        appAButton = button("") { pickApp(true) }
        appBButton = button("") { pickApp(false) }
        root.addView(appAButton)
        root.addView(appBButton)

        root.addView(header("Button → action"))
        root.addView(TextView(this).apply {
            text = "Left: short press. Right: long press (hold ~0.6 s). " +
                "A new button shows up here after you press it once."
        })
        mapBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(mapBox)
    }

    override fun onResume() {
        super.onResume()
        KeyBus.listener = { runOnUiThread { refresh() } }
        refresh()
    }

    override fun onPause() {
        super.onPause()
        KeyBus.listener = null
    }

    private fun refresh() {
        val listening = if (ButtonService.running) "ON" else "OFF"
        val a11y = if (ActionService.instance != null) "ON" else "OFF"
        status.text = "Listening: $listening    Accessibility: $a11y"
        logView.text = if (KeyBus.log.isEmpty()) "(press a handlebar button)" else KeyBus.log.joinToString("\n")
        appAButton.text = "App A: ${appLabel(Prefs.appA(this))}"
        appBButton.text = "App B: ${appLabel(Prefs.appB(this))}"
        val keys = Prefs.keys(this)
        if (keys != shownKeys) buildMap(keys)
    }

    private fun buildMap(keys: List<String>) {
        shownKeys = keys
        mapBox.removeAllViews()
        val labels = Act.entries.map { it.label }
        for (key in keys) {
            mapBox.addView(TextView(this).apply {
                text = pretty(key)
                setTypeface(typeface, Typeface.BOLD)
                setPadding(0, pad, 0, 0)
            })
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (long in listOf(false, true)) {
                val sp = Spinner(this)
                sp.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, labels)
                sp.setSelection(Prefs.action(this, key, long).ordinal, false)
                sp.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                    override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                        Prefs.setAction(this@MainActivity, key, long, Act.entries[pos])
                    }

                    override fun onNothingSelected(p: AdapterView<*>?) {}
                }
                row.addView(sp, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            }
            mapBox.addView(row)
        }
    }

    private fun pretty(key: String) = when (key) {
        "MEDIA_PLAY_PAUSE" -> "Play/Pause"
        "MEDIA_NEXT" -> "Next track"
        "MEDIA_PREVIOUS" -> "Previous track"
        "MEDIA_PLAY" -> "Play"
        "MEDIA_PAUSE" -> "Pause"
        "HEADSETHOOK" -> "Call / headset button"
        else -> key
    }

    @Suppress("DEPRECATION")
    private fun pickApp(slotA: Boolean) {
        val pm = packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(launcher, 0)
            .map { it.loadLabel(pm).toString() to it.activityInfo.packageName }
            .distinctBy { it.second }
            .sortedBy { it.first.lowercase() }
        AlertDialog.Builder(this)
            .setTitle(if (slotA) "Choose app A" else "Choose app B")
            .setItems(apps.map { it.first }.toTypedArray()) { _, which ->
                Prefs.setApp(this, slotA, apps[which].second)
                refresh()
            }
            .show()
    }

    private fun appLabel(pkg: String?): String {
        if (pkg == null) return "not set (tap to choose)"
        return try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
        } catch (e: PackageManager.NameNotFoundException) {
            pkg
        }
    }

    private fun askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    private fun button(text: String, onClick: () -> Unit) = Button(this).apply {
        this.text = text
        setOnClickListener { onClick() }
    }

    private fun check(text: String, value: Boolean, onChange: (Boolean) -> Unit) = CheckBox(this).apply {
        this.text = text
        isChecked = value
        setOnCheckedChangeListener { _, v -> onChange(v) }
    }

    private fun header(text: String) = TextView(this).apply {
        this.text = text
        textSize = 18f
        setTypeface(typeface, Typeface.BOLD)
        setPadding(0, pad * 3 / 2, 0, pad / 2)
    }
}
