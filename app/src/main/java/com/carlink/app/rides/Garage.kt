package com.carlink.app.rides

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Calendar
import java.util.UUID

/** One entry of the bike log. [data]'s keys are the same on Android and iPhone (supabase `my_items`). */
data class LogItem(val id: String, val kind: String, val at: Long, val data: JSONObject, val deleted: Boolean = false, val dirty: Boolean = false) {
    fun num(key: String): Double? = data.optDoubleOrNull(key)
    fun text(key: String): String? = data.optStringOrNull(key)
    /** A ride's route. */
    val path: List<Pair<Double, Double>> get() = text("path")?.let(Polyline::decode) ?: emptyList()
}

/**
 * My bike: fuel, service, papers, the parked spot and solo rides. It lives on the phone, so it works
 * without signing in or signal; when signed in to Rides it also syncs between the rider's phones.
 */
object Garage {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var file: File? = null
    private lateinit var app: Context
    private var syncing = false

    private val _items = MutableStateFlow<List<LogItem>>(emptyList())
    /** Newest first, without deleted ones. */
    val items: StateFlow<List<LogItem>> = _items.asStateFlow()
    private var stored: List<LogItem> = emptyList()
    private var cursor: String? = null

    fun init(context: Context) {
        if (file != null) return
        app = context.applicationContext
        val f = File(app.filesDir, "motoplay_bike_log.json").also { file = it }
        runCatching {
            val json = JSONObject(f.readText())
            cursor = json.optStringOrNull("cursor")
            stored = json.getJSONArray("items").objects().map {
                LogItem(it.getString("id"), it.getString("kind"), it.getLong("at"), it.getJSONObject("data"), it.optBoolean("deleted"), it.optBoolean("dirty"))
            }
        }
        publish()
    }

    fun of(kind: String, list: List<LogItem> = items.value) = list.filter { it.kind == kind }
    val bike: LogItem? get() = of("bike").firstOrNull()
    val parked: LogItem? get() = of("park").firstOrNull()

    fun fills(list: List<LogItem> = items.value) = of("fuel", list).mapNotNull { f ->
        BikeMath.Fill(f.at, f.num("odo") ?: return@mapNotNull null, f.num("litres") ?: return@mapNotNull null, f.data.optBoolean("full", true))
    }

    /** The highest reading anyone typed: on the bike, at a fuel stop or at a service. */
    fun odometer(list: List<LogItem> = items.value): Double? =
        (of("bike", list) + of("fuel", list) + of("service", list)).mapNotNull { it.num("odo") }.maxOrNull()

    fun save(kind: String, data: JSONObject, id: String = UUID.randomUUID().toString(), at: Long = System.currentTimeMillis()) {
        stored = stored.filter { it.id != id } + LogItem(id, kind, at, data, dirty = true)
        changed()
    }

    fun saveBike(name: String, tank: Double?, odo: Double?) = save("bike", JSONObject().put("name", name)
        .put("tank", tank ?: JSONObject.NULL).put("odo", odo ?: JSONObject.NULL), id = bike?.id ?: UUID.randomUUID().toString())

    /** One parked spot at a time. */
    fun park(lat: Double, lng: Double) = save("park", JSONObject().put("lat", lat).put("lng", lng), id = parked?.id ?: UUID.randomUUID().toString())

    fun delete(id: String) {
        stored = stored.map { if (it.id == id) it.copy(deleted = true, dirty = true, data = JSONObject()) else it }
        changed()
    }

    private fun changed() { publish(); write(); Reminders.schedule(app); sync() }

    private fun publish() { _items.value = stored.filter { !it.deleted }.sortedByDescending { it.at } }

    private fun write() {
        val f = file ?: return
        val json = JSONObject().put("cursor", cursor ?: JSONObject.NULL).put("items", JSONArray(stored.map {
            JSONObject().put("id", it.id).put("kind", it.kind).put("at", it.at).put("data", it.data).put("deleted", it.deleted).put("dirty", it.dirty)
        }))
        val next = File(f.path + ".new")
        next.writeText(json.toString())
        if (!next.renameTo(f)) { f.writeText(json.toString()); next.delete() }
    }

    /** Send what changed here, then take what changed on the rider's other phone. */
    fun sync() {
        val api = Rides.apiOrNull()?.takeIf { it.session != null } ?: return
        if (syncing) return
        syncing = true
        scope.launch {
            var again = false
            runCatching {
                val before = cursor
                val sending = stored.filter { it.dirty }
                sending.chunked(50).forEach { part ->
                    api.call("POST", "/rest/v1/my_items?on_conflict=id", JSONArray(part.map {
                        JSONObject().put("id", it.id).put("kind", it.kind).put("at", Time.format(it.at)).put("data", it.data).put("deleted", it.deleted)
                    }).toString(), "resolution=merge-duplicates,return=minimal")
                }
                // Anything edited again while it was being sent stays marked.
                stored = stored.map { item -> if (sending.any { it === item }) item.copy(dirty = false) else item }
                val since = cursor?.let { "&updated_at=gte.${android.net.Uri.encode(it)}" } ?: ""
                val rows = api.select("my_items?select=*&order=updated_at.asc&limit=500$since").objects()
                val mine = stored.associateByTo(linkedMapOf()) { it.id }
                rows.forEach { r ->
                    val id = r.getString("id")
                    if (mine[id]?.dirty != true) mine[id] = LogItem(id, r.getString("kind"), Time.parse(r.getString("at")) ?: 0L,
                        r.optJSONObject("data") ?: JSONObject(), r.optBoolean("deleted"))
                    cursor = r.getString("updated_at")
                }
                stored = mine.values.toList()
                publish(); write(); Reminders.schedule(app)
                again = rows.size == 500 && cursor != before
            }
            syncing = false
            if (again) sync()
        }
    }

    /** Signing out takes the account's log off this phone; anything not sent yet stays. */
    fun onSignedOut() {
        stored = stored.filter { it.dirty }
        cursor = null
        publish(); write(); Reminders.schedule(app)
    }

    /** What needs doing: papers running out within 30 days, and service due by date or distance. */
    data class Due(val title: String, val days: Int?, val km: Int?) {
        val overdue get() = (days ?: 1) < 0 || (km ?: 1) < 0
    }

    fun due(list: List<LogItem> = items.value, now: Long = System.currentTimeMillis()): List<Due> {
        val odo = odometer(list)
        val papers = of("paper", list).mapNotNull { p ->
            val days = BikeMath.daysUntil(Time.parse(p.text("expires")) ?: return@mapNotNull null, now)
            if (days <= 30) Due(p.text("title") ?: "Paper", days, null) else null
        }
        // The newest entry of each kind of service counts; older ones are history.
        val services = of("service", list).sortedByDescending { it.at }.distinctBy { (it.text("title") ?: "").lowercase() }.mapNotNull { s ->
            val km = s.num("everyKm")?.let { every -> val done = s.num("odo"); if (odo != null && done != null) (done + every - odo).toInt() else null }
            val days = s.num("everyMonths")?.let { m ->
                BikeMath.daysUntil(Calendar.getInstance().apply { timeInMillis = s.at; add(Calendar.MONTH, m.toInt()) }.timeInMillis, now)
            }
            if ((km != null && km <= 300) || (days != null && days <= 14)) Due(s.text("title") ?: "Service", days?.takeIf { it <= 14 }, km?.takeIf { it <= 300 }) else null
        }
        return (papers + services).sortedBy { it.days ?: 0 }
    }
}
