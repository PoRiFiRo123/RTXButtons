package com.carlink.app.rides

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

enum class Role { OWNER, ADMIN, RIDER;
    val canManage get() = this != RIDER
    companion object { fun of(s: String?) = entries.firstOrNull { it.name.equals(s, true) } ?: RIDER }
}

enum class TripStatus { PLANNED, LIVE, DONE;
    companion object { fun of(s: String?) = entries.firstOrNull { it.name.equals(s, true) } ?: PLANNED }
}

enum class Rsvp(val wire: String) { GOING("going"), MAYBE("maybe"), NO("no");
    companion object { fun of(s: String?) = entries.firstOrNull { it.wire == s } }
}

enum class AlertKind(val wire: String) { REGROUP("regroup"), FUEL("fuel"), BEHIND("behind"), STOP("stop"), CUSTOM("custom");
    companion object { fun of(s: String?) = entries.firstOrNull { it.wire == s } ?: CUSTOM }
}

data class Place(val name: String, val lat: Double?, val lng: Double?) {
    val hasPoint get() = lat != null && lng != null
    fun toJson(): JSONObject = JSONObject().put("name", name).put("lat", lat ?: JSONObject.NULL).put("lng", lng ?: JSONObject.NULL)
    companion object {
        fun from(json: JSONObject) = Place(json.optString("name"), json.optDoubleOrNull("lat"), json.optDoubleOrNull("lng"))
    }
}

data class Profile(val id: String, val name: String, val bike: String?, val upi: String? = null)

data class Group(val id: String, val name: String, val description: String?, val icon: String, val inviteCode: String,
                 val role: Role, val members: Int)

data class Member(val userId: String, val name: String, val bike: String?, val role: Role, val upi: String? = null)

data class Trip(
    val id: String, val groupId: String, val title: String, val notes: String?, val startsAt: Long,
    val meet: Place?, val dest: Place?, val stops: List<Place>, val status: TripStatus,
    val startedAt: Long?, val endedAt: Long?, val createdBy: String?,
    val rsvps: Map<String, Rsvp> = emptyMap(),
    /** The rider in front and the one at the back, chosen by the organisers. */
    val leadId: String? = null, val sweepId: String? = null,
) {
    /** The route's places with a point, in riding order. */
    val route: List<Place> get() = (listOfNotNull(meet) + stops + listOfNotNull(dest)).filter { it.hasPoint }
    val going get() = rsvps.values.count { it == Rsvp.GOING }
}

data class RiderPosition(val userId: String, val groupId: String, val name: String, val lat: Double, val lng: Double,
                         val speedMs: Float?, val heading: Float?, val tripId: String?, val shareUntil: Long?, val updatedAt: Long) {
    val kmh get() = ((speedMs ?: 0f) * 3.6f).coerceAtLeast(0f)
    fun ageSeconds(now: Long = System.currentTimeMillis()) = ((now - updatedAt) / 1000).coerceAtLeast(0)
    /** No update for two minutes: the map shows "last seen" instead of a speed. */
    fun stale(now: Long = System.currentTimeMillis()) = ageSeconds(now) > STALE_SECONDS
    companion object { const val STALE_SECONDS = 120 }
}

data class RideAlert(val id: Long, val groupId: String, val tripId: String?, val userId: String, val name: String,
                     val kind: AlertKind, val text: String?, val createdAt: Long)

data class RiderStat(val userId: String, val name: String, val distanceKm: Double, val movingMin: Double, val topKmh: Double, val points: Int)

enum class HazardKind(val wire: String) {
    POTHOLE("pothole"), GRAVEL("gravel"), WATER("water"), ACCIDENT("accident"), ROADWORK("roadwork"), ANIMALS("animals"), CHECKPOINT("checkpoint");
    companion object { fun of(s: String?) = entries.firstOrNull { it.wire == s } }
}

/** Something on the road a rider reported; the group sees it for 12 hours. */
data class Hazard(val id: Long, val groupId: String, val userId: String, val kind: HazardKind, val lat: Double, val lng: Double, val createdAt: Long)

/** A shared cost of a trip, split equally between [shares]. */
data class Expense(val id: String, val tripId: String, val paidBy: String, val title: String, val paise: Long, val shares: List<String>)

data class TrackPoint(val userId: String, val lat: Double, val lng: Double)

data class InvitePeek(val id: String, val name: String, val icon: String, val members: Int)

/** Parsing PostgREST rows into models. */
internal object Rows {
    fun group(json: JSONObject, role: Role = Role.RIDER, members: Int = 0) = Group(
        json.getString("id"), json.optString("name"), json.optStringOrNull("description"),
        json.optString("icon", "moto"), json.optString("invite_code"), role, members)

