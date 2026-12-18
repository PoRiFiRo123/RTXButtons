package com.carlink.app.ui.ridemap

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlin.math.cos
import kotlin.math.sin

/**
 * The next turn as one bold arrow, from the Directions maneuver's type and modifier ("turn" +
 * "slight left", "arrive", "roundabout" …). Drawn, not an icon set, so it reads at a glance.
 */
@Composable
fun TurnArrow(type: String?, modifier: String?, drivingSide: String?, color: Color, modifierLayout: Modifier = Modifier) {
    val kind = turnKind(type, modifier, drivingSide)
    Canvas(modifierLayout) {
        val w = size.minDimension
        val stroke = Stroke(width = w * 0.11f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val cx = size.width / 2f
        val bottom = size.height * 0.9f
        val bend = size.height * 0.5f
        when (kind) {
            TurnKind.Arrive -> {
                drawCircle(color, radius = w * 0.2f, center = Offset(cx, size.height * 0.42f), style = stroke)
                drawCircle(color, radius = w * 0.06f, center = Offset(cx, size.height * 0.42f))
                drawLine(color, Offset(cx, size.height * 0.62f), Offset(cx, bottom), strokeWidth = stroke.width, cap = StrokeCap.Round)
            }
            is TurnKind.UTurn -> {
                // A left U-turn goes up on the right and comes back down on the left.
                val side = if (kind.left) 1f else -1f
                val r = w * 0.18f
                val path = Path().apply {
                    moveTo(cx + side * r, bottom)
                    lineTo(cx + side * r, size.height * 0.4f)
                    // Half circle over the top, ending on the other side going down.
                    arcTo(androidx.compose.ui.geometry.Rect(cx - r, size.height * 0.4f - r, cx + r, size.height * 0.4f + r),
                        if (kind.left) 0f else 180f, if (kind.left) -180f else 180f, false)
                    lineTo(cx - side * r, size.height * 0.62f)
                }
                drawPath(path, color, style = stroke)
                head(cx - side * r, size.height * 0.62f, 90.0, w, color)
            }
            is TurnKind.Angle -> {
                // A stem up the middle, then the turn at [degrees] (0 = straight on, + right, − left).
                val radians = Math.toRadians(kind.degrees - 90.0)
                val length = w * 0.36f
                val end = Offset(cx + (cos(radians) * length).toFloat(), bend + (sin(radians) * length).toFloat())
                val path = Path().apply { moveTo(cx, bottom); lineTo(cx, bend); lineTo(end.x, end.y) }
                drawPath(path, color, style = stroke)
                head(end.x, end.y, kind.degrees - 90.0, w, color)
            }
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.head(x: Float, y: Float, directionDegrees: Double, w: Float, color: Color) {
    val size = w * 0.2f
    val a = Math.toRadians(directionDegrees)
    val back = Math.toRadians(directionDegrees + 180.0)
    val left = back - Math.toRadians(32.0)
    val right = back + Math.toRadians(32.0)
    val path = Path().apply {
        moveTo(x + (cos(a) * size * 0.35f).toFloat(), y + (sin(a) * size * 0.35f).toFloat())
        lineTo(x + (cos(left) * size).toFloat(), y + (sin(left) * size).toFloat())
        lineTo(x + (cos(right) * size).toFloat(), y + (sin(right) * size).toFloat())
        close()
    }
    drawPath(path, color)
}

internal sealed interface TurnKind {
    data object Arrive : TurnKind
    data class UTurn(val left: Boolean) : TurnKind
    data class Angle(val degrees: Double) : TurnKind
}

/**
 * Maps a Directions maneuver to an arrow. Unknown maneuvers point straight on. A U-turn goes
 * across the oncoming lanes: to the right where traffic keeps left (India), else to the left.
 */
internal fun turnKind(type: String?, modifier: String?, drivingSide: String? = "left"): TurnKind {
    if (type == "arrive") return TurnKind.Arrive
    return when (modifier) {
        "uturn" -> TurnKind.UTurn(left = drivingSide == "right")
        "sharp right" -> TurnKind.Angle(135.0)
        "right" -> TurnKind.Angle(90.0)
        "slight right" -> TurnKind.Angle(40.0)
        "slight left" -> TurnKind.Angle(-40.0)
        "left" -> TurnKind.Angle(-90.0)
        "sharp left" -> TurnKind.Angle(-135.0)
        else -> TurnKind.Angle(0.0)
    }
}
