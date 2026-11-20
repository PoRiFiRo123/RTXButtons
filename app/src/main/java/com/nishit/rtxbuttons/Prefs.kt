package com.nishit.rtxbuttons

import android.content.Context
import android.content.SharedPreferences

/** Everything a handlebar button can be set to do. */
enum class Act(val label: String) {
    NONE("Do nothing"),
    BACK("Back"),
    HOME("Home"),
    RECENTS("Recent apps"),
    LAST_APP("Switch to last app"),
    NOTIFICATIONS("Notification shade"),
    SWIPE_LEFT("Swipe left (next page)"),
    SWIPE_RIGHT("Swipe right (previous page)"),
    SWIPE_UP("Swipe up (scroll down)"),
    SWIPE_DOWN("Swipe down (scroll up)"),
    TAP_CENTER("Tap centre of screen"),
    OPEN_APP_A("Open app A"),
    OPEN_APP_B("Open app B");

    companion object {
        fun from(name: String?): Act = entries.firstOrNull { it.name == name } ?: NONE
    }
}

object Prefs {
    private fun sp(c: Context): SharedPreferences =
        c.getSharedPreferences("rtx", Context.MODE_PRIVATE)

    /** Buttons shown in the list even before they have been pressed. */
    private val SEED = listOf(
        "MEDIA_PLAY_PAUSE", "MEDIA_NEXT", "MEDIA_PREVIOUS",
        "MEDIA_PLAY", "MEDIA_PAUSE", "HEADSETHOOK"
    )

    /** Starting setup; change it all in the app. */
    private val DEFAULTS = mapOf(
        "MEDIA_NEXT_short" to Act.SWIPE_LEFT,
        "MEDIA_PREVIOUS_short" to Act.SWIPE_RIGHT,
        "MEDIA_PLAY_PAUSE_short" to Act.LAST_APP,
        "MEDIA_PLAY_short" to Act.LAST_APP,
        "MEDIA_PAUSE_short" to Act.LAST_APP,
        "HEADSETHOOK_short" to Act.LAST_APP,
        "MEDIA_PLAY_PAUSE_long" to Act.HOME,
        "MEDIA_PLAY_long" to Act.HOME,
        "MEDIA_PAUSE_long" to Act.HOME
    )

    private fun slot(key: String, long: Boolean) = "${key}_${if (long) "long" else "short"}"

    fun action(c: Context, key: String, long: Boolean): Act {
        val k = slot(key, long)
        val saved = sp(c).getString("map_$k", null) ?: return DEFAULTS[k] ?: Act.NONE
        return Act.from(saved)
    }

    fun setAction(c: Context, key: String, long: Boolean, act: Act) {
        sp(c).edit().putString("map_${slot(key, long)}", act.name).apply()
    }

    fun keys(c: Context): List<String> {
        val seen = sp(c).getStringSet("seen", emptySet()) ?: emptySet()
        return (SEED + seen.sorted()).distinct()
    }

    fun markSeen(c: Context, key: String) {
        val seen = HashSet(sp(c).getStringSet("seen", emptySet()) ?: emptySet())
        if (seen.add(key)) sp(c).edit().putStringSet("seen", seen).apply()
    }

    fun appA(c: Context): String? = sp(c).getString("appA", null)
    fun appB(c: Context): String? = sp(c).getString("appB", null)
    fun setApp(c: Context, slotA: Boolean, pkg: String) {
        sp(c).edit().putString(if (slotA) "appA" else "appB", pkg).apply()
    }

    fun silent(c: Context) = sp(c).getBoolean("silent", true)
    fun setSilent(c: Context, v: Boolean) = sp(c).edit().putBoolean("silent", v).apply()

    fun testMode(c: Context) = sp(c).getBoolean("test", false)
    fun setTestMode(c: Context, v: Boolean) = sp(c).edit().putBoolean("test", v).apply()

    fun autoStart(c: Context) = sp(c).getBoolean("autostart", true)
    fun setAutoStart(c: Context, v: Boolean) = sp(c).edit().putBoolean("autostart", v).apply()
}

/** Recent button presses, shown live in the app. Main thread only. */
object KeyBus {
    val log = ArrayDeque<String>()
    var listener: (() -> Unit)? = null

    fun post(line: String) {
        log.addFirst(line)
        while (log.size > 12) log.removeLast()
        listener?.invoke()
    }
}