    fun trip(json: JSONObject): Trip {
        val rsvps = json.optJSONArray("trip_rsvps")?.objects()?.mapNotNull { r ->
            Rsvp.of(r.optString("answer"))?.let { r.getString("user_id") to it }
        }?.toMap() ?: emptyMap()
        return Trip(
            id = json.getString("id"), groupId = json.getString("group_id"), title = json.optString("title"),
            notes = json.optStringOrNull("notes"), startsAt = Time.parse(json.optString("starts_at")) ?: 0L,
            meet = place(json, "meet"), dest = place(json, "dest"),
            stops = json.optJSONArray("stops")?.objects()?.map(Place::from) ?: emptyList(),
            status = TripStatus.of(json.optString("status")),
            startedAt = Time.parse(json.optStringOrNull("started_at")), endedAt = Time.parse(json.optStringOrNull("ended_at")),
            createdBy = json.optStringOrNull("created_by"), rsvps = rsvps,
            leadId = json.optStringOrNull("lead_id"), sweepId = json.optStringOrNull("sweep_id"))
    }

    private fun place(json: JSONObject, prefix: String): Place? {
        val name = json.optStringOrNull("${prefix}_name")
        val lat = json.optDoubleOrNull("${prefix}_lat")
        val lng = json.optDoubleOrNull("${prefix}_lng")
        return if (name == null && lat == null) null else Place(name ?: "", lat, lng)
    }

    fun position(json: JSONObject) = RiderPosition(
        json.getString("user_id"), json.getString("group_id"),
        json.optJSONObject("profile")?.optString("name") ?: "Rider",
        json.getDouble("lat"), json.getDouble("lng"),
        json.optDoubleOrNull("speed")?.toFloat(), json.optDoubleOrNull("heading")?.toFloat(),
        json.optStringOrNull("trip_id"), Time.parse(json.optStringOrNull("share_until")),
        Time.parse(json.optString("updated_at")) ?: 0L)

    fun hazard(json: JSONObject): Hazard? = HazardKind.of(json.optString("kind"))?.let {
        Hazard(json.getLong("id"), json.getString("group_id"), json.getString("user_id"), it,
            json.getDouble("lat"), json.getDouble("lng"), Time.parse(json.optString("created_at")) ?: 0L)
    }

    fun expense(json: JSONObject) = Expense(json.getString("id"), json.getString("trip_id"), json.getString("paid_by"),
        json.optString("title"), json.getLong("paise"), json.optJSONArray("shares")?.let { a -> (0 until a.length()).map(a::getString) } ?: emptyList())

    fun alert(json: JSONObject) = RideAlert(
        json.getLong("id"), json.getString("group_id"), json.optStringOrNull("trip_id"), json.getString("user_id"),
        json.optJSONObject("profile")?.optString("name") ?: "Rider", AlertKind.of(json.optString("kind")),
        json.optStringOrNull("text"), Time.parse(json.optString("created_at")) ?: 0L)
}

internal fun JSONArray.objects(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }
internal fun JSONObject.optStringOrNull(key: String): String? = if (isNull(key) || !has(key)) null else optString(key).takeIf { it.isNotEmpty() }
internal fun JSONObject.optDoubleOrNull(key: String): Double? = if (isNull(key) || !has(key)) null else optDouble(key).takeIf { !it.isNaN() }

/** ISO-8601 timestamps without java.time (minSdk 25, no desugaring). */
object Time {
    private val iso = Regex("""(\d{4})-(\d\d)-(\d\d)[T ](\d\d):(\d\d)(?::(\d\d)(?:\.(\d+))?)?(Z|[+-]\d\d(?::?\d\d)?)?""")

    fun parse(text: String?): Long? {
        val m = iso.find(text ?: return null) ?: return null
        val g = m.groupValues
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        cal.clear()
        cal.set(g[1].toInt(), g[2].toInt() - 1, g[3].toInt(), g[4].toInt(), g[5].toInt(), g[6].ifEmpty { "0" }.toInt())
        val millis = g[7].padEnd(3, '0').take(3).ifEmpty { "0" }.toInt()
        var offsetMinutes = 0
        val zone = g[8]
        if (zone.isNotEmpty() && zone != "Z") {
            val sign = if (zone[0] == '-') -1 else 1
            val digits = zone.drop(1).replace(":", "")
            offsetMinutes = sign * (digits.take(2).toInt() * 60 + (digits.drop(2).toIntOrNull() ?: 0))
        }
        return cal.timeInMillis + millis - offsetMinutes * 60_000L
    }

    fun format(millis: Long): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
        .apply { timeZone = TimeZone.getTimeZone("UTC") }.format(millis)
}

object Geo {
    private const val EARTH_KM = 6371.0

    fun km(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val a = sin(dLat / 2).pow(2) + cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLng / 2).pow(2)
        return 2 * EARTH_KM * asin(sqrt(a.coerceIn(0.0, 1.0)))
    }

    /**
     * Riders who fell behind: more than [gapKm] from every other fresh rider, while the group has
     * at least two fresh riders and is moving. A rider at a stop with the others is never behind.
     */
    fun fellBehind(riders: List<RiderPosition>, gapKm: Double = 2.0, now: Long = System.currentTimeMillis()): List<RiderPosition> {
        val fresh = riders.filter { !it.stale(now) }
        if (fresh.size < 2) return emptyList()
        val behind = fresh.filter { r ->
            fresh.none { o -> o.userId != r.userId && km(r.lat, r.lng, o.lat, o.lng) <= gapKm }
        }
        // When everyone is apart there is no "group" to fall behind from.
        return if (behind.size == fresh.size) emptyList() else behind
    }
}
