package com.carlink.app.rides

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * The points of a trip that the server doesn't have yet, one JSON line each in the app's files, so a
 * stretch without signal (or the app being killed) loses nothing. Each point keeps its own time;
 * the server counts a point once however often it is sent (`share_points`).
 */
internal class OfflineTrack(private val file: File) {
    data class Point(val tripId: String, val lat: Double, val lng: Double, val speed: Float?, val at: Long)

    @Synchronized fun add(point: Point) {
        file.parentFile?.mkdirs()
        file.appendText(JSONObject().put("t", point.tripId).put("a", point.lat).put("o", point.lng)
            .put("s", point.speed?.toDouble() ?: JSONObject.NULL).put("at", point.at).toString() + "\n")
    }

    @Synchronized fun all(): List<Point> = if (!file.exists()) emptyList() else file.readLines().mapNotNull(::read)

    /** The oldest waiting points of one trip, at most [max] (a request takes 500). */
    fun batch(max: Int = 400): List<Point> {
        val waiting = all()
        val trip = waiting.firstOrNull()?.tripId ?: return emptyList()
        return waiting.filter { it.tripId == trip }.take(max)
    }

    @Synchronized fun remove(sent: Collection<Point>) {
        val gone = sent.toHashSet()
        val left = all().filter { it !in gone }
        if (left.isEmpty()) { file.delete(); return }
        val next = File(file.path + ".new")
        next.writeText(left.joinToString("") { p ->
            JSONObject().put("t", p.tripId).put("a", p.lat).put("o", p.lng)
                .put("s", p.speed?.toDouble() ?: JSONObject.NULL).put("at", p.at).toString() + "\n"
        })
        if (!next.renameTo(file)) { file.writeText(next.readText()); next.delete() }
    }

    private fun read(line: String): Point? = runCatching {
        val json = JSONObject(line)
        Point(json.getString("t"), json.getDouble("a"), json.getDouble("o"), json.optDoubleOrNull("s")?.toFloat(), json.getLong("at"))
    }.getOrNull()

    companion object {
        fun body(points: List<Point>) = JSONArray(points.map {
            JSONObject().put("lat", it.lat).put("lng", it.lng).put("speed", it.speed?.toDouble() ?: JSONObject.NULL).put("at", Time.format(it.at))
        })
    }
}
