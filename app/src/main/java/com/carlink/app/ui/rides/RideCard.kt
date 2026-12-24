package com.carlink.app.ui.rides

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import androidx.core.content.FileProvider
import com.carlink.app.R
import com.carlink.app.diagnostics.CarLinkFileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.math.cos

/**
 * A picture of a ride to share: the route's shape, distance and time. No map underneath and no
 * place names, so it doesn't show where the rider lives; no top speed either.
 */
internal object RideCard {
    private const val W = 1080
    private const val H = 1350

    fun draw(context: Context, title: String, at: Long, km: Double, minutes: Double, riders: Int?, path: List<Pair<Double, Double>>): Bitmap {
        val bitmap = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.BLACK)
        fun ink(size: Float, color: Int, bold: Boolean = false) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size; this.color = color; typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
        val orange = Color.rgb(255, 159, 10)
        val soft = Color.rgb(174, 174, 178)
        val name = ink(76f, Color.WHITE, true)
        val shown = android.text.TextUtils.ellipsize(title, android.text.TextPaint(name), W - 160f, android.text.TextUtils.TruncateAt.END).toString()
        canvas.drawText(shown, 80f, 150f, name)
        canvas.drawText(SimpleDateFormat("EEE d MMM yyyy", Locale.getDefault()).format(at), 80f, 214f, ink(40f, soft))
        route(path, 120f, 290f, W - 120f, 990f)?.let { (line, start, end) ->
            canvas.drawPath(line, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; strokeWidth = 14f; color = orange; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
            })
            canvas.drawCircle(start.first, start.second, 20f, ink(1f, Color.rgb(48, 209, 88)))
            canvas.drawCircle(end.first, end.second, 20f, ink(1f, Color.WHITE))
        }
        val facts = buildList {
            add("%.1f km".format(km) to context.getString(R.string.carlink_ride_distance))
            add(minutesText(context, minutes) to context.getString(R.string.carlink_ride_time))
            if (riders != null) add("$riders" to context.getString(R.string.carlink_rides_riders_title))
        }
        val column = (W - 160f) / facts.size
        facts.forEachIndexed { i, (value, label) ->
            canvas.drawText(value, 80f + i * column, 1130f, ink(if (facts.size > 2) 62f else 76f, Color.WHITE, true))
            canvas.drawText(label, 80f + i * column, 1186f, ink(36f, soft))
        }
        canvas.drawText(context.getString(R.string.app_name), 80f, 1290f, ink(36f, orange, true))
        return bitmap
    }

    /** The route fitted into a box, true to shape (a degree of longitude is shorter away from the equator). */
    private fun route(path: List<Pair<Double, Double>>, left: Float, top: Float, right: Float, bottom: Float): Triple<Path, Pair<Float, Float>, Pair<Float, Float>>? {
        if (path.size < 2) return null
        val squeeze = cos(Math.toRadians(path.map { it.first }.average()))
        val xs = path.map { it.second * squeeze }; val ys = path.map { -it.first }
        val w = (xs.max() - xs.min()).coerceAtLeast(1e-6); val h = (ys.max() - ys.min()).coerceAtLeast(1e-6)
        val scale = minOf((right - left) / w, (bottom - top) / h)
        val dx = left + ((right - left) - w * scale) / 2; val dy = top + ((bottom - top) - h * scale) / 2
        val points = xs.indices.map { ((xs[it] - xs.min()) * scale + dx).toFloat() to ((ys[it] - ys.min()) * scale + dy).toFloat() }
        val line = Path().apply { points.forEachIndexed { i, (x, y) -> if (i == 0) moveTo(x, y) else lineTo(x, y) } }
        return Triple(line, points.first(), points.last())
    }

    fun share(context: Context, title: String, at: Long, km: Double, minutes: Double, riders: Int?, path: List<Pair<Double, Double>>) {
        runCatching {
            val dir = File(context.cacheDir, CarLinkFileProvider.SHARED_DIR).apply { mkdirs() }
            val file = File(dir, "motoplay-ride.png")
            file.outputStream().use { draw(context, title, at, km, minutes, riders, path).compress(Bitmap.CompressFormat.PNG, 100, it) }
            val uri = FileProvider.getUriForFile(context, CarLinkFileProvider.authority(context), file)
            val send = Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            send.clipData = ClipData.newRawUri(title, uri)
            context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}
