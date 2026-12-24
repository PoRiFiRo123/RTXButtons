package com.carlink.app.rides

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.carlink.app.R
import com.carlink.app.ui.HomeActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

/**
 * Reminders that work with MotoPlay closed: half an hour before a trip, when the trip goes live
 * (checked from its start time on, every 10 minutes for two hours), and each morning for papers and
 * service that are due. Inexact alarms: no special permission, a few minutes late at worst.
 */
object Reminders {
    private const val PREFS = "motoplay_reminders"
    private const val ACTION_TRIP = "com.carlink.motoplay.TRIP_CHECK"
    private const val ACTION_DAILY = "com.carlink.motoplay.DAILY_CHECK"
    private const val HALF_HOUR = 30 * 60_000L
    private const val RECHECK = 10 * 60_000L
    private const val WINDOW = 2 * 3_600_000L

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Remember the coming trips (from every refresh), so alarms can be set again after a restart. */
    fun remember(context: Context, state: RidesState) {
        val me = state.me?.id
        val list = state.allTrips.filter { it.status == TripStatus.PLANNED && it.rsvps[me] != Rsvp.NO && it.startsAt > System.currentTimeMillis() - WINDOW }
            .sortedBy { it.startsAt }.take(10)
        prefs(context).edit().putString("trips", JSONArray(list.map {
            JSONObject().put("id", it.id).put("title", it.title).put("at", it.startsAt).put("meet", it.meet?.name ?: "")
        }).toString()).apply()
        schedule(context)
    }

    private fun trips(context: Context): List<JSONObject> =
        runCatching { JSONArray(prefs(context).getString("trips", "[]")).objects() }.getOrDefault(emptyList())

    /** The next moment to look at any trip: half an hour before, at the start, then every 10 minutes for two hours. */
    internal fun nextCheck(starts: List<Long>, now: Long): Long? = starts.mapNotNull { at ->
        when {
            now < at - HALF_HOUR -> at - HALF_HOUR
            now < at -> at
            now < at + WINDOW -> now + RECHECK
            else -> null
        }
    }.minOrNull()

    fun schedule(context: Context) {
        val now = System.currentTimeMillis()
        set(context, ACTION_TRIP, nextCheck(trips(context).map { it.getLong("at") }, now))
        val nine = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 9); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0)
            if (timeInMillis <= now) add(Calendar.DAY_OF_YEAR, 1)
        }.timeInMillis
        val bikeLog = Garage.items.value.any { it.kind == "paper" || it.kind == "service" }
        set(context, ACTION_DAILY, nine.takeIf { bikeLog })
    }

    private fun set(context: Context, action: String, at: Long?) {
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return
        val intent = PendingIntent.getBroadcast(context, action.hashCode(), Intent(context, ReminderReceiver::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        if (at == null) alarms.cancel(intent)
        else runCatching { alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent) }
    }

    internal suspend fun onAlarm(context: Context, action: String?) {
        Rides.init(context)
        when (action) {
            ACTION_TRIP -> checkTrips(context)
            ACTION_DAILY -> checkBike(context)
        }
        schedule(context)
    }

    private suspend fun checkTrips(context: Context) {
        val now = System.currentTimeMillis()
        val told = prefs(context).getStringSet("told", emptySet()).orEmpty()
        val nowTold = told.toMutableSet()
        for (trip in trips(context)) {
            val id = trip.getString("id"); val title = trip.getString("title"); val at = trip.getLong("at")
            if (now >= at - HALF_HOUR && now < at && "soon:$id" !in told) {
                val time = android.text.format.DateFormat.getTimeFormat(context).format(at)
                val meet = trip.optString("meet")
                notify(context, id.hashCode(), context.getString(R.string.carlink_remind_soon, title, time),
                    if (meet.isBlank()) context.getString(R.string.carlink_remind_soon_body) else context.getString(R.string.carlink_remind_soon_meet, meet))
                nowTold += "soon:$id"
            }
            if (now >= at - 60_000 && now < at + WINDOW && "live:$id" !in told && Rides.sharing.value?.tripId != id && Rides.isTripLive(id)) {
                notify(context, id.hashCode(), context.getString(R.string.carlink_remind_live, title), context.getString(R.string.carlink_remind_live_body))
                nowTold += "live:$id"
            }
        }
        val ids = trips(context).map { it.getString("id") }
        prefs(context).edit().putStringSet("told", nowTold.filter { t -> ids.any { t.endsWith(it) } }.toSet()).apply()
    }

    private fun checkBike(context: Context) {
        val due = Garage.due()
        // Once at a month, a week and a day, then daily once it is overdue; service when it comes into range.
        val now = due.filter { d -> d.days == null || d.days in setOf(30, 14, 7, 3, 1, 0) || d.days < 0 }
        if (now.isEmpty()) return
        notify(context, "bike".hashCode(), context.getString(R.string.carlink_remind_bike), now.joinToString("\n") { dueText(context, it) })
    }

    fun dueText(context: Context, due: Garage.Due): String = when {
        due.days != null && due.days < 0 -> context.getString(R.string.carlink_due_overdue_days, due.title, -due.days)
        due.days != null -> if (due.days == 0) context.getString(R.string.carlink_due_today, due.title)
            else context.resources.getQuantityString(R.plurals.carlink_due_days, due.days, due.title, due.days)
        due.km != null && due.km < 0 -> context.getString(R.string.carlink_due_overdue_km, due.title, -due.km)
        else -> context.getString(R.string.carlink_due_km, due.title, due.km ?: 0)
    }

    private fun notify(context: Context, id: Int, title: String, text: String) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        ShareService.ensureChannels(context)
        val open = PendingIntent.getActivity(context, 3, HomeActivity.ridesIntent(context), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        context.getSystemService(NotificationManager::class.java)?.notify(id, NotificationCompat.Builder(context, ShareService.CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.carlink_ic_two_wheeler).setContentTitle(title).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text)).setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true).setContentIntent(open).build())
    }
}

/** The reminder alarms, and setting them again after the phone restarts. */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            Garage.init(app); Reminders.schedule(app)
            return
        }
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
            try { withTimeoutOrNull(9_000) { Reminders.onAlarm(app, intent.action) } } finally {
                Reminders.schedule(app)
                pending.finish()
            }
        }
    }
}
