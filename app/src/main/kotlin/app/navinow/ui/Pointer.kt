package app.navinow.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.sin

/** Navi's mouse. Pure drawing: its tip is exactly where the click lands. */
class Pointer {
    // Drawn on 24 x 28, tip at the origin.
    private val arrow = Path().apply {
        moveTo(0f, 0f); lineTo(1.5f, 21.4f); quadraticTo(1.7f, 23.3f, 3.1f, 22f); lineTo(8.3f, 16.6f)
        lineTo(15.9f, 16.2f); quadraticTo(17.8f, 16f, 16.4f, 14.7f); close()
    }
    private val ink = Brush.linearGradient(listOf(Color(0xFF7FDBFF), Color(0xFF3E9BF5), Color(0xFF2B51C8)), Offset(0f, 0f), Offset(11f, 21f))

    /** Where the mouse is at [u] (0 to 1) of its way: a hand never moves in a straight line. */
    fun along(from: Offset, to: Offset, u: Float, bend: Boolean): Offset {
        val d = to - from
        val bow = if (bend) sin(PI.toFloat() * u) * .07f else 0f
        return from + d * u + Offset(d.y, -d.x) * bow
    }

    /** [seen] from 0 to 1, [press] 1 when the button is down, [lean] in degrees. */
    fun DrawScope.arrow(at: Offset, seen: Float, press: Float, lean: Float) {
        if (seen < .01f) return
        val k = 1.dp.toPx() * (.5f + .5f * seen) * (1f - .17f * press)
        withTransform({ translate(at.x, at.y); rotate(lean, Offset.Zero); scale(k, k, Offset.Zero) }) {
            for (i in 1..4) translate(0f, 1.6f - .5f * press) { drawPath(arrow, Color(0xFF0B2A6B).copy(.075f * seen), style = Stroke(3f + i * 1.7f, join = StrokeJoin.Round)) }
            drawPath(arrow, Color.White.copy(seen), style = Stroke(4.4f, join = StrokeJoin.Round))
            drawPath(arrow, ink, alpha = seen)
            drawPath(arrow, ink, alpha = seen, style = Stroke(1.1f, join = StrokeJoin.Round))
        }
    }

    /** The click, [r] from 0 to 1. */
    fun DrawScope.click(at: Offset, r: Float) {
        if (r >= 1f) return
        drawCircle(Ink.Cyan.copy(.45f * (1 - r)), 22.dp.toPx() * r, at)
        drawCircle(Ink.Sky.copy(.75f * (1 - r)), 34.dp.toPx() * (.15f + .85f * r), at, style = Stroke(3.dp.toPx() * (1 - r) + 1f))
    }

    companion object {
        /** Leans into the move, more on long ones. [far] is the horizontal distance in dp. */
        fun lean(far: Float, u: Float) = -9f * sin(PI.toFloat() * u) * (far / 260f).coerceIn(-1f, 1f)
    }
}
