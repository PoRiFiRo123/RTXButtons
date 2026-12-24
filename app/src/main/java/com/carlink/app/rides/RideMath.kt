package com.carlink.app.rides

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin

/** Google's polyline text for a route: small, and the same on Android and iPhone. */
object Polyline {
    fun encode(points: List<Pair<Double, Double>>): String {
        val out = StringBuilder()
        var lastLat = 0L; var lastLng = 0L
        for ((lat, lng) in points) {
            val a = (lat * 1e5).roundToLong(); val o = (lng * 1e5).roundToLong()
            put(out, a - lastLat); put(out, o - lastLng)
            lastLat = a; lastLng = o
        }
        return out.toString()
    }

    private fun put(out: StringBuilder, delta: Long) {
        var v = if (delta < 0) (delta shl 1).inv() else delta shl 1
        while (v >= 0x20) { out.append((((v and 0x1f) or 0x20) + 63).toInt().toChar()); v = v shr 5 }
        out.append((v + 63).toInt().toChar())
    }

    fun decode(text: String): List<Pair<Double, Double>> {
        val out = ArrayList<Pair<Double, Double>>()
        var i = 0; var lat = 0L; var lng = 0L
        fun next(): Long? {
            var shift = 0; var value = 0L
            while (i < text.length) {
                val b = text[i++].code - 63
                value = value or ((b and 0x1f).toLong() shl shift)
                if (b < 0x20) return if (value and 1L != 0L) (value shr 1).inv() else value shr 1
                shift += 5
            }
            return null
        }
        while (true) {
            lat += next() ?: break
            lng += next() ?: break
            out.add(lat / 1e5 to lng / 1e5)
        }
        return out
    }

    /** At most about [max] points, first and last kept. */
    fun <T> thin(points: List<T>, max: Int): List<T> {
        if (points.size <= max) return points
        val step = ceil(points.size / max.toDouble()).toInt()
        return points.filterIndexed { i, _ -> i % step == 0 || i == points.lastIndex }
    }
}

/** Compass direction from one point to another, 0–360. */
internal fun Geo.bearing(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
    val a = Math.toRadians(lat1); val b = Math.toRadians(lat2); val d = Math.toRadians(lng2 - lng1)
    return (Math.toDegrees(atan2(sin(d) * cos(b), cos(a) * sin(b) - sin(a) * cos(b) * cos(d))) + 360) % 360
}

/** Is a point in front of someone heading [heading]? Without a heading, near enough counts. */
internal fun Geo.ahead(heading: Float?, bearing: Double): Boolean {
    if (heading == null) return true
    val diff = abs((bearing - heading + 540) % 360 - 180)
    return diff <= 60
}

/** Splitting a trip's costs: who is owed, who owes, and the fewest payments that settle it. */
object Costs {
    data class Payment(val from: String, val to: String, val paise: Long)

    /** Paise each rider is up (+) or down (−). An uneven split gives the odd paise to the first riders. */
    fun balances(expenses: List<Expense>): Map<String, Long> {
        val out = linkedMapOf<String, Long>()
        for (e in expenses) {
            if (e.shares.isEmpty()) continue
            out[e.paidBy] = (out[e.paidBy] ?: 0L) + e.paise
            val each = e.paise / e.shares.size
            var odd = e.paise % e.shares.size
            for (user in e.shares.sorted()) {
                out[user] = (out[user] ?: 0L) - each - (if (odd > 0) 1 else 0)
                if (odd > 0) odd--
            }
        }
        return out
    }

    fun settle(expenses: List<Expense>): List<Payment> {
        val left = balances(expenses).toMutableMap()
        val out = ArrayList<Payment>()
        while (true) {
            val debtor = left.entries.filter { it.value < 0 }.minWithOrNull(compareBy({ it.value }, { it.key })) ?: break
            val creditor = left.entries.filter { it.value > 0 }.maxWithOrNull(compareBy({ it.value }, { it.key })) ?: break
            val paise = minOf(-debtor.value, creditor.value)
            out.add(Payment(debtor.key, creditor.key, paise))
            left[debtor.key] = debtor.value + paise
            left[creditor.key] = creditor.value - paise
        }
        return out
    }

    fun rupees(paise: Long): String = if (paise % 100 == 0L) "₹%,d".format(paise / 100) else "₹%,.2f".format(paise / 100.0)

    /** A UPI payment link; the rider's own UPI app opens and asks for their PIN. */
    fun upiLink(upi: String, name: String, paise: Long, note: String, encode: (String) -> String = android.net.Uri::encode): String =
        "upi://pay?pa=${encode(upi)}&pn=${encode(name)}&am=${"%d.%02d".format(paise / 100, paise % 100)}&cu=INR&tn=${encode(note.take(50))}"
}

/** Mileage, range and what is due, from the bike log. */
object BikeMath {
    data class Fill(val at: Long, val odo: Double, val litres: Double, val full: Boolean)

    /** km per litre from one full tank to the next, newest last: what was filled since the previous full tank moved the bike this far. */
    fun mileages(fills: List<Fill>): List<Double> {
        val out = ArrayList<Double>()
        var start: Fill? = null
        var litres = 0.0
        for (f in fills.sortedBy { it.odo }) {
            val from = start
            if (from == null) { if (f.full) start = f; continue }
            litres += f.litres
            if (f.full) {
                val km = f.odo - from.odo
                if (km > 0 && litres > 0) out.add(km / litres)
                start = f; litres = 0.0
            }
        }
        return out
    }

    /** The mileage to plan with: the average of the last three tanks. */
    fun mileage(fills: List<Fill>): Double? = mileages(fills).takeLast(3).takeIf { it.isNotEmpty() }?.average()

    /** Fuel stops a ride needs, filling up at the start and keeping a fifth of the tank in reserve. */
    fun fuelStops(rideKm: Double, tankLitres: Double, kmPerLitre: Double): Int {
        val range = tankLitres * kmPerLitre * 0.8
        return if (range <= 0 || rideKm <= range) 0 else ceil(rideKm / range).toInt() - 1
    }

    fun daysUntil(at: Long, now: Long): Int = ceil((at - now) / 86_400_000.0).toInt()

    /** Road distance guess for a straight-line one; roads run about 30% longer. */
    fun roadKm(points: List<Pair<Double, Double>>): Double =
        points.zipWithNext { a, b -> Geo.km(a.first, a.second, b.first, b.second) }.sum() * 1.3
}

/** "400 metres" / "1.2 kilometres", for speaking; and a short form for the screen. */
internal fun spokenDistance(km: Double): String =
    if (km < 1) "${((km * 10).roundToInt() * 100).coerceAtLeast(100)} metres" else "%.1f kilometres".format(km)
internal fun shortDistance(km: Double): String = if (km < 1) "${(km * 100).roundToInt() * 10} m" else "%.1f km".format(km)
